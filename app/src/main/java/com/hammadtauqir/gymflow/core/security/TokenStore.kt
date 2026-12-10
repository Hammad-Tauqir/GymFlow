package com.hammadtauqir.gymflow.core.security

import android.util.Base64
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Serializable
data class AuthTokens(
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String,
    val refreshTokenExpiresAt: String,
)

interface TokenStore {
    suspend fun read(): AuthTokens?
    suspend fun save(tokens: AuthTokens)
    suspend fun clear()
}

/**
 * Tokens are serialised, encrypted with [TokenCipher] (Android Keystore) and only the ciphertext
 * is written to DataStore. Plain SharedPreferences are never used for secrets.
 * An in-memory copy avoids a Keystore round-trip on every HTTP request.
 */
@Singleton
class EncryptedTokenStore @Inject constructor(
    @Named(SECURE_PREFS) private val dataStore: DataStore<Preferences>,
    private val cipher: TokenCipher,
    private val json: Json,
) : TokenStore {

    private val mutex = Mutex()
    @Volatile private var cached: AuthTokens? = null
    @Volatile private var loaded = false

    override suspend fun read(): AuthTokens? = mutex.withLock {
        if (loaded) return cached
        val encoded = dataStore.data.first()[KEY]
        cached = encoded
            ?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
            ?.let(cipher::decrypt)
            ?.let { runCatching { json.decodeFromString<AuthTokens>(it.decodeToString()) }.getOrNull() }
        loaded = true
        if (encoded != null && cached == null) {
            // Undecryptable (e.g. Keystore key lost): drop it rather than keep retrying.
            dataStore.edit { it.remove(KEY) }
        }
        cached
    }

    override suspend fun save(tokens: AuthTokens) = mutex.withLock {
        val ciphertext = cipher.encrypt(json.encodeToString(tokens).encodeToByteArray())
        dataStore.edit { it[KEY] = Base64.encodeToString(ciphertext, Base64.NO_WRAP) }
        cached = tokens
        loaded = true
    }

    override suspend fun clear() = mutex.withLock {
        dataStore.edit { it.remove(KEY) }
        cached = null
        loaded = true
    }

    companion object {
        const val SECURE_PREFS = "secure_prefs"
        private val KEY = stringPreferencesKey("session_tokens_v1")
    }
}

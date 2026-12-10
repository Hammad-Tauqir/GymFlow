package com.hammadtauqir.gymflow.data.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.hammadtauqir.gymflow.core.database.LocalCacheCleaner
import com.hammadtauqir.gymflow.core.device.DeviceIdentity
import com.hammadtauqir.gymflow.core.network.AppError
import com.hammadtauqir.gymflow.core.network.AuthApi
import com.hammadtauqir.gymflow.core.network.GymFlowApi
import com.hammadtauqir.gymflow.core.network.LoginRequest
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.core.network.SessionSignals
import com.hammadtauqir.gymflow.core.network.apiCall
import com.hammadtauqir.gymflow.core.network.appError
import com.hammadtauqir.gymflow.core.security.AuthTokens
import com.hammadtauqir.gymflow.core.security.TokenStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

sealed interface SessionState {
    data object Loading : SessionState
    data class SignedOut(val reason: SignOutReason? = null) : SessionState
    /** [offline] = restored from local cache because the server was unreachable. */
    data class SignedIn(val profile: MeResponse, val offline: Boolean = false) : SessionState
}

enum class SignOutReason { USER_LOGOUT, SESSION_EXPIRED }

interface AuthRepository {
    val sessionState: StateFlow<SessionState>
    suspend fun restoreSession()
    suspend fun login(email: String, password: String, gymSlug: String? = null): Result<MeResponse>
    suspend fun refreshProfile(): Result<MeResponse>
    suspend fun logout()
}

@Singleton
class DefaultAuthRepository @Inject constructor(
    private val authApi: AuthApi,
    private val api: GymFlowApi,
    private val tokenStore: TokenStore,
    private val deviceIdentity: DeviceIdentity,
    private val json: Json,
    @Named(DeviceIdentity.APP_PREFS) private val prefs: DataStore<Preferences>,
    private val cacheCleaner: LocalCacheCleaner,
    sessionSignals: SessionSignals,
) : AuthRepository {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    override val sessionState: StateFlow<SessionState> = _state.asStateFlow()

    init {
        scope.launch {
            sessionSignals.expired.collect {
                clearLocalSession()
                _state.value = SessionState.SignedOut(SignOutReason.SESSION_EXPIRED)
            }
        }
    }

    override suspend fun restoreSession() {
        if (tokenStore.read() == null) {
            _state.value = SessionState.SignedOut()
            return
        }
        refreshProfile().onFailure { e ->
            when (val err = e.appError) {
                // Server unreachable: keep the user signed in with the cached profile (offline mode).
                AppError.Network -> _state.value = cachedProfile()
                    ?.let { SessionState.SignedIn(it, offline = true) }
                    ?: SessionState.SignedOut()
                is AppError.Api -> if (err.status == 401) {
                    clearLocalSession()
                    _state.value = SessionState.SignedOut(SignOutReason.SESSION_EXPIRED)
                } else {
                    _state.value = cachedProfile()?.let { SessionState.SignedIn(it, offline = true) }
                        ?: SessionState.SignedOut()
                }
                is AppError.Unexpected -> _state.value = SessionState.SignedOut()
            }
        }
    }

    override suspend fun login(email: String, password: String, gymSlug: String?): Result<MeResponse> =
        apiCall(json) {
            val response = authApi.login(
                LoginRequest(
                    email = email.trim(),
                    password = password,
                    gymSlug = gymSlug,
                    deviceId = deviceIdentity.deviceId(),
                    deviceName = deviceIdentity.deviceName,
                ),
            )
            tokenStore.save(
                AuthTokens(
                    accessToken = response.accessToken,
                    accessTokenExpiresAt = response.accessTokenExpiresAt,
                    refreshToken = response.refreshToken,
                    refreshTokenExpiresAt = response.refreshTokenExpiresAt,
                ),
            )
            val me = response.toMe()
            cacheProfile(me)
            _state.value = SessionState.SignedIn(me)
            me
        }

    override suspend fun refreshProfile(): Result<MeResponse> = apiCall(json) {
        val me = api.me()
        cacheProfile(me)
        _state.value = SessionState.SignedIn(me)
        me
    }

    override suspend fun logout() {
        // Best effort server revoke; local sign-out happens regardless (e.g. while offline).
        apiCall(json) { api.logout() }
        clearLocalSession()
        _state.value = SessionState.SignedOut(SignOutReason.USER_LOGOUT)
    }

    private suspend fun clearLocalSession() {
        tokenStore.clear()
        prefs.edit { it.remove(PROFILE_KEY) }
        // Cached member data is personal data: it must not outlive the session on a shared device.
        cacheCleaner.clearUserCaches()
    }

    private suspend fun cacheProfile(me: MeResponse) {
        prefs.edit { it[PROFILE_KEY] = json.encodeToString(me) }
    }

    private suspend fun cachedProfile(): MeResponse? = prefs.data.first()[PROFILE_KEY]
        ?.let { runCatching { json.decodeFromString<MeResponse>(it) }.getOrNull() }

    private companion object {
        val PROFILE_KEY = stringPreferencesKey("cached_profile_v1")
    }
}

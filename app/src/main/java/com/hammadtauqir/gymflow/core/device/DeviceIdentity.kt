package com.hammadtauqir.gymflow.core.device

import android.os.Build
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Stable per-install identifier. Sent at login and (in Stage 5) attached to every offline event
 * so the server can de-duplicate and order events per device. Not a hardware ID.
 */
@Singleton
class DeviceIdentity @Inject constructor(
    @Named(APP_PREFS) private val dataStore: DataStore<Preferences>,
) {
    private val mutex = Mutex()

    suspend fun deviceId(): String = mutex.withLock {
        dataStore.data.first()[KEY]?.let { return it }
        val id = UUID.randomUUID().toString()
        dataStore.edit { it[KEY] = id }
        id
    }

    val deviceName: String get() = "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(160)

    companion object {
        const val APP_PREFS = "app_prefs"
        private val KEY = stringPreferencesKey("device_id")
    }
}

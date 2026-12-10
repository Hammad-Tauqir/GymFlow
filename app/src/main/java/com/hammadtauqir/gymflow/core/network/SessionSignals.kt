package com.hammadtauqir.gymflow.core.network

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decouples the HTTP layer from the auth repository (avoids a DI cycle:
 * repository -> API -> OkHttp -> authenticator -> repository).
 */
@Singleton
class SessionSignals @Inject constructor() : SessionExpiryListener {
    private val _expired = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val expired: SharedFlow<Unit> = _expired

    override fun onSessionExpired() {
        _expired.tryEmit(Unit)
    }
}

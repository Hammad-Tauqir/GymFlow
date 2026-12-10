package com.hammadtauqir.gymflow.core.network

import com.hammadtauqir.gymflow.core.security.AuthTokens
import com.hammadtauqir.gymflow.core.security.TokenStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Authenticator
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/** Notified when the server definitively rejects the session (refresh failed with 401). */
fun interface SessionExpiryListener {
    fun onSessionExpired()
}

/** Adds the current access token. OkHttp runs interceptors on background threads. */
class AuthInterceptor @Inject constructor(
    private val tokenStore: TokenStore,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val token = runBlocking { tokenStore.read()?.accessToken }
        val request = chain.request()
        return chain.proceed(if (token != null) request.withBearer(token) else request)
    }
}

/**
 * On 401, rotates the refresh token once and retries. A mutex makes concurrent 401s share a
 * single refresh, which matters because the server treats a reused refresh token as theft.
 */
@Singleton
class TokenAuthenticator @Inject constructor(
    private val tokenStore: TokenStore,
    private val authApi: AuthApi,
    private val sessionExpiryListener: SessionExpiryListener,
) : Authenticator {

    private val mutex = Mutex()

    override fun authenticate(route: Route?, response: Response): Request? {
        if (responseCount(response) >= 2) return null // already retried once
        val failedToken = response.request.header(AUTHORIZATION)?.removePrefix(BEARER)

        return runBlocking {
            mutex.withLock {
                val current = tokenStore.read() ?: return@withLock null

                // Another request already refreshed while we waited: just retry with the new token.
                if (failedToken != null && current.accessToken != failedToken) {
                    return@withLock response.request.withBearer(current.accessToken)
                }

                val refreshed = runCatching { authApi.refresh(RefreshRequest(current.refreshToken)) }
                refreshed.fold(
                    onSuccess = { body ->
                        tokenStore.save(
                            AuthTokens(
                                accessToken = body.accessToken,
                                accessTokenExpiresAt = body.accessTokenExpiresAt,
                                refreshToken = body.refreshToken,
                                refreshTokenExpiresAt = body.refreshTokenExpiresAt,
                            ),
                        )
                        response.request.withBearer(body.accessToken)
                    },
                    onFailure = { e ->
                        // Only a definitive 401 ends the session; network errors keep tokens for later.
                        if (e is HttpException && e.code() == 401) {
                            tokenStore.clear()
                            sessionExpiryListener.onSessionExpired()
                        }
                        null
                    },
                )
            }
        }
    }

    private fun responseCount(response: Response): Int {
        var r: Response? = response
        var count = 1
        while (r?.priorResponse != null) {
            count++
            r = r.priorResponse
        }
        return count
    }
}

private const val AUTHORIZATION = "Authorization"
private const val BEARER = "Bearer "

internal fun Request.withBearer(token: String): Request =
    newBuilder().header(AUTHORIZATION, "$BEARER$token").build()

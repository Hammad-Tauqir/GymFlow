package com.hammadtauqir.gymflow.core.network

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST

/** Authenticated API. Calls go through AuthInterceptor + TokenAuthenticator. */
interface GymFlowApi {
    @GET("api/v1/auth/me")
    suspend fun me(): MeResponse

    @POST("api/v1/auth/logout")
    suspend fun logout(): Response<Unit>
}

/** Unauthenticated endpoints. Uses a client without the authenticator to avoid refresh loops. */
interface AuthApi {
    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): TokenResponse

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): TokenResponse
}

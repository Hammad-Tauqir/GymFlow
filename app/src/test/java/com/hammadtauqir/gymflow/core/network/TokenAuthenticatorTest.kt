package com.hammadtauqir.gymflow.core.network

import com.hammadtauqir.gymflow.testutil.InMemoryTokenStore
import com.hammadtauqir.gymflow.testutil.sampleTokens
import com.hammadtauqir.gymflow.testutil.testJson
import com.hammadtauqir.gymflow.testutil.tokenResponseJson
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.atomic.AtomicInteger

class TokenAuthenticatorTest {

    private val server = MockWebServer()
    private val store = InMemoryTokenStore(sampleTokens("old"))
    private var expiredSignals = 0
    private lateinit var api: GymFlowApi
    private val refreshCalls = AtomicInteger()

    /** Server: /me accepts only "access-new"; /refresh rotates old -> new once. */
    private var refreshStatus = 200

    @Before
    fun setUp() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                return when {
                    path.endsWith("/auth/refresh") -> {
                        refreshCalls.incrementAndGet()
                        Thread.sleep(50)
                        if (refreshStatus == 200) json(200, tokenResponseJson("new"))
                        else json(refreshStatus, """{"statusCode":$refreshStatus,"code":"REFRESH_TOKEN_REUSED","message":"x"}""")
                    }
                    path.endsWith("/auth/me") ->
                        if (request.headers["Authorization"] == "Bearer access-new") json(200, ME)
                        else json(401, """{"statusCode":401,"code":"INVALID_ACCESS_TOKEN","message":"x"}""")
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        server.start()

        val converter = testJson.asConverterFactory("application/json".toMediaType())
        val base = server.url("/")
        val authApi = Retrofit.Builder().baseUrl(base).client(OkHttpClient()).addConverterFactory(converter)
            .build().create(AuthApi::class.java)
        val authed = OkHttpClient.Builder()
            .addInterceptor(AuthInterceptor(store))
            .authenticator(TokenAuthenticator(store, authApi) { expiredSignals++ })
            .build()
        api = Retrofit.Builder().baseUrl(base).client(authed).addConverterFactory(converter)
            .build().create(GymFlowApi::class.java)
    }

    @After
    fun tearDown() = server.close()

    @Test
    fun `refreshes once on 401, stores rotated tokens and retries the request`() = runBlocking {
        val me = api.me()
        assertEquals("dev-gym", me.gym.slug)
        assertEquals("access-new", store.tokens?.accessToken)
        assertEquals("refresh-new", store.tokens?.refreshToken)
        assertEquals(1, refreshCalls.get())
        assertEquals(0, expiredSignals)
    }

    @Test
    fun `concurrent 401s share a single refresh (no refresh-token reuse)`() = runBlocking {
        val results = (1..5).map { async(kotlinx.coroutines.Dispatchers.IO) { api.me() } }.awaitAll()
        assertEquals(5, results.size)
        assertEquals(1, refreshCalls.get())
    }

    @Test
    fun `a rejected refresh clears tokens and signals session expiry`() = runBlocking {
        refreshStatus = 401
        val error = runCatching { api.me() }.exceptionOrNull()
        assertTrue(error is HttpException && error.code() == 401)
        assertNull(store.tokens)
        assertEquals(1, expiredSignals)
    }

    @Test
    fun `a server error during refresh keeps tokens (could be transient)`() = runBlocking {
        refreshStatus = 503
        runCatching { api.me() }
        assertEquals("refresh-old", store.tokens?.refreshToken)
        assertEquals(0, expiredSignals)
    }

    private fun json(code: Int, body: String) = MockResponse.Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()

    private companion object {
        const val ME = """{"sessionId":"s1","user":{"id":"u1","email":"owner@gymflow.local","fullName":"Dev Owner"},
            "gym":{"id":"g1","name":"Dev Gym","slug":"dev-gym","timezone":"Asia/Karachi","defaultCurrency":"PKR"},
            "role":{"key":"owner","name":"Owner"},"permissions":["gym.read"],"allBranches":true,"branches":[]}"""
    }
}

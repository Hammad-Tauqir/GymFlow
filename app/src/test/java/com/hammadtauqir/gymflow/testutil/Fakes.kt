package com.hammadtauqir.gymflow.testutil

import com.hammadtauqir.gymflow.core.network.BranchDto
import com.hammadtauqir.gymflow.core.network.GymDto
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.core.network.RoleDto
import com.hammadtauqir.gymflow.core.network.UserDto
import com.hammadtauqir.gymflow.core.security.AuthTokens
import com.hammadtauqir.gymflow.core.security.TokenCipher
import com.hammadtauqir.gymflow.core.security.TokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import org.junit.rules.TestWatcher
import org.junit.runner.Description

val testJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

class InMemoryTokenStore(var tokens: AuthTokens? = null) : TokenStore {
    var saves = 0
    override suspend fun read() = tokens
    override suspend fun save(tokens: AuthTokens) {
        this.tokens = tokens
        saves++
    }
    override suspend fun clear() {
        tokens = null
    }
}

/** Reversible stand-in for the Keystore cipher (Robolectric has no AndroidKeyStore). */
class FakeTokenCipher : TokenCipher {
    var failDecrypt = false
    override fun encrypt(plaintext: ByteArray) = plaintext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
    override fun decrypt(ciphertext: ByteArray) =
        if (failDecrypt) null else ciphertext.map { (it.toInt() xor 0x5A).toByte() }.toByteArray()
}

fun sampleTokens(suffix: String = "1") = AuthTokens(
    accessToken = "access-$suffix",
    accessTokenExpiresAt = "2030-01-01T00:00:00Z",
    refreshToken = "refresh-$suffix",
    refreshTokenExpiresAt = "2030-02-01T00:00:00Z",
)

val sampleProfile = MeResponse(
    sessionId = "s1",
    user = UserDto("u1", "owner@gymflow.local", "Dev Owner"),
    gym = GymDto("g1", "Dev Gym", "dev-gym", "Asia/Karachi", "PKR"),
    role = RoleDto("owner", "Owner"),
    permissions = listOf("gym.read"),
    allBranches = true,
    branches = listOf(BranchDto("b1", "Main", "MAIN")),
)

fun tokenResponseJson(suffix: String) = """
    {"tokenType":"Bearer","accessToken":"access-$suffix","accessTokenExpiresAt":"2030-01-01T00:00:00Z",
     "refreshToken":"refresh-$suffix","refreshTokenExpiresAt":"2030-02-01T00:00:00Z","sessionId":"s1",
     "user":{"id":"u1","email":"owner@gymflow.local","fullName":"Dev Owner"},
     "gym":{"id":"g1","name":"Dev Gym","slug":"dev-gym","timezone":"Asia/Karachi","defaultCurrency":"PKR"},
     "role":{"key":"owner","name":"Owner"},"permissions":["gym.read"],"allBranches":true,
     "branches":[{"id":"b1","name":"Main","code":"MAIN"}]}
""".trimIndent()

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)
    override fun finished(description: Description) = Dispatchers.resetMain()
}

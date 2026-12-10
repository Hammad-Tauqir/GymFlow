package com.hammadtauqir.gymflow.feature.login

import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.core.network.AppError
import com.hammadtauqir.gymflow.core.network.AppException
import com.hammadtauqir.gymflow.core.network.ErrorEnvelope
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.data.auth.AuthRepository
import com.hammadtauqir.gymflow.data.auth.SessionState
import com.hammadtauqir.gymflow.testutil.MainDispatcherRule
import com.hammadtauqir.gymflow.testutil.sampleProfile
import com.hammadtauqir.gymflow.testutil.testJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class LoginViewModelTest {

    @get:Rule val mainDispatcher = MainDispatcherRule()

    private class FakeAuthRepository : AuthRepository {
        val calls = mutableListOf<Triple<String, String, String?>>()
        var next: suspend () -> Result<MeResponse> = { Result.success(sampleProfile) }
        override val sessionState: StateFlow<SessionState> = MutableStateFlow(SessionState.SignedOut())
        override suspend fun restoreSession() = Unit
        override suspend fun login(email: String, password: String, gymSlug: String?): Result<MeResponse> {
            calls += Triple(email, password, gymSlug)
            return next()
        }
        override suspend fun refreshProfile() = Result.success(sampleProfile)
        override suspend fun logout() = Unit
    }

    private fun apiError(status: Int, code: String, details: JsonElement? = null) = Result.failure<MeResponse>(
        AppException(AppError.Api(status, code, "msg", ErrorEnvelope(status, code, "msg", details))),
    )

    private val repo = FakeAuthRepository()
    private val vm = LoginViewModel(repo, testJson)

    private fun fill(email: String = "owner@gymflow.local", password: String = "secret-password") {
        vm.onEmailChange(email)
        vm.onPasswordChange(password)
    }

    @Test
    fun `empty fields show field errors and do not call the server`() {
        vm.submit()
        assertEquals(R.string.login_error_email_required, vm.state.value.emailError)
        assertEquals(R.string.login_error_password_required, vm.state.value.passwordError)
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `malformed email is rejected locally`() {
        fill(email = "not-an-email")
        vm.submit()
        assertEquals(R.string.login_error_email_invalid, vm.state.value.emailError)
        assertTrue(repo.calls.isEmpty())
    }

    @Test
    fun `shows loading while the request is in flight, then clears the password on success`() = runTest {
        val gate = CompletableDeferred<Result<MeResponse>>()
        repo.next = { gate.await() }
        fill()
        vm.submit()
        assertTrue(vm.state.value.isLoading)

        vm.submit() // double tap is ignored
        assertEquals(1, repo.calls.size)

        gate.complete(Result.success(sampleProfile))
        assertFalse(vm.state.value.isLoading)
        assertEquals("", vm.state.value.password)
        assertNull(vm.state.value.formError)
        assertEquals("owner@gymflow.local", repo.calls.single().first)
    }

    @Test
    fun `invalid credentials map to a user-facing message`() {
        repo.next = { apiError(401, "INVALID_CREDENTIALS") }
        fill()
        vm.submit()
        assertEquals(R.string.login_error_invalid_credentials, vm.state.value.formError)
        assertFalse(vm.state.value.isLoading)
    }

    @Test
    fun `rate limit and network errors have distinct messages`() {
        repo.next = { apiError(429, "RATE_LIMITED") }
        fill()
        vm.submit()
        assertEquals(R.string.login_error_rate_limited, vm.state.value.formError)

        repo.next = { Result.failure(AppException(AppError.Network)) }
        vm.submit()
        assertEquals(R.string.login_error_network, vm.state.value.formError)
    }

    @Test
    fun `gym selection shows choices and retries with the chosen slug`() {
        val details = Json.parseToJsonElement("""{"gyms":[{"slug":"alpha","name":"Alpha"},{"slug":"beta","name":"Beta"}]}""")
        repo.next = { apiError(409, "GYM_SELECTION_REQUIRED", details) }
        fill()
        vm.submit()
        assertEquals(listOf("alpha", "beta"), vm.state.value.gymChoices?.map { it.slug })

        repo.next = { Result.success(sampleProfile) }
        vm.onGymChosen("beta")
        assertNull(vm.state.value.gymChoices)
        assertEquals("beta", repo.calls.last().third)
    }

    @Test
    fun `editing a field clears the form error`() {
        repo.next = { apiError(401, "INVALID_CREDENTIALS") }
        fill()
        vm.submit()
        vm.onPasswordChange("another")
        assertNull(vm.state.value.formError)
    }
}

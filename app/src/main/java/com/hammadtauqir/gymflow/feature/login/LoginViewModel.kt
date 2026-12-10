package com.hammadtauqir.gymflow.feature.login

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.core.network.AppError
import com.hammadtauqir.gymflow.core.network.GymChoice
import com.hammadtauqir.gymflow.core.network.GymSelectionDetails
import com.hammadtauqir.gymflow.core.network.appError
import com.hammadtauqir.gymflow.data.auth.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class LoginUiState(
    val email: String = "",
    val password: String = "",
    @StringRes val emailError: Int? = null,
    @StringRes val passwordError: Int? = null,
    @StringRes val formError: Int? = null,
    val isLoading: Boolean = false,
    /** Non-null when the server asked the user to pick a gym. */
    val gymChoices: List<GymChoice>? = null,
)

@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
    private val json: Json,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state.asStateFlow()

    fun onEmailChange(value: String) = _state.update { it.copy(email = value, emailError = null, formError = null) }

    fun onPasswordChange(value: String) =
        _state.update { it.copy(password = value, passwordError = null, formError = null) }

    fun submit() = signIn(gymSlug = null)

    fun onGymChosen(slug: String) {
        _state.update { it.copy(gymChoices = null) }
        signIn(gymSlug = slug)
    }

    fun dismissGymChoice() = _state.update { it.copy(gymChoices = null) }

    private fun signIn(gymSlug: String?) {
        val current = _state.value
        if (current.isLoading) return
        val email = current.email.trim()
        val emailError = when {
            email.isEmpty() -> R.string.login_error_email_required
            !EMAIL_REGEX.matches(email) -> R.string.login_error_email_invalid
            else -> null
        }
        val passwordError = if (current.password.isEmpty()) R.string.login_error_password_required else null
        if (emailError != null || passwordError != null) {
            _state.update { it.copy(emailError = emailError, passwordError = passwordError) }
            return
        }

        _state.update { it.copy(isLoading = true, formError = null) }
        viewModelScope.launch {
            authRepository.login(email, current.password, gymSlug)
                .onSuccess {
                    // Navigation reacts to AuthRepository.sessionState; just clear the secret.
                    _state.update { it.copy(isLoading = false, password = "") }
                }
                .onFailure { e -> handleFailure(e.appError) }
        }
    }

    private fun handleFailure(error: AppError) {
        if (error is AppError.Api && error.code == "GYM_SELECTION_REQUIRED") {
            val choices = error.envelope?.details
                ?.let { runCatching { json.decodeFromJsonElement(GymSelectionDetails.serializer(), it) }.getOrNull() }
                ?.gyms
                .orEmpty()
            _state.update {
                it.copy(
                    isLoading = false,
                    gymChoices = choices.ifEmpty { null },
                    formError = if (choices.isEmpty()) R.string.login_error_unknown else null,
                )
            }
            return
        }
        _state.update { it.copy(isLoading = false, formError = messageFor(error)) }
    }

    companion object {
        private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")

        @StringRes
        fun messageFor(error: AppError): Int = when (error) {
            AppError.Network -> R.string.login_error_network
            is AppError.Api -> when {
                error.code == "INVALID_CREDENTIALS" -> R.string.login_error_invalid_credentials
                error.code == "RATE_LIMITED" || error.status == 429 -> R.string.login_error_rate_limited
                error.code == "NO_GYM_ACCESS" -> R.string.login_error_no_gym
                error.code == "GYM_ACCESS_DENIED" -> R.string.login_error_gym_denied
                error.code == "VALIDATION_FAILED" -> R.string.login_error_invalid_credentials
                else -> R.string.login_error_unknown
            }
            is AppError.Unexpected -> R.string.login_error_unknown
        }
    }
}

package com.hammadtauqir.gymflow.feature.login

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.core.network.GymChoice
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowPasswordField
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowPrimaryButton
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowTextField
import com.hammadtauqir.gymflow.ui.designsystem.InlineBanner
import com.hammadtauqir.gymflow.ui.designsystem.Spacing
import com.hammadtauqir.gymflow.ui.theme.GymFlowTheme

@Composable
fun LoginRoute(sessionExpired: Boolean, viewModel: LoginViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LoginScreen(
        state = state,
        sessionExpired = sessionExpired,
        onEmailChange = viewModel::onEmailChange,
        onPasswordChange = viewModel::onPasswordChange,
        onSubmit = viewModel::submit,
        onGymChosen = viewModel::onGymChosen,
        onDismissGymChoice = viewModel::dismissGymChoice,
    )
}

@Composable
fun LoginScreen(
    state: LoginUiState,
    sessionExpired: Boolean,
    onEmailChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onGymChosen: (String) -> Unit,
    onDismissGymChoice: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(Spacing.lg),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Column(
                // Readable width on tablets / landscape.
                modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
            ) {
                Text(stringResource(R.string.login_title), style = MaterialTheme.typography.headlineMedium)
                Text(
                    stringResource(R.string.login_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                if (state.formError != null) {
                    InlineBanner(stringResource(state.formError), isError = true, modifier = Modifier.testTag("login_error"))
                } else if (sessionExpired) {
                    InlineBanner(stringResource(R.string.login_session_expired))
                }

                GymFlowTextField(
                    value = state.email,
                    onValueChange = onEmailChange,
                    label = stringResource(R.string.login_email),
                    enabled = !state.isLoading,
                    errorText = state.emailError?.let { stringResource(it) },
                    keyboardType = KeyboardType.Email,
                    modifier = Modifier.testTag("login_email"),
                )
                GymFlowPasswordField(
                    value = state.password,
                    onValueChange = onPasswordChange,
                    label = stringResource(R.string.login_password),
                    enabled = !state.isLoading,
                    errorText = state.passwordError?.let { stringResource(it) },
                    imeAction = ImeAction.Done,
                    onImeAction = {
                        focusManager.clearFocus()
                        onSubmit()
                    },
                    modifier = Modifier.testTag("login_password"),
                )
                GymFlowPrimaryButton(
                    text = stringResource(R.string.login_submit),
                    onClick = {
                        focusManager.clearFocus()
                        onSubmit()
                    },
                    loading = state.isLoading,
                    modifier = Modifier.testTag("login_submit"),
                )
            }
        }
    }

    state.gymChoices?.let { choices ->
        GymChoiceDialog(choices = choices, onChosen = onGymChosen, onDismiss = onDismissGymChoice)
    }
}

@Composable
private fun GymChoiceDialog(choices: List<GymChoice>, onChosen: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.login_choose_gym_title)) },
        text = {
            Column {
                Text(stringResource(R.string.login_choose_gym_body))
                choices.forEach { gym ->
                    HorizontalDivider()
                    ListItem(
                        headlineContent = { Text(gym.name) },
                        supportingContent = { Text(gym.slug) },
                        modifier = Modifier.clickable(role = Role.Button) { onChosen(gym.slug) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Preview(showBackground = true)
@Composable
private fun LoginScreenPreview() {
    GymFlowTheme {
        LoginScreen(
            state = LoginUiState(email = "owner@gymflow.local", formError = R.string.login_error_invalid_credentials),
            sessionExpired = false,
            onEmailChange = {}, onPasswordChange = {}, onSubmit = {}, onGymChosen = {}, onDismissGymChoice = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun LoginLoadingPreview() {
    GymFlowTheme {
        LoginScreen(
            state = LoginUiState(email = "owner@gymflow.local", password = "secret", isLoading = true),
            sessionExpired = true,
            onEmailChange = {}, onPasswordChange = {}, onSubmit = {}, onGymChosen = {}, onDismissGymChoice = {},
        )
    }
}

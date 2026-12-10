package com.hammadtauqir.gymflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.hammadtauqir.gymflow.data.auth.SessionState
import com.hammadtauqir.gymflow.data.auth.SignOutReason
import com.hammadtauqir.gymflow.feature.home.AppViewModel
import com.hammadtauqir.gymflow.feature.home.DashboardRoute
import com.hammadtauqir.gymflow.feature.home.ProfileRoute
import com.hammadtauqir.gymflow.feature.login.LoginRoute
import com.hammadtauqir.gymflow.ui.designsystem.LoadingState
import com.hammadtauqir.gymflow.ui.theme.GymFlowTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.serialization.Serializable

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GymFlowTheme {
                Surface { GymFlowApp() }
            }
        }
    }
}

@Serializable data object DashboardDestination
@Serializable data object ProfileDestination

/**
 * Top level is driven by session state, not by the back stack, so a signed-out user can never
 * navigate "back" into authenticated screens and an expired session always lands on Login.
 */
@Composable
fun GymFlowApp(appViewModel: AppViewModel = hiltViewModel()) {
    val session by appViewModel.sessionState.collectAsStateWithLifecycle()
    when (val s = session) {
        SessionState.Loading -> LoadingState(message = stringResource(R.string.splash_restoring))
        is SessionState.SignedOut -> LoginRoute(sessionExpired = s.reason == SignOutReason.SESSION_EXPIRED)
        is SessionState.SignedIn -> MainNavHost()
    }
}

@Composable
private fun MainNavHost() {
    val navController = rememberNavController()
    NavHost(navController = navController, startDestination = DashboardDestination) {
        composable<DashboardDestination> {
            DashboardRoute(onOpenProfile = { navController.navigate(ProfileDestination) { launchSingleTop = true } })
        }
        composable<ProfileDestination> {
            ProfileRoute(onBack = { navController.popBackStack() })
        }
    }
}

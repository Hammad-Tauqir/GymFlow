package com.hammadtauqir.gymflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.res.stringResource
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.data.auth.SessionState
import com.hammadtauqir.gymflow.data.auth.SignOutReason
import com.hammadtauqir.gymflow.feature.home.AppViewModel
import com.hammadtauqir.gymflow.feature.home.DashboardRoute
import com.hammadtauqir.gymflow.feature.home.ProfileRoute
import com.hammadtauqir.gymflow.feature.login.LoginRoute
import com.hammadtauqir.gymflow.feature.members.MemberAccessDenied
import com.hammadtauqir.gymflow.feature.members.MemberDetailDestination
import com.hammadtauqir.gymflow.feature.members.MemberDetailRoute
import com.hammadtauqir.gymflow.feature.members.MemberFormDestination
import com.hammadtauqir.gymflow.feature.members.MemberFormRoute
import com.hammadtauqir.gymflow.feature.members.MemberListDestination
import com.hammadtauqir.gymflow.feature.members.MemberListRoute
import com.hammadtauqir.gymflow.feature.members.MemberPermissions
import com.hammadtauqir.gymflow.feature.members.can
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
        // A new session (different user or gym) starts with a fresh back stack.
        is SessionState.SignedIn -> key(s.profile.sessionId) { MainNavHost(s.profile) }
    }
}

@Composable
private fun MainNavHost(profile: MeResponse) {
    val navController = rememberNavController()
    val back: () -> Unit = { navController.popBackStack() }
    NavHost(navController = navController, startDestination = DashboardDestination) {
        composable<DashboardDestination> {
            DashboardRoute(
                onOpenMembers = { navController.navigate(MemberListDestination) { launchSingleTop = true } },
                onOpenProfile = { navController.navigate(ProfileDestination) { launchSingleTop = true } },
            )
        }
        composable<ProfileDestination> {
            ProfileRoute(onBack = back)
        }
        // Permission checks here are usability only; the API enforces every one of them.
        composable<MemberListDestination> {
            if (!profile.can(MemberPermissions.VIEW)) return@composable MemberAccessDenied(back)
            MemberListRoute(
                onBack = back,
                onOpenMember = { navController.navigate(MemberDetailDestination(it)) },
                onAddMember = { navController.navigate(MemberFormDestination()) },
            )
        }
        composable<MemberDetailDestination> {
            if (!profile.can(MemberPermissions.VIEW)) return@composable MemberAccessDenied(back)
            MemberDetailRoute(
                onBack = back,
                onEdit = { navController.navigate(MemberFormDestination(memberId = it)) },
            )
        }
        composable<MemberFormDestination> { entry ->
            val isEdit = entry.arguments?.getString("memberId") != null
            val needed = if (isEdit) MemberPermissions.UPDATE else MemberPermissions.CREATE
            if (!profile.can(needed)) return@composable MemberAccessDenied(back)
            MemberFormRoute(
                onClose = back,
                onSaved = { id, isNew ->
                    if (isNew) {
                        // Replace the form with the new member's details so "back" returns to the list.
                        navController.navigate(MemberDetailDestination(id)) {
                            popUpTo<MemberFormDestination> { inclusive = true }
                        }
                    } else {
                        navController.popBackStack()
                    }
                },
            )
        }
    }
}

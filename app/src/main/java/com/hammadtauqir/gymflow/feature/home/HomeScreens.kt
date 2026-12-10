package com.hammadtauqir.gymflow.feature.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Store
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hammadtauqir.gymflow.BuildConfig
import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.core.network.BranchDto
import com.hammadtauqir.gymflow.core.network.GymDto
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.core.network.RoleDto
import com.hammadtauqir.gymflow.core.network.UserDto
import com.hammadtauqir.gymflow.data.auth.SessionState
import com.hammadtauqir.gymflow.ui.designsystem.ConfirmDialog
import com.hammadtauqir.gymflow.ui.designsystem.EmptyState
import com.hammadtauqir.gymflow.feature.members.MemberPermissions
import com.hammadtauqir.gymflow.feature.members.can
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowPrimaryButton
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowSecondaryButton
import com.hammadtauqir.gymflow.ui.designsystem.InlineBanner
import com.hammadtauqir.gymflow.ui.designsystem.LoadingState
import com.hammadtauqir.gymflow.ui.designsystem.Spacing
import com.hammadtauqir.gymflow.ui.theme.GymFlowTheme

// ---------------------------------------------------------------- Dashboard

@Composable
fun DashboardRoute(onOpenMembers: () -> Unit, onOpenProfile: () -> Unit, viewModel: DashboardViewModel = hiltViewModel()) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val unsynced by viewModel.unsyncedCount.collectAsStateWithLifecycle()
    val refreshing by viewModel.refreshing.collectAsStateWithLifecycle()
    val signedIn = session as? SessionState.SignedIn ?: return LoadingState()
    DashboardScreen(
        profile = signedIn.profile,
        offline = signedIn.offline,
        unsyncedCount = unsynced,
        refreshing = refreshing,
        onRefresh = viewModel::refresh,
        onOpenProfile = onOpenProfile,
        onOpenMembers = onOpenMembers,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    profile: MeResponse,
    offline: Boolean,
    unsyncedCount: Int,
    refreshing: Boolean,
    onRefresh: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenMembers: () -> Unit = {},
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(profile.gym.name) },
                actions = {
                    IconButton(onClick = onOpenProfile) {
                        Icon(Icons.Outlined.AccountCircle, contentDescription = stringResource(R.string.dashboard_profile))
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(Spacing.md),
                verticalArrangement = Arrangement.spacedBy(Spacing.md),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item {
                    Column(Modifier.widthIn(max = 720.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        if (offline) InlineBanner(stringResource(R.string.dashboard_offline))
                        if (unsyncedCount > 0) InlineBanner(stringResource(R.string.dashboard_pending_sync, unsyncedCount))
                        Text(
                            stringResource(R.string.dashboard_welcome, profile.user.fullName),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            stringResource(R.string.dashboard_role, profile.role.name),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (profile.can(MemberPermissions.VIEW)) {
                            GymFlowPrimaryButton(
                                text = stringResource(R.string.dashboard_members),
                                onClick = onOpenMembers,
                                modifier = Modifier.padding(top = Spacing.sm),
                            )
                        }
                    }
                }
                item {
                    ElevatedCard(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                        Text(
                            if (profile.allBranches) stringResource(R.string.dashboard_all_branches)
                            else stringResource(R.string.dashboard_branches),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.padding(Spacing.md),
                        )
                        if (profile.branches.isEmpty()) {
                            EmptyState(
                                title = stringResource(R.string.dashboard_no_branches),
                                body = stringResource(R.string.dashboard_no_branches_body),
                                modifier = Modifier.padding(bottom = Spacing.md),
                            )
                        }
                    }
                }
                items(profile.branches, key = { it.id }) { branch ->
                    ListItem(
                        leadingContent = { Icon(Icons.Outlined.Store, contentDescription = null) },
                        headlineContent = { Text(branch.name) },
                        supportingContent = { Text(branch.code) },
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth(),
                    )
                }
                item {
                    Text(
                        stringResource(R.string.dashboard_coming_soon),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.widthIn(max = 720.dp).fillMaxWidth().padding(top = Spacing.md),
                    )
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Profile

@Composable
fun ProfileRoute(onBack: () -> Unit, viewModel: ProfileViewModel = hiltViewModel()) {
    val session by viewModel.session.collectAsStateWithLifecycle()
    val signingOut by viewModel.signingOut.collectAsStateWithLifecycle()
    val signedIn = session as? SessionState.SignedIn ?: return LoadingState()
    ProfileScreen(profile = signedIn.profile, signingOut = signingOut, onBack = onBack, onLogout = viewModel::logout)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileScreen(profile: MeResponse, signingOut: Boolean, onBack: () -> Unit, onLogout: () -> Unit) {
    var confirm by rememberSaveable { mutableStateOf(false) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.profile_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(Spacing.md),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val rows = listOf(
                R.string.profile_name to profile.user.fullName,
                R.string.profile_email to profile.user.email,
                R.string.profile_gym to profile.gym.name,
                R.string.profile_role to profile.role.name,
                R.string.profile_timezone to profile.gym.timezone,
                R.string.profile_server to BuildConfig.API_BASE_URL,
                R.string.profile_version to BuildConfig.VERSION_NAME,
            )
            items(rows, key = { it.first }) { (label, value) ->
                Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                    ListItem(
                        headlineContent = { Text(value) },
                        overlineContent = { Text(stringResource(label)) },
                    )
                    HorizontalDivider()
                }
            }
            item {
                GymFlowSecondaryButton(
                    text = stringResource(R.string.profile_logout),
                    onClick = { confirm = true },
                    enabled = !signingOut,
                    modifier = Modifier.widthIn(max = 720.dp).padding(top = Spacing.lg),
                )
            }
        }
    }
    if (confirm) {
        ConfirmDialog(
            title = stringResource(R.string.profile_logout_confirm_title),
            message = stringResource(R.string.profile_logout_confirm_body),
            confirmLabel = stringResource(R.string.profile_logout),
            onConfirm = {
                confirm = false
                onLogout()
            },
            onDismiss = { confirm = false },
        )
    }
}

// ---------------------------------------------------------------- Previews

internal val PreviewProfile = MeResponse(
    sessionId = "s",
    user = UserDto("u", "owner@gymflow.local", "Dev Owner"),
    gym = GymDto("g", "GymFlow Dev Gym", "dev-gym", "Asia/Karachi", "PKR"),
    role = RoleDto("owner", "Owner"),
    permissions = listOf("gym.read", "branches.read"),
    allBranches = true,
    branches = listOf(BranchDto("b1", "Main Branch", "MAIN"), BranchDto("b2", "Gulberg", "GLB")),
)

@Preview(showBackground = true)
@Composable
private fun DashboardPreview() {
    GymFlowTheme {
        DashboardScreen(PreviewProfile, offline = true, unsyncedCount = 2, refreshing = false, onRefresh = {}, onOpenProfile = {})
    }
}

@Preview(showBackground = true)
@Composable
private fun ProfilePreview() {
    GymFlowTheme { ProfileScreen(PreviewProfile, signingOut = false, onBack = {}, onLogout = {}) }
}

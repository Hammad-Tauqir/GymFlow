package com.hammadtauqir.gymflow.feature.members

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.PersonAdd
import androidx.compose.material.icons.outlined.PersonOff
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.data.members.Gender
import com.hammadtauqir.gymflow.data.members.MemberBranchDto
import com.hammadtauqir.gymflow.data.members.MemberDto
import com.hammadtauqir.gymflow.data.members.MemberStatsDto
import com.hammadtauqir.gymflow.data.members.MemberStatus
import com.hammadtauqir.gymflow.ui.designsystem.EmptyState
import com.hammadtauqir.gymflow.ui.designsystem.ErrorState
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowPrimaryButton
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowSecondaryButton
import com.hammadtauqir.gymflow.ui.designsystem.GymFlowTextField
import com.hammadtauqir.gymflow.ui.designsystem.InlineBanner
import com.hammadtauqir.gymflow.ui.designsystem.LoadingState
import com.hammadtauqir.gymflow.ui.designsystem.MessageState
import com.hammadtauqir.gymflow.ui.designsystem.Spacing
import com.hammadtauqir.gymflow.ui.theme.GymFlowTheme
import kotlinx.serialization.Serializable

// ---------------------------------------------------------------- Routes

@Serializable data object MemberListDestination
@Serializable data class MemberDetailDestination(val id: String)
/** [memberId] null = register a new member. */
@Serializable data class MemberFormDestination(val memberId: String? = null)

private val ContentMaxWidth = 720.dp

/** Shown when a route is opened without the permission it needs (the server would refuse anyway). */
@Composable
fun MemberAccessDenied(onBack: () -> Unit) {
    MessageState(
        icon = Icons.Outlined.PersonOff,
        title = stringResource(R.string.member_error_forbidden),
        actionLabel = stringResource(R.string.common_back),
        onAction = onBack,
    )
}

// ---------------------------------------------------------------- List

@Composable
fun MemberListRoute(
    onBack: () -> Unit,
    onOpenMember: (String) -> Unit,
    onAddMember: () -> Unit,
    viewModel: MemberListViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MemberListScreen(
        state = state,
        onBack = onBack,
        onQueryChange = viewModel::onQueryChange,
        onStatusChange = viewModel::onStatusChange,
        onRefresh = viewModel::refresh,
        onLoadMore = viewModel::loadMore,
        onOpenMember = onOpenMember,
        onAddMember = onAddMember,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberListScreen(
    state: MemberListUiState,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onStatusChange: (MemberStatus?) -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenMember: (String) -> Unit,
    onAddMember: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.members_title)) },
                navigationIcon = { BackButton(onBack) },
            )
        },
        floatingActionButton = {
            if (state.canCreate && !state.offline) {
                ExtendedFloatingActionButton(
                    onClick = onAddMember,
                    icon = { Icon(Icons.Outlined.PersonAdd, contentDescription = null) },
                    text = { Text(stringResource(R.string.members_add)) },
                )
            }
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize().padding(padding),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = Spacing.md, end = Spacing.md, top = Spacing.sm, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                item(key = "header") {
                    Column(
                        Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                    ) {
                        if (state.offline) {
                            InlineBanner(
                                state.lastSyncedAt?.let { stringResource(R.string.members_offline_since, formatSyncTime(it)) }
                                    ?: stringResource(R.string.members_offline_never),
                            )
                        }
                        if (state.error != null && state.items.isNotEmpty()) {
                            InlineBanner(stringResource(state.error), isError = true)
                        }
                        state.stats?.let { StatsRow(it) }
                        SearchField(state.query, onQueryChange)
                        StatusFilters(state.status, onStatusChange)
                    }
                }
                when {
                    state.items.isEmpty() && state.loading -> item(key = "loading") {
                        LoadingState(Modifier.heightIn(min = 240.dp))
                    }
                    state.items.isEmpty() && state.error != null -> item(key = "error") {
                        ErrorState(
                            title = stringResource(R.string.members_load_error),
                            body = stringResource(state.error),
                            onRetry = onRefresh,
                            modifier = Modifier.heightIn(min = 240.dp),
                        )
                    }
                    state.items.isEmpty() -> item(key = "empty") {
                        val filtered = state.query.isNotBlank() || state.status != null
                        EmptyState(
                            title = stringResource(if (filtered) R.string.members_no_results else R.string.members_empty),
                            body = if (filtered) null else stringResource(R.string.members_empty_body),
                            modifier = Modifier.heightIn(min = 240.dp),
                        )
                    }
                }
                items(state.items, key = { it.id }) { member ->
                    MemberRow(member, onClick = { onOpenMember(member.id) })
                }
                if (state.hasMore) {
                    item(key = "more") {
                        LaunchedEffect(state.items.size) { onLoadMore() }
                        val label = stringResource(R.string.members_loading_more)
                        Box(Modifier.fillMaxWidth().padding(Spacing.md), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.padding(Spacing.xs))
                            Text(label, Modifier.padding(top = 56.dp), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BackButton(onBack: () -> Unit) {
    IconButton(onClick = onBack) {
        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.common_back))
    }
}

@Composable
private fun StatsRow(stats: MemberStatsDto) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        StatTile(R.string.members_stats_total, stats.total)
        StatTile(R.string.members_stats_active, stats.active)
        StatTile(R.string.members_stats_new, stats.newThisMonth)
        StatTile(R.string.members_stats_inactive, stats.inactive)
        StatTile(R.string.members_stats_suspended, stats.suspended)
    }
}

@Composable
private fun StatTile(label: Int, value: Int) {
    ElevatedCard {
        Column(Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm)) {
            Text(value.toString(), style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(label),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SearchField(query: String, onQueryChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onQueryChange,
        label = { Text(stringResource(R.string.members_search)) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQueryChange("") }) {
                    Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.members_clear_search))
                }
            }
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun StatusFilters(selected: MemberStatus?, onSelect: (MemberStatus?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelect(null) },
            label = { Text(stringResource(R.string.members_filter_all)) },
        )
        MemberStatus.entries.forEach { status ->
            FilterChip(
                selected = selected == status,
                onClick = { onSelect(status) },
                label = { Text(stringResource(status.labelRes())) },
            )
        }
    }
}

@Composable
private fun MemberRow(member: MemberDto, onClick: () -> Unit) {
    Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth()) {
        ListItem(
            headlineContent = { Text(member.fullName) },
            supportingContent = {
                Text(stringResource(R.string.member_row_summary, member.memberCode, member.phone, member.branch.name))
            },
            trailingContent = { MemberStatusChip(member.status) },
            modifier = Modifier.clickable(onClick = onClick),
        )
        HorizontalDivider()
    }
}

// ---------------------------------------------------------------- Details

@Composable
fun MemberDetailRoute(
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    viewModel: MemberDetailViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    MemberDetailScreen(
        state = state,
        onBack = onBack,
        onEdit = onEdit,
        onRetry = viewModel::refresh,
        onStatusAction = viewModel::changeStatus,
        onMessageShown = viewModel::messageShown,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberDetailScreen(
    state: MemberDetailUiState,
    onBack: () -> Unit,
    onEdit: (String) -> Unit,
    onRetry: () -> Unit,
    onStatusAction: (StatusAction, String) -> Unit,
    onMessageShown: () -> Unit,
) {
    val member = state.member
    var pendingAction by rememberSaveable { mutableStateOf<StatusAction?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val message = state.message?.let { stringResource(it) }
    LaunchedEffect(message) {
        if (message != null) {
            snackbar.showSnackbar(message)
            onMessageShown()
        }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(member?.fullName ?: stringResource(R.string.member_detail_title)) },
                navigationIcon = { BackButton(onBack) },
                actions = {
                    if (member != null && state.canEdit && !state.offline && !state.notFound) {
                        IconButton(onClick = { onEdit(member.id) }) {
                            Icon(Icons.Outlined.Edit, contentDescription = stringResource(R.string.member_edit))
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                state.notFound -> MessageState(
                    icon = Icons.Outlined.PersonOff,
                    title = stringResource(R.string.member_not_found),
                    body = stringResource(R.string.member_not_found_body),
                    actionLabel = stringResource(R.string.common_back),
                    onAction = onBack,
                )
                member == null && state.loading -> LoadingState()
                member == null -> ErrorState(
                    title = stringResource(state.error ?: R.string.member_error_network),
                    onRetry = onRetry,
                )
                else -> MemberDetailContent(state, member, onRequestAction = { pendingAction = it })
            }
        }
    }
    val action = pendingAction
    if (action != null && member != null) {
        StatusChangeDialog(
            action = action,
            memberName = member.fullName,
            onConfirm = { reason ->
                pendingAction = null
                onStatusAction(action, reason)
            },
            onDismiss = { pendingAction = null },
        )
    }
}

@Composable
private fun MemberDetailContent(state: MemberDetailUiState, member: MemberDto, onRequestAction: (StatusAction) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        item(key = "banners") {
            Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                if (state.offline) {
                    InlineBanner(stringResource(R.string.member_offline_detail, state.syncedAt?.let(::formatSyncTime) ?: "-"))
                }
                state.error?.let { InlineBanner(stringResource(it), isError = true) }
            }
        }
        item(key = "header") {
            ElevatedCard(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth()) {
                Column(Modifier.padding(Spacing.md), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text(member.fullName, style = MaterialTheme.typography.headlineSmall)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        Text(member.memberCode, style = MaterialTheme.typography.titleMedium)
                        MemberStatusChip(member.status)
                    }
                    Text(member.branch.name, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        val rows = buildList {
            add(R.string.member_field_phone to member.phone)
            member.email?.let { add(R.string.member_field_email_plain to it) }
            member.gender?.let { add(R.string.member_field_gender to null) }
            member.dateOfBirth?.let { add(R.string.member_field_dob_plain to it) }
            member.addressLine?.let { add(R.string.member_field_address_plain to it) }
            member.city?.let { add(R.string.member_field_city_plain to it) }
            add(R.string.member_field_joined to isoDay(member.createdAt))
            member.statusReason?.takeIf { member.status != MemberStatus.ACTIVE }
                ?.let { add(R.string.member_field_status_reason to it) }
            member.notes?.let { add(R.string.member_field_notes_plain to it) }
        }
        items(rows, key = { it.first }) { (label, value) ->
            DetailRow(stringResource(label), value ?: stringResource(member.gender.labelRes()))
        }
        if (member.emergencyContactName != null || member.emergencyContactPhone != null) {
            item(key = "emergency") {
                DetailRow(
                    stringResource(R.string.member_field_emergency_plain),
                    stringResource(
                        R.string.member_emergency_summary,
                        member.emergencyContactName.orEmpty(),
                        member.emergencyContactRelation.orEmpty(),
                        member.emergencyContactPhone.orEmpty(),
                    ),
                )
            }
        }
        if (state.availableActions.isNotEmpty()) {
            item(key = "actions") {
                Column(
                    Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(top = Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    if (state.offline) InlineBanner(stringResource(R.string.members_offline_writes))
                    state.availableActions.forEach { action ->
                        GymFlowSecondaryButton(
                            text = stringResource(action.labelRes()),
                            onClick = { onRequestAction(action) },
                            enabled = !state.offline && !state.actionInProgress,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth()) {
        ListItem(headlineContent = { Text(value) }, overlineContent = { Text(label) })
        HorizontalDivider()
    }
}

private fun StatusAction.labelRes() = when (this) {
    StatusAction.DEACTIVATE -> R.string.member_deactivate
    StatusAction.SUSPEND -> R.string.member_suspend
    StatusAction.REACTIVATE -> R.string.member_reactivate
}

@Composable
private fun StatusChangeDialog(action: StatusAction, memberName: String, onConfirm: (String) -> Unit, onDismiss: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    val (title, body) = when (action) {
        StatusAction.DEACTIVATE -> R.string.member_confirm_deactivate_title to R.string.member_confirm_deactivate_body
        StatusAction.SUSPEND -> R.string.member_confirm_suspend_title to R.string.member_confirm_suspend_body
        StatusAction.REACTIVATE -> R.string.member_confirm_reactivate_title to R.string.member_confirm_reactivate_body
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(title, memberName)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                Text(stringResource(body))
                OutlinedTextField(
                    value = reason,
                    onValueChange = { if (it.length <= 300) reason = it },
                    label = { Text(stringResource(R.string.member_reason_optional)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(reason) }) { Text(stringResource(action.labelRes())) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

// ---------------------------------------------------------------- Register / edit

@Composable
fun MemberFormRoute(
    onClose: () -> Unit,
    onSaved: (memberId: String, isNew: Boolean) -> Unit,
    viewModel: MemberFormViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.savedMemberId) {
        state.savedMemberId?.let { onSaved(it, !state.isEdit) }
    }
    MemberFormScreen(
        state = state,
        onClose = onClose,
        onFieldChange = viewModel::onFieldChange,
        onGenderChange = viewModel::onGenderChange,
        onBranchChange = viewModel::onBranchChange,
        onSubmit = { viewModel.submit() },
        onConfirmDuplicate = viewModel::confirmDuplicate,
        onDismissDuplicates = viewModel::dismissDuplicates,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MemberFormScreen(
    state: MemberFormUiState,
    onClose: () -> Unit,
    onFieldChange: (MemberField, String) -> Unit,
    onGenderChange: (Gender?) -> Unit,
    onBranchChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onConfirmDuplicate: () -> Unit,
    onDismissDuplicates: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (state.isEdit) R.string.member_edit_title else R.string.member_register_title)) },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.common_cancel))
                    }
                },
            )
        },
    ) { padding ->
        if (state.loading) {
            LoadingState(Modifier.padding(padding))
            return@Scaffold
        }
        val enabled = !state.submitting
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(Spacing.md),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            item(key = "top") {
                Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                    state.formError?.let { InlineBanner(stringResource(it), isError = true) }
                    if (!state.isEdit) {
                        Text(
                            stringResource(R.string.member_code_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (state.showBranchPicker) {
                        Text(stringResource(R.string.member_field_branch), style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                            state.branches.forEach { branch ->
                                FilterChip(
                                    selected = state.form.branchId == branch.id,
                                    onClick = { onBranchChange(branch.id) },
                                    enabled = enabled,
                                    label = { Text(branch.name) },
                                )
                            }
                        }
                        state.fieldErrors[null]?.let {
                            Text(stringResource(it.message), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
            items(MemberField.entries, key = { it.name }) { field ->
                Column(Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth()) {
                    val error = state.fieldErrors[field]?.let { e ->
                        if (e.arg != null) stringResource(e.message, e.arg) else stringResource(e.message)
                    }
                    if (field == MemberField.NOTES) {
                        OutlinedTextField(
                            value = state.form.value(field),
                            onValueChange = { onFieldChange(field, it) },
                            label = { Text(stringResource(field.label)) },
                            enabled = enabled,
                            isError = error != null,
                            supportingText = error?.let { { Text(it) } },
                            minLines = 3,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        GymFlowTextField(
                            value = state.form.value(field),
                            onValueChange = { onFieldChange(field, it) },
                            label = stringResource(field.label),
                            enabled = enabled,
                            errorText = error,
                            keyboardType = field.keyboardType(),
                        )
                    }
                    if (field == MemberField.EMAIL) GenderPicker(state.form.gender, enabled, onGenderChange)
                }
            }
            item(key = "submit") {
                GymFlowPrimaryButton(
                    text = stringResource(R.string.member_save),
                    onClick = onSubmit,
                    loading = state.submitting,
                    modifier = Modifier.widthIn(max = ContentMaxWidth).padding(top = Spacing.md),
                )
            }
        }
    }
    state.duplicates?.let { matches ->
        val otherBranch = stringResource(R.string.member_duplicate_other_branch)
        val list = matches.joinToString("\n") { "• ${it.memberCode} – ${it.name ?: otherBranch}" }
        AlertDialog(
            onDismissRequest = onDismissDuplicates,
            title = { Text(stringResource(R.string.member_duplicate_title)) },
            text = { Text(stringResource(R.string.member_duplicate_body, list)) },
            confirmButton = { TextButton(onClick = onConfirmDuplicate) { Text(stringResource(R.string.member_duplicate_confirm)) } },
            dismissButton = { TextButton(onClick = onDismissDuplicates) { Text(stringResource(R.string.member_duplicate_review)) } },
        )
    }
}

private fun MemberField.keyboardType() = when (this) {
    MemberField.PHONE, MemberField.EMERGENCY_PHONE -> KeyboardType.Phone
    MemberField.EMAIL -> KeyboardType.Email
    MemberField.DATE_OF_BIRTH -> KeyboardType.Number
    else -> KeyboardType.Text
}

@Composable
private fun GenderPicker(selected: Gender?, enabled: Boolean, onSelect: (Gender?) -> Unit) {
    Column(Modifier.padding(top = Spacing.sm)) {
        Text(stringResource(R.string.member_field_gender), style = MaterialTheme.typography.titleSmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            (listOf<Gender?>(null) + Gender.entries).forEach { gender ->
                FilterChip(
                    selected = selected == gender,
                    onClick = { onSelect(gender) },
                    enabled = enabled,
                    label = { Text(stringResource(gender.labelRes())) },
                )
            }
        }
    }
}

// ---------------------------------------------------------------- Previews

private val PreviewMember = MemberDto(
    id = "m1",
    memberCode = "M00042",
    firstName = "Ali",
    lastName = "Khan",
    phone = "+923001234567",
    email = "ali@example.com",
    gender = Gender.MALE,
    status = MemberStatus.ACTIVE,
    branch = MemberBranchDto("b1", "Main Branch", "MAIN"),
    createdAt = "2026-12-10T06:10:42.000Z",
    updatedAt = "2026-12-10T06:10:42.000Z",
)

@Preview(showBackground = true)
@Composable
private fun MemberListPreview() {
    GymFlowTheme {
        MemberListScreen(
            state = MemberListUiState(
                items = listOf(PreviewMember, PreviewMember.copy(id = "m2", firstName = "Sara", memberCode = "M00043", status = MemberStatus.SUSPENDED)),
                stats = MemberStatsDto(2, 1, 0, 1, 2),
                canCreate = true,
            ),
            onBack = {}, onQueryChange = {}, onStatusChange = {}, onRefresh = {}, onLoadMore = {}, onOpenMember = {}, onAddMember = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MemberDetailPreview() {
    GymFlowTheme {
        MemberDetailScreen(
            state = MemberDetailUiState(member = PreviewMember, loading = false, canEdit = true, canDeactivate = true, canReactivate = true),
            onBack = {}, onEdit = {}, onRetry = {}, onStatusAction = { _, _ -> }, onMessageShown = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun MemberFormPreview() {
    GymFlowTheme {
        MemberFormScreen(
            state = MemberFormUiState(branches = listOf(), formError = R.string.member_error_fix_fields),
            onClose = {}, onFieldChange = { _, _ -> }, onGenderChange = {}, onBranchChange = {}, onSubmit = {},
            onConfirmDuplicate = {}, onDismissDuplicates = {},
        )
    }
}

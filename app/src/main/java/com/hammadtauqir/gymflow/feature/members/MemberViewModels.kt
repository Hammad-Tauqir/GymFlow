package com.hammadtauqir.gymflow.feature.members

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.core.network.AppError
import com.hammadtauqir.gymflow.core.network.BranchDto
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.core.network.appError
import com.hammadtauqir.gymflow.data.auth.AuthRepository
import com.hammadtauqir.gymflow.data.auth.SessionState
import com.hammadtauqir.gymflow.data.members.DuplicateDetails
import com.hammadtauqir.gymflow.data.members.DuplicateMatch
import com.hammadtauqir.gymflow.data.members.Gender
import com.hammadtauqir.gymflow.data.members.MemberDto
import com.hammadtauqir.gymflow.data.members.MemberForm
import com.hammadtauqir.gymflow.data.members.MemberQuery
import com.hammadtauqir.gymflow.data.members.MemberRepository
import com.hammadtauqir.gymflow.data.members.MemberStatsDto
import com.hammadtauqir.gymflow.data.members.MemberStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject

private fun AuthRepository.currentProfile(): MeResponse? =
    (sessionState.value as? SessionState.SignedIn)?.profile

// ---------------------------------------------------------------- List

data class MemberListUiState(
    val query: String = "",
    val status: MemberStatus? = null,
    val items: List<MemberDto> = emptyList(),
    val stats: MemberStatsDto? = null,
    val page: Int = 0,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    /** Showing the Room cache because the server could not be reached. */
    val offline: Boolean = false,
    val lastSyncedAt: Long? = null,
    @StringRes val error: Int? = null,
    val canCreate: Boolean = false,
)

@HiltViewModel
class MemberListViewModel @Inject constructor(
    private val repository: MemberRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val profile = authRepository.currentProfile()
    private val _state = MutableStateFlow(MemberListUiState(canCreate = profile?.can(MemberPermissions.CREATE) == true))
    val state: StateFlow<MemberListUiState> = _state.asStateFlow()

    private var loadJob: Job? = null

    init {
        load(Mode.INITIAL)
        // A member was registered/edited/(de)activated elsewhere: reload the first page.
        viewModelScope.launch { repository.changes.drop(1).collect { load(Mode.REFRESH) } }
    }

    fun onQueryChange(text: String) {
        if (text == _state.value.query) return
        _state.update { it.copy(query = text) }
        load(Mode.INITIAL, debounceMs = SEARCH_DEBOUNCE_MS)
    }

    fun onStatusChange(status: MemberStatus?) {
        if (status == _state.value.status) return
        _state.update { it.copy(status = status) }
        load(Mode.INITIAL)
    }

    fun refresh() = load(Mode.REFRESH)

    fun loadMore() {
        val s = _state.value
        if (!s.hasMore || s.loading || s.loadingMore || s.refreshing) return
        load(Mode.MORE)
    }

    private enum class Mode { INITIAL, REFRESH, MORE }

    private fun load(mode: Mode, debounceMs: Long = 0) {
        val gymId = profile?.gym?.id ?: return
        loadJob?.cancel()
        _state.update {
            it.copy(
                loading = mode == Mode.INITIAL,
                refreshing = mode == Mode.REFRESH,
                loadingMore = mode == Mode.MORE,
                error = null,
            )
        }
        loadJob = viewModelScope.launch {
            if (debounceMs > 0) delay(debounceMs)
            val current = _state.value
            val query = MemberQuery(current.query, current.status)
            val page = if (mode == Mode.MORE) current.page + 1 else 1
            repository.page(gymId, query, page)
                .onSuccess { result ->
                    val stats = if (mode == Mode.MORE) current.stats else repository.stats(gymId).getOrNull() ?: current.stats
                    _state.update {
                        it.copy(
                            items = if (mode == Mode.MORE) (it.items + result.items).distinctBy(MemberDto::id) else result.items,
                            page = page,
                            hasMore = page < result.totalPages,
                            stats = stats,
                            offline = false,
                            lastSyncedAt = null,
                        ).idle()
                    }
                }
                .onFailure { e ->
                    when (val error = e.appError) {
                        AppError.Network -> {
                            val cached = repository.cached(gymId, query)
                            val cachedStats = repository.cachedStats(gymId)
                            _state.update {
                                it.copy(
                                    items = if (mode == Mode.MORE) it.items else cached.items,
                                    hasMore = false,
                                    stats = cachedStats ?: it.stats,
                                    offline = true,
                                    lastSyncedAt = cached.lastSyncedAt,
                                ).idle()
                            }
                        }
                        else -> _state.update { it.copy(error = memberErrorMessage(error)).idle() }
                    }
                }
        }
    }

    private fun MemberListUiState.idle() = copy(loading = false, refreshing = false, loadingMore = false)

    companion object {
        const val SEARCH_DEBOUNCE_MS = 350L
    }
}

// ---------------------------------------------------------------- Details

enum class StatusAction(val target: MemberStatus) {
    DEACTIVATE(MemberStatus.INACTIVE),
    SUSPEND(MemberStatus.SUSPENDED),
    REACTIVATE(MemberStatus.ACTIVE),
}

data class MemberDetailUiState(
    val member: MemberDto? = null,
    val loading: Boolean = true,
    val offline: Boolean = false,
    val syncedAt: Long? = null,
    val notFound: Boolean = false,
    val actionInProgress: Boolean = false,
    @StringRes val error: Int? = null,
    @StringRes val message: Int? = null,
    val canEdit: Boolean = false,
    val canDeactivate: Boolean = false,
    val canReactivate: Boolean = false,
) {
    /** Actions allowed for the member's current status and the user's permissions. */
    val availableActions: List<StatusAction>
        get() = when (member?.status) {
            MemberStatus.ACTIVE -> listOfNotNull(
                StatusAction.SUSPEND.takeIf { canDeactivate },
                StatusAction.DEACTIVATE.takeIf { canDeactivate },
            )
            MemberStatus.SUSPENDED -> listOfNotNull(
                StatusAction.REACTIVATE.takeIf { canReactivate },
                StatusAction.DEACTIVATE.takeIf { canDeactivate },
            )
            MemberStatus.INACTIVE -> listOfNotNull(StatusAction.REACTIVATE.takeIf { canReactivate })
            null -> emptyList()
        }
}

@HiltViewModel
class MemberDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: MemberRepository,
    authRepository: AuthRepository,
) : ViewModel() {

    private val memberId: String = checkNotNull(savedStateHandle["id"]) { "member id missing" }
    private val profile = authRepository.currentProfile()
    private val _state = MutableStateFlow(
        MemberDetailUiState(
            canEdit = profile?.can(MemberPermissions.UPDATE) == true,
            canDeactivate = profile?.can(MemberPermissions.DEACTIVATE) == true,
            canReactivate = profile?.can(MemberPermissions.REACTIVATE) == true,
        ),
    )
    val state: StateFlow<MemberDetailUiState> = _state.asStateFlow()

    init {
        profile?.gym?.id?.let { gymId ->
            viewModelScope.launch {
                repository.observe(gymId, memberId).collect { cached ->
                    _state.update { it.copy(member = cached?.member, syncedAt = cached?.syncedAt) }
                }
            }
        }
        refresh()
    }

    fun refresh() {
        val gymId = profile?.gym?.id ?: return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            repository.refresh(gymId, memberId)
                .onSuccess { _state.update { it.copy(loading = false, offline = false, notFound = false) } }
                .onFailure { e ->
                    val error = e.appError
                    _state.update {
                        when {
                            error == AppError.Network -> it.copy(loading = false, offline = true)
                            error is AppError.Api && error.status in setOf(403, 404) ->
                                it.copy(loading = false, notFound = true, offline = false)
                            else -> it.copy(loading = false, error = memberErrorMessage(error))
                        }
                    }
                }
        }
    }

    fun changeStatus(action: StatusAction, reason: String) {
        val gymId = profile?.gym?.id ?: return
        val s = _state.value
        if (s.actionInProgress || s.member == null) return
        if (s.offline) {
            _state.update { it.copy(error = R.string.members_offline_writes) }
            return
        }
        _state.update { it.copy(actionInProgress = true, error = null, message = null) }
        viewModelScope.launch {
            val result = when (action) {
                StatusAction.REACTIVATE -> repository.reactivate(gymId, memberId, reason)
                else -> repository.deactivate(gymId, memberId, action.target, reason)
            }
            result
                .onSuccess { _state.update { it.copy(actionInProgress = false, message = R.string.member_status_updated) } }
                .onFailure { e ->
                    val error = e.appError
                    _state.update {
                        it.copy(
                            actionInProgress = false,
                            offline = it.offline || error == AppError.Network,
                            error = memberErrorMessage(error),
                        )
                    }
                }
        }
    }

    fun messageShown() = _state.update { it.copy(message = null) }
}

// ---------------------------------------------------------------- Register / edit form

data class MemberFormUiState(
    val isEdit: Boolean = false,
    val form: MemberForm = MemberForm(),
    val branches: List<BranchDto> = emptyList(),
    val fieldErrors: Map<MemberField?, FieldError> = emptyMap(),
    val loading: Boolean = false,
    val submitting: Boolean = false,
    @StringRes val formError: Int? = null,
    /** Non-null while the "possible duplicate" dialog is shown. */
    val duplicates: List<DuplicateMatch>? = null,
    /** Set once saved; the screen navigates away. */
    val savedMemberId: String? = null,
) {
    val showBranchPicker: Boolean get() = branches.size > 1
}

@HiltViewModel
class MemberFormViewModel @Inject constructor(
    private val savedStateHandle: SavedStateHandle,
    private val repository: MemberRepository,
    private val json: Json,
    authRepository: AuthRepository,
) : ViewModel() {

    private val memberId: String? = savedStateHandle["memberId"]
    private val profile = authRepository.currentProfile()
    private var original: MemberDto? = null
    private var dirty = false

    internal var today: () -> String = ::todayIso

    private val _state = MutableStateFlow(
        MemberFormUiState(
            isEdit = memberId != null,
            branches = profile?.branches.orEmpty(),
            form = MemberForm(branchId = profile?.branches?.singleOrNull()?.id),
            loading = memberId != null,
        ),
    )
    val state: StateFlow<MemberFormUiState> = _state.asStateFlow()

    /**
     * One key per registration attempt, kept across process death. A retry of the same content
     * reuses it (the server replays the first result); editing the form starts a new attempt.
     */
    private var idempotencyKey: String
        get() = savedStateHandle.get<String>(KEY_IDEMPOTENCY) ?: newKey()
        set(value) { savedStateHandle[KEY_IDEMPOTENCY] = value }

    private fun newKey(): String = UUID.randomUUID().toString().also { idempotencyKey = it }

    init {
        if (memberId != null) loadOriginal(memberId)
    }

    private fun loadOriginal(id: String) {
        val gymId = profile?.gym?.id ?: return
        viewModelScope.launch {
            repository.observe(gymId, id).first()?.let { prefill(it.member) }
            repository.refresh(gymId, id)
                .onSuccess { prefill(it) }
                .onFailure { e ->
                    _state.update { it.copy(formError = memberErrorMessage(e.appError)) }
                }
            _state.update { it.copy(loading = false) }
        }
    }

    private fun prefill(member: MemberDto) {
        original = member
        if (!dirty) _state.update { it.copy(form = MemberForm.from(member)) }
    }

    fun onFieldChange(field: MemberField, value: String) = edit { it.with(field, value) }.also {
        _state.update { s -> s.copy(fieldErrors = s.fieldErrors - field) }
    }

    fun onGenderChange(gender: Gender?) = edit { it.copy(gender = gender) }

    fun onBranchChange(branchId: String) = edit { it.copy(branchId = branchId) }.also {
        _state.update { s -> s.copy(fieldErrors = s.fieldErrors - null) }
    }

    private fun edit(change: (MemberForm) -> MemberForm) {
        dirty = true
        if (memberId == null) newKey()
        _state.update { it.copy(form = change(it.form), formError = null) }
    }

    fun submit(confirmDuplicate: Boolean = false) {
        val s = _state.value
        val gymId = profile?.gym?.id ?: return
        if (s.submitting || s.loading) return
        val errors = validateMemberForm(s.form, requireBranch = !s.isEdit && s.branches.size > 1, today = today())
        if (errors.isNotEmpty()) {
            _state.update { it.copy(fieldErrors = errors, formError = R.string.member_error_fix_fields) }
            return
        }
        val existing = original
        if (s.isEdit && existing == null) return
        _state.update { it.copy(submitting = true, formError = null, fieldErrors = emptyMap(), duplicates = null) }
        viewModelScope.launch {
            val result = if (existing != null) {
                repository.update(gymId, existing, s.form, confirmDuplicate)
            } else {
                repository.create(gymId, s.form, idempotencyKey, confirmDuplicate)
            }
            result
                .onSuccess { saved -> _state.update { it.copy(submitting = false, savedMemberId = saved.id) } }
                .onFailure { e -> handleFailure(e.appError) }
        }
    }

    fun confirmDuplicate() {
        _state.update { it.copy(duplicates = null) }
        submit(confirmDuplicate = true)
    }

    fun dismissDuplicates() = _state.update { it.copy(duplicates = null) }

    private fun handleFailure(error: AppError) {
        if (error is AppError.Api) {
            when (error.code) {
                "POSSIBLE_DUPLICATE" -> {
                    val matches = error.envelope?.details
                        ?.let { runCatching { json.decodeFromJsonElement(DuplicateDetails.serializer(), it) }.getOrNull() }
                        ?.matches
                        .orEmpty()
                    _state.update { it.copy(submitting = false, duplicates = matches) }
                    return
                }
                "INVALID_PHONE" -> {
                    val field = if (error.envelope?.details?.toString()?.contains("emergencyContactPhone") == true) {
                        MemberField.EMERGENCY_PHONE
                    } else {
                        MemberField.PHONE
                    }
                    fieldError(field, R.string.member_error_server_phone)
                    return
                }
                "INVALID_DATE_OF_BIRTH" -> {
                    fieldError(MemberField.DATE_OF_BIRTH, R.string.member_error_server_dob)
                    return
                }
                "BRANCH_REQUIRED" -> {
                    _state.update {
                        it.copy(
                            submitting = false,
                            fieldErrors = it.fieldErrors + (null to FieldError(R.string.member_error_branch)),
                            formError = R.string.member_error_branch_required,
                        )
                    }
                    return
                }
            }
        }
        _state.update { it.copy(submitting = false, formError = memberErrorMessage(error)) }
    }

    private fun fieldError(field: MemberField, @StringRes message: Int) = _state.update {
        it.copy(
            submitting = false,
            fieldErrors = it.fieldErrors + (field to FieldError(message)),
            formError = R.string.member_error_fix_fields,
        )
    }

    private companion object {
        const val KEY_IDEMPOTENCY = "idempotencyKey"
    }
}

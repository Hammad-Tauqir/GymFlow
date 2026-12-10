package com.hammadtauqir.gymflow.feature.members

import com.hammadtauqir.gymflow.core.network.AppError
import com.hammadtauqir.gymflow.core.network.AppException
import com.hammadtauqir.gymflow.core.network.BranchDto
import com.hammadtauqir.gymflow.core.network.ErrorEnvelope
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.data.auth.AuthRepository
import com.hammadtauqir.gymflow.data.auth.SessionState
import com.hammadtauqir.gymflow.data.members.CachedMember
import com.hammadtauqir.gymflow.data.members.CachedMembers
import com.hammadtauqir.gymflow.data.members.MemberBranchDto
import com.hammadtauqir.gymflow.data.members.MemberDto
import com.hammadtauqir.gymflow.data.members.MemberForm
import com.hammadtauqir.gymflow.data.members.MemberPageDto
import com.hammadtauqir.gymflow.data.members.MemberQuery
import com.hammadtauqir.gymflow.data.members.MemberRepository
import com.hammadtauqir.gymflow.data.members.MemberStatsDto
import com.hammadtauqir.gymflow.data.members.MemberStatus
import com.hammadtauqir.gymflow.testutil.sampleProfile
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.JsonElement

fun sampleMember(
    id: String = "m1",
    firstName: String = "Ali",
    status: MemberStatus = MemberStatus.ACTIVE,
    notes: String? = null,
    email: String? = null,
) = MemberDto(
    id = id,
    memberCode = "M0000${id.takeLast(1)}",
    firstName = firstName,
    lastName = "Khan",
    phone = "+923001234567",
    email = email,
    notes = notes,
    status = status,
    branch = MemberBranchDto("b1", "Main", "MAIN"),
    createdAt = "2026-12-10T06:00:00.000Z",
    updatedAt = "2026-12-10T06:00:00.000Z",
)

fun memberProfile(vararg permissions: String, branches: List<BranchDto> = sampleProfile.branches): MeResponse =
    sampleProfile.copy(permissions = permissions.toList(), branches = branches)

val ALL_MEMBER_PERMISSIONS = arrayOf(
    MemberPermissions.VIEW,
    MemberPermissions.CREATE,
    MemberPermissions.UPDATE,
    MemberPermissions.DEACTIVATE,
    MemberPermissions.REACTIVATE,
)

class SignedInAuthRepository(profile: MeResponse) : AuthRepository {
    override val sessionState: StateFlow<SessionState> = MutableStateFlow(SessionState.SignedIn(profile))
    override suspend fun restoreSession() = Unit
    override suspend fun login(email: String, password: String, gymSlug: String?) = Result.success(sampleProfile)
    override suspend fun refreshProfile() = Result.success(sampleProfile)
    override suspend fun logout() = Unit
}

fun <T> networkFailure(): Result<T> = Result.failure(AppException(AppError.Network))

fun <T> apiFailure(status: Int, code: String, details: JsonElement? = null): Result<T> =
    Result.failure(AppException(AppError.Api(status, code, "msg", ErrorEnvelope(status, code, "msg", details))))

/** In-memory MemberRepository: scripted server answers plus a simple cache. */
class FakeMemberRepository : MemberRepository {
    val server = mutableListOf<MemberDto>()
    val cache = MutableStateFlow<Map<String, MemberDto>>(emptyMap())
    var offline = false
    var nextWrite: (() -> Result<MemberDto>)? = null
    var refreshResult: ((String) -> Result<MemberDto>)? = null
    val pageCalls = mutableListOf<Pair<MemberQuery, Int>>()
    val createCalls = mutableListOf<Triple<MemberForm, String, Boolean>>()
    val updateCalls = mutableListOf<Pair<MemberForm, Boolean>>()
    val statusCalls = mutableListOf<Pair<MemberStatus, String?>>()
    private val _changes = MutableStateFlow(0L)
    override val changes: StateFlow<Long> = _changes

    override suspend fun page(gymId: String, query: MemberQuery, page: Int, pageSize: Int): Result<MemberPageDto> {
        pageCalls += query to page
        if (offline) return networkFailure()
        val matching = server.filter { m ->
            (query.status == null || m.status == query.status) &&
                (query.text.isBlank() || m.fullName.contains(query.text.trim(), ignoreCase = true))
        }
        val chunk = matching.drop((page - 1) * pageSize).take(pageSize)
        cache.update { it + chunk.associateBy(MemberDto::id) }
        val totalPages = (matching.size + pageSize - 1) / pageSize
        return Result.success(MemberPageDto(chunk, page, pageSize, matching.size, totalPages))
    }

    override suspend fun cached(gymId: String, query: MemberQuery, limit: Int) = CachedMembers(
        cache.value.values.filter { query.text.isBlank() || it.fullName.contains(query.text, ignoreCase = true) },
        lastSyncedAt = if (cache.value.isEmpty()) null else 1_000L,
    )

    override suspend fun stats(gymId: String): Result<MemberStatsDto> =
        if (offline) networkFailure() else Result.success(MemberStatsDto(server.size, server.size, 0, 0, server.size))

    override suspend fun cachedStats(gymId: String): MemberStatsDto? = null

    override fun observe(gymId: String, id: String): Flow<CachedMember?> =
        cache.map { c -> c[id]?.let { CachedMember(it, 1_000L) } }

    override suspend fun refresh(gymId: String, id: String): Result<MemberDto> {
        refreshResult?.let { return it(id) }
        if (offline) return networkFailure()
        val member = server.firstOrNull { it.id == id } ?: return apiFailure(404, "MEMBER_NOT_FOUND")
        cache.update { it + (id to member) }
        return Result.success(member)
    }

    override suspend fun create(gymId: String, form: MemberForm, idempotencyKey: String, confirmDuplicate: Boolean): Result<MemberDto> {
        createCalls += Triple(form, idempotencyKey, confirmDuplicate)
        return write()
    }

    override suspend fun update(gymId: String, original: MemberDto, form: MemberForm, confirmDuplicate: Boolean): Result<MemberDto> {
        updateCalls += form to confirmDuplicate
        return write()
    }

    override suspend fun deactivate(gymId: String, id: String, status: MemberStatus, reason: String?): Result<MemberDto> {
        statusCalls += status to reason
        return write()
    }

    override suspend fun reactivate(gymId: String, id: String, reason: String?): Result<MemberDto> {
        statusCalls += MemberStatus.ACTIVE to reason
        return write()
    }

    private fun write(): Result<MemberDto> {
        val result = nextWrite?.invoke() ?: if (offline) networkFailure() else Result.success(sampleMember())
        result.onSuccess { m ->
            cache.update { it + (m.id to m) }
            _changes.update { it + 1 }
        }
        return result
    }
}

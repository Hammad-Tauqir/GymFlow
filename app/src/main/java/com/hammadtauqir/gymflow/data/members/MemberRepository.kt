package com.hammadtauqir.gymflow.data.members

import com.hammadtauqir.gymflow.core.database.MemberDao
import com.hammadtauqir.gymflow.core.database.MemberEntity
import com.hammadtauqir.gymflow.core.database.SyncStateDao
import com.hammadtauqir.gymflow.core.database.SyncStateEntity
import com.hammadtauqir.gymflow.core.network.AppError
import com.hammadtauqir.gymflow.core.network.apiCall
import com.hammadtauqir.gymflow.core.network.appError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

data class MemberQuery(val text: String = "", val status: MemberStatus? = null)

data class CachedMembers(val items: List<MemberDto>, val lastSyncedAt: Long?)

data class CachedMember(val member: MemberDto, val syncedAt: Long)

/**
 * Cached phones are E.164 (+923001234567). A locally typed number ("0300-123") is reduced to its
 * digits without the trunk 0 so it still matches; anything else is searched as typed.
 */
internal fun offlineSearchTerm(raw: String): String {
    val text = raw.trim()
    if (!Regex("^[+\\d\\s().-]+$").matches(text)) return text
    val digits = text.filter(Char::isDigit).trimStart('0')
    return if (digits.length >= 3) digits else text
}

/**
 * Members are read network-first; every member the server returns is cached in Room so the
 * front desk can still look members up offline. All writes need the server: there is no
 * offline registration and no offline member-code generation.
 */
interface MemberRepository {
    /** Incremented after every successful write so open lists can reload. */
    val changes: StateFlow<Long>

    suspend fun page(gymId: String, query: MemberQuery, page: Int, pageSize: Int = PAGE_SIZE): Result<MemberPageDto>
    suspend fun cached(gymId: String, query: MemberQuery, limit: Int = CACHE_LIMIT): CachedMembers
    suspend fun stats(gymId: String): Result<MemberStatsDto>
    suspend fun cachedStats(gymId: String): MemberStatsDto?
    fun observe(gymId: String, id: String): Flow<CachedMember?>
    suspend fun refresh(gymId: String, id: String): Result<MemberDto>
    suspend fun create(gymId: String, form: MemberForm, idempotencyKey: String, confirmDuplicate: Boolean): Result<MemberDto>
    suspend fun update(gymId: String, original: MemberDto, form: MemberForm, confirmDuplicate: Boolean): Result<MemberDto>
    suspend fun deactivate(gymId: String, id: String, status: MemberStatus, reason: String?): Result<MemberDto>
    suspend fun reactivate(gymId: String, id: String, reason: String?): Result<MemberDto>

    companion object {
        const val PAGE_SIZE = 20
        const val CACHE_LIMIT = 200
    }
}

@Singleton
class DefaultMemberRepository @Inject constructor(
    private val api: MembersApi,
    private val memberDao: MemberDao,
    private val syncStateDao: SyncStateDao,
    private val json: Json,
) : MemberRepository {

    internal var clock: () -> Long = System::currentTimeMillis

    private val _changes = MutableStateFlow(0L)
    override val changes: StateFlow<Long> = _changes.asStateFlow()

    override suspend fun page(gymId: String, query: MemberQuery, page: Int, pageSize: Int): Result<MemberPageDto> =
        apiCall(json) {
            api.list(query.text.trim().ifEmpty { null }, query.status, page, pageSize)
        }.onSuccess { cache(gymId, it.items) }

    override suspend fun cached(gymId: String, query: MemberQuery, limit: Int): CachedMembers {
        val rows = memberDao.search(gymId, offlineSearchTerm(query.text), query.status?.name, limit)
        return CachedMembers(rows.mapNotNull(::decode), memberDao.lastSyncedAt(gymId))
    }

    override suspend fun stats(gymId: String): Result<MemberStatsDto> =
        apiCall(json) { api.stats() }.onSuccess {
            syncStateDao.upsert(SyncStateEntity(gymId, STATS_STREAM, json.encodeToString(it), clock()))
        }

    override suspend fun cachedStats(gymId: String): MemberStatsDto? =
        syncStateDao.get(gymId, STATS_STREAM)?.cursor
            ?.let { runCatching { json.decodeFromString<MemberStatsDto>(it) }.getOrNull() }

    override fun observe(gymId: String, id: String): Flow<CachedMember?> =
        memberDao.observe(gymId, id).map { e -> e?.let { decode(it) }?.let { CachedMember(it, e.syncedAt) } }

    override suspend fun refresh(gymId: String, id: String): Result<MemberDto> =
        apiCall(json) { api.get(id) }
            .onSuccess { cache(gymId, listOf(it)) }
            .onFailure { e ->
                // Gone, moved to a branch this user cannot see, or access revoked: drop the stale copy.
                val error = e.appError
                if (error is AppError.Api && error.status in setOf(403, 404)) memberDao.delete(gymId, id)
            }

    override suspend fun create(
        gymId: String,
        form: MemberForm,
        idempotencyKey: String,
        confirmDuplicate: Boolean,
    ): Result<MemberDto> = write(gymId) { api.create(idempotencyKey, form.toCreateBody(confirmDuplicate)) }

    override suspend fun update(
        gymId: String,
        original: MemberDto,
        form: MemberForm,
        confirmDuplicate: Boolean,
    ): Result<MemberDto> = write(gymId) {
        val body = form.toUpdateBody(original, confirmDuplicate)
        if (body.isEmpty()) original else api.update(original.id, body)
    }

    override suspend fun deactivate(gymId: String, id: String, status: MemberStatus, reason: String?) =
        write(gymId) { api.deactivate(id, DeactivateRequest(status, reason?.trim()?.ifEmpty { null })) }

    override suspend fun reactivate(gymId: String, id: String, reason: String?) =
        write(gymId) { api.reactivate(id, ReactivateRequest(reason?.trim()?.ifEmpty { null })) }

    private suspend fun write(gymId: String, call: suspend () -> MemberDto): Result<MemberDto> =
        apiCall(json) { call() }.onSuccess {
            cache(gymId, listOf(it))
            _changes.update { v -> v + 1 }
        }

    private suspend fun cache(gymId: String, members: List<MemberDto>) {
        if (members.isEmpty()) return
        val now = clock()
        memberDao.upsert(
            members.map {
                MemberEntity(
                    gymId = gymId,
                    id = it.id,
                    memberCode = it.memberCode,
                    fullName = it.fullName,
                    phone = it.phone,
                    email = it.email,
                    status = it.status.name,
                    branchId = it.branch.id,
                    createdAt = it.createdAt,
                    payloadJson = json.encodeToString(it),
                    syncedAt = now,
                )
            },
        )
    }

    private fun decode(entity: MemberEntity): MemberDto? =
        runCatching { json.decodeFromString<MemberDto>(entity.payloadJson) }.getOrNull()

    private companion object {
        const val STATS_STREAM = "member_stats"
    }
}

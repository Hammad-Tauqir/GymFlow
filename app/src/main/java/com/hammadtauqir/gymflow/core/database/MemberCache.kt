package com.hammadtauqir.gymflow.core.database

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Read-only cache of members the server already returned to this user, for offline lookup.
 * It is never a source of truth: members cannot be created or edited offline, and the cache is
 * wiped on sign-out. [payloadJson] holds the full API object for the details screen.
 */
@Entity(
    tableName = "members",
    primaryKeys = ["gym_id", "id"],
    indices = [Index(value = ["gym_id", "status"]), Index(value = ["gym_id", "created_at"])],
)
data class MemberEntity(
    @ColumnInfo(name = "gym_id") val gymId: String,
    @ColumnInfo(name = "id") val id: String,
    @ColumnInfo(name = "member_code") val memberCode: String,
    @ColumnInfo(name = "full_name") val fullName: String,
    @ColumnInfo(name = "phone") val phone: String,
    @ColumnInfo(name = "email") val email: String?,
    @ColumnInfo(name = "status") val status: String,
    @ColumnInfo(name = "branch_id") val branchId: String,
    @ColumnInfo(name = "created_at") val createdAt: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "synced_at") val syncedAt: Long,
)

@Dao
interface MemberDao {
    @Upsert
    suspend fun upsert(members: List<MemberEntity>)

    /** Offline search over the cache. [query] is matched as a substring of name, code, phone and email. */
    @Query(
        "SELECT * FROM members WHERE gym_id = :gymId " +
            "AND (:status IS NULL OR status = :status) " +
            "AND (:query = '' OR full_name LIKE '%' || :query || '%' OR member_code LIKE '%' || :query || '%' " +
            "OR phone LIKE '%' || :query || '%' OR email LIKE '%' || :query || '%') " +
            "ORDER BY created_at DESC LIMIT :limit",
    )
    suspend fun search(gymId: String, query: String, status: String?, limit: Int): List<MemberEntity>

    @Query("SELECT * FROM members WHERE gym_id = :gymId AND id = :id")
    fun observe(gymId: String, id: String): Flow<MemberEntity?>

    @Query("SELECT * FROM members WHERE gym_id = :gymId AND id = :id")
    suspend fun get(gymId: String, id: String): MemberEntity?

    @Query("SELECT MAX(synced_at) FROM members WHERE gym_id = :gymId")
    suspend fun lastSyncedAt(gymId: String): Long?

    /** The server says the member is gone or no longer visible to this user. */
    @Query("DELETE FROM members WHERE gym_id = :gymId AND id = :id")
    suspend fun delete(gymId: String, id: String)

    @Query("DELETE FROM members")
    suspend fun clear()
}

/** Removes cached personal data when the user signs out or the session expires. Pending events stay. */
@Singleton
class LocalCacheCleaner @Inject constructor(private val db: GymFlowDatabase) {
    suspend fun clearUserCaches() {
        db.memberDao().clear()
        db.syncStateDao().clear()
    }
}

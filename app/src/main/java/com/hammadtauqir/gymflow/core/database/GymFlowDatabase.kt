package com.hammadtauqir.gymflow.core.database

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Room is a local cache + outbox only. PostgreSQL is the source of truth.
 * Stage 1 provides the sync plumbing; Stage 2 adds the read-only member cache (v2);
 * Stage 5 adds attendance events on top of it.
 */
@Database(
    entities = [PendingEventEntity::class, SyncStateEntity::class, MemberEntity::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
    exportSchema = true,
)
abstract class GymFlowDatabase : RoomDatabase() {
    abstract fun pendingEventDao(): PendingEventDao
    abstract fun syncStateDao(): SyncStateDao
    abstract fun memberDao(): MemberDao

    companion object {
        const val NAME = "gymflow.db"
    }
}

/**
 * An offline action waiting to be sent to the server. Provisional until the server accepts it.
 * [id] is a client UUID used as the idempotency key; [sequence] orders events per device.
 * [recordedAtDevice] is informational only — the server never trusts device time.
 */
@Entity(
    tableName = "pending_events",
    indices = [Index(value = ["gym_id", "status", "sequence"]), Index(value = ["sequence"], unique = true)],
)
data class PendingEventEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "gym_id") val gymId: String,
    @ColumnInfo(name = "type") val type: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String,
    @ColumnInfo(name = "device_id") val deviceId: String,
    @ColumnInfo(name = "sequence") val sequence: Long,
    @ColumnInfo(name = "recorded_at_device") val recordedAtDevice: Long,
    @ColumnInfo(name = "status") val status: String = STATUS_PENDING,
    @ColumnInfo(name = "attempts") val attempts: Int = 0,
    @ColumnInfo(name = "last_error") val lastError: String? = null,
) {
    companion object {
        const val STATUS_PENDING = "PENDING"
        const val STATUS_SENDING = "SENDING"
        const val STATUS_ACCEPTED = "ACCEPTED"
        const val STATUS_REJECTED = "REJECTED"
    }
}

/** Per-gym, per-stream sync cursor (e.g. "members" last server version). */
@Entity(tableName = "sync_state", primaryKeys = ["gym_id", "stream"])
data class SyncStateEntity(
    @ColumnInfo(name = "gym_id") val gymId: String,
    @ColumnInfo(name = "stream") val stream: String,
    @ColumnInfo(name = "cursor") val cursor: String?,
    @ColumnInfo(name = "last_synced_at") val lastSyncedAt: Long?,
)

@Dao
interface PendingEventDao {
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insert(event: PendingEventEntity)

    @Query("SELECT COALESCE(MAX(sequence), 0) FROM pending_events")
    suspend fun maxSequence(): Long

    @Query(
        "SELECT * FROM pending_events WHERE gym_id = :gymId AND status = 'PENDING' " +
            "ORDER BY sequence ASC LIMIT :limit",
    )
    suspend fun nextBatch(gymId: String, limit: Int): List<PendingEventEntity>

    @Query("SELECT COUNT(*) FROM pending_events WHERE status IN ('PENDING', 'SENDING')")
    fun observeUnsyncedCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM pending_events WHERE status IN ('PENDING', 'SENDING')")
    suspend fun unsyncedCount(): Int

    @Query("UPDATE pending_events SET status = :status, attempts = attempts + 1, last_error = :error WHERE id IN (:ids)")
    suspend fun markAttempt(ids: List<String>, status: String, error: String?)

    /** Accepted events are server-owned now; the local copy can go. */
    @Query("DELETE FROM pending_events WHERE status = 'ACCEPTED'")
    suspend fun deleteAccepted(): Int
}

@Dao
interface SyncStateDao {
    @Upsert
    suspend fun upsert(state: SyncStateEntity)

    @Query("SELECT * FROM sync_state WHERE gym_id = :gymId AND stream = :stream")
    suspend fun get(gymId: String, stream: String): SyncStateEntity?

    @Query("DELETE FROM sync_state")
    suspend fun clear()
}

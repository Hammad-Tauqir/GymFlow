package com.hammadtauqir.gymflow.core.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.hammadtauqir.gymflow.core.database.PendingEventDao
import com.hammadtauqir.gymflow.core.security.TokenStore
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Stage 1 skeleton of the background sync loop.
 *
 * Contract (kept stable for Stage 5):
 *  - No session -> nothing to do (SUCCESS, reason=no_session).
 *  - No unsynced events -> SUCCESS (reason=idle).
 *  - Unsynced events exist -> hand them to an [EventUploader]. Stage 1 ships a no-op uploader,
 *    so events stay PENDING and the worker reports reason=uploader_not_implemented.
 *  - Transient failures -> RETRY with exponential backoff (WorkManager-managed).
 */
@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val tokenStore: TokenStore,
    private val pendingEvents: PendingEventDao,
    private val uploader: EventUploader,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (tokenStore.read() == null) return Result.success(workDataOf(KEY_REASON to "no_session"))

        val unsynced = pendingEvents.unsyncedCount()
        if (unsynced == 0) return Result.success(workDataOf(KEY_REASON to "idle"))

        return when (val outcome = uploader.upload()) {
            is UploadOutcome.Done -> Result.success(
                workDataOf(KEY_REASON to "uploaded", KEY_UPLOADED to outcome.accepted),
            )
            UploadOutcome.NotImplemented -> Result.success(
                workDataOf(KEY_REASON to "uploader_not_implemented", KEY_PENDING to unsynced),
            )
            UploadOutcome.TransientFailure ->
                if (runAttemptCount < MAX_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_REASON = "reason"
        const val KEY_PENDING = "pending"
        const val KEY_UPLOADED = "uploaded"
        const val MAX_ATTEMPTS = 8
    }
}

sealed interface UploadOutcome {
    data class Done(val accepted: Int) : UploadOutcome
    data object NotImplemented : UploadOutcome
    data object TransientFailure : UploadOutcome
}

/** Sends pending events to the server. Real implementation arrives with attendance (Stage 5). */
fun interface EventUploader {
    suspend fun upload(): UploadOutcome
}

class NoOpEventUploader @Inject constructor() : EventUploader {
    override suspend fun upload(): UploadOutcome = UploadOutcome.NotImplemented
}

@Singleton
class SyncScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    /** Safety-net periodic sync; KEEP so app restarts do not reset the schedule. */
    fun schedulePeriodicSync() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIODIC_MINUTES, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** Immediate sync once connectivity is available (e.g. after recording an offline event). */
    fun requestSyncNow() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context)
            .enqueueUniqueWork(ONE_TIME_WORK, ExistingWorkPolicy.KEEP, request)
    }

    fun cancelAll() {
        WorkManager.getInstance(context).apply {
            cancelUniqueWork(PERIODIC_WORK)
            cancelUniqueWork(ONE_TIME_WORK)
        }
    }

    companion object {
        const val PERIODIC_WORK = "gymflow-sync-periodic"
        const val ONE_TIME_WORK = "gymflow-sync-now"
        const val PERIODIC_MINUTES = 15L
    }
}

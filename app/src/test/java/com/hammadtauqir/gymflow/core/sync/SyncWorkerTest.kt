package com.hammadtauqir.gymflow.core.sync

import android.content.Context
import android.util.Log
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.hammadtauqir.gymflow.core.database.GymFlowDatabase
import com.hammadtauqir.gymflow.core.database.PendingEventEntity
import com.hammadtauqir.gymflow.testutil.InMemoryTokenStore
import com.hammadtauqir.gymflow.testutil.sampleTokens
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SyncWorkerTest {

    private lateinit var context: Context
    private lateinit var db: GymFlowDatabase
    private val tokens = InMemoryTokenStore()
    private var uploader = EventUploader { UploadOutcome.NotImplemented }

    private val factory = object : WorkerFactory() {
        override fun createWorker(
            appContext: Context,
            workerClassName: String,
            workerParameters: WorkerParameters,
        ): ListenableWorker = SyncWorker(appContext, workerParameters, tokens, db.pendingEventDao(), uploader)
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, GymFlowDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() = db.close()

    private suspend fun run(): ListenableWorker.Result =
        TestListenableWorkerBuilder<SyncWorker>(context).setWorkerFactory(factory).build().doWork()

    private suspend fun addEvent() = db.pendingEventDao().insert(
        PendingEventEntity("e-${System.nanoTime()}", "g1", "test", "{}", "d1", System.nanoTime(), 0),
    )

    @Test
    fun `does nothing without a session`() = runTest {
        val result = run() as ListenableWorker.Result.Success
        assertEquals("no_session", result.outputData.getString(SyncWorker.KEY_REASON))
    }

    @Test
    fun `is idle when there are no pending events`() = runTest {
        tokens.tokens = sampleTokens()
        val result = run() as ListenableWorker.Result.Success
        assertEquals("idle", result.outputData.getString(SyncWorker.KEY_REASON))
    }

    @Test
    fun `stage 1 keeps pending events because the uploader is not implemented`() = runTest {
        tokens.tokens = sampleTokens()
        addEvent()
        val result = run() as ListenableWorker.Result.Success
        assertEquals("uploader_not_implemented", result.outputData.getString(SyncWorker.KEY_REASON))
        assertEquals(1, result.outputData.getInt(SyncWorker.KEY_PENDING, -1))
        assertEquals(1, db.pendingEventDao().unsyncedCount())
    }

    @Test
    fun `transient upload failures ask WorkManager to retry`() = runTest {
        tokens.tokens = sampleTokens()
        addEvent()
        uploader = EventUploader { UploadOutcome.TransientFailure }
        assertTrue(run() is ListenableWorker.Result.Retry)
    }

    @Test
    fun `scheduler enqueues unique periodic work that requires network`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setMinimumLoggingLevel(Log.DEBUG).setExecutor(SynchronousExecutor()).build(),
        )
        val scheduler = SyncScheduler(context)
        scheduler.schedulePeriodicSync()
        scheduler.schedulePeriodicSync() // KEEP: must not create a second chain

        val infos = WorkManager.getInstance(context).getWorkInfosForUniqueWork(SyncScheduler.PERIODIC_WORK).get()
        assertEquals(1, infos.size)
        assertEquals(WorkInfo.State.ENQUEUED, infos.single().state)
        assertEquals(androidx.work.NetworkType.CONNECTED, infos.single().constraints.requiredNetworkType)
    }
}

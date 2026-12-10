package com.hammadtauqir.gymflow.core

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hammadtauqir.gymflow.core.database.GymFlowDatabase
import com.hammadtauqir.gymflow.core.database.PendingEventEntity
import com.hammadtauqir.gymflow.core.security.EncryptedTokenStore
import com.hammadtauqir.gymflow.testutil.FakeTokenCipher
import com.hammadtauqir.gymflow.testutil.sampleTokens
import com.hammadtauqir.gymflow.testutil.testJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalStorageTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: GymFlowDatabase
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, GymFlowDatabase::class.java).allowMainThreadQueries().build()
    }

    @After
    fun tearDown() {
        db.close()
        scope.cancel()
    }

    // ---- Room ----

    private fun event(seq: Long, gym: String = "g1") = PendingEventEntity(
        id = UUID.randomUUID().toString(),
        gymId = gym,
        type = "test.event",
        payloadJson = "{}",
        deviceId = "device-1",
        sequence = seq,
        recordedAtDevice = 0,
    )

    @Test
    fun `room initialises and returns pending events in sequence order per gym`() = runTest {
        val dao = db.pendingEventDao()
        dao.insert(event(3))
        dao.insert(event(1))
        dao.insert(event(2, gym = "other"))
        assertEquals(listOf(1L, 3L), dao.nextBatch("g1", 10).map { it.sequence })
        assertEquals(3, dao.unsyncedCount())
        assertEquals(3L, dao.maxSequence())
    }

    @Test
    fun `duplicate event ids are rejected (idempotency key)`() = runTest {
        val dao = db.pendingEventDao()
        val e = event(1)
        dao.insert(e)
        val dup = runCatching { dao.insert(e.copy(sequence = 2)) }
        assertTrue(dup.isFailure)
    }

    @Test
    fun `accepted events are pruned and leave the unsynced count`() = runTest {
        val dao = db.pendingEventDao()
        val e = event(1)
        dao.insert(e)
        dao.markAttempt(listOf(e.id), PendingEventEntity.STATUS_ACCEPTED, null)
        assertEquals(0, dao.observeUnsyncedCount().first())
        assertEquals(1, dao.deleteAccepted())
    }

    // ---- Encrypted token store ----

    // DataStore allows only one active instance per file, so tests share one and create
    // fresh EncryptedTokenStore instances on top of it (a fresh instance has no memory cache).
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { tmp.root.resolve("secure.preferences_pb") }
    }

    private fun tokenStore(cipher: FakeTokenCipher = FakeTokenCipher()) =
        EncryptedTokenStore(dataStore, cipher, testJson)

    @Test
    fun `tokens round-trip and are never stored in plaintext`() = runTest {
        tokenStore().save(sampleTokens("abc"))

        val raw = dataStore.data.first()[stringPreferencesKey("session_tokens_v1")]!!
        assertFalse(raw.contains("refresh-abc"))
        assertFalse(raw.contains("access-abc"))

        val fresh = tokenStore() // new instance -> reads from disk
        assertEquals(sampleTokens("abc"), fresh.read())
    }

    @Test
    fun `undecryptable tokens are discarded instead of crashing`() = runTest {
        tokenStore().save(sampleTokens())
        val reader = tokenStore(FakeTokenCipher().apply { failDecrypt = true })
        assertNull(reader.read())
        assertNull(dataStore.data.first()[stringPreferencesKey("session_tokens_v1")])
    }

    @Test
    fun `clear removes tokens`() = runTest {
        val tokenStore = tokenStore()
        tokenStore.save(sampleTokens())
        tokenStore.clear()
        assertNull(tokenStore.read())
    }
}

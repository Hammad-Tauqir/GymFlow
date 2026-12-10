package com.hammadtauqir.gymflow.data.members

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.hammadtauqir.gymflow.core.database.GymFlowDatabase
import com.hammadtauqir.gymflow.core.database.LocalCacheCleaner
import com.hammadtauqir.gymflow.core.database.PendingEventEntity
import com.hammadtauqir.gymflow.feature.members.sampleMember
import com.hammadtauqir.gymflow.testutil.testJson
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import retrofit2.HttpException
import retrofit2.Response
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MemberCacheTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: GymFlowDatabase
    private lateinit var repo: DefaultMemberRepository
    private val api = FakeMembersApi()

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, GymFlowDatabase::class.java).allowMainThreadQueries().build()
        repo = DefaultMemberRepository(api, db.memberDao(), db.syncStateDao(), testJson).apply { clock = { 5_000L } }
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `members returned by the server are cached and searchable offline`() = runTest {
        api.members = listOf(
            sampleMember(id = "m1", firstName = "Ali"),
            sampleMember(id = "m2", firstName = "Sara", status = MemberStatus.SUSPENDED),
        )
        repo.page("g1", MemberQuery(), 1).getOrThrow()

        val byName = repo.cached("g1", MemberQuery("sara"))
        assertEquals(listOf("m2"), byName.items.map { it.id })
        assertEquals(5_000L, byName.lastSyncedAt)
        // Typed in local format, stored as +923001234567.
        assertEquals(2, repo.cached("g1", MemberQuery("0300-1234")).items.size)
        assertEquals(listOf("m1"), repo.cached("g1", MemberQuery(status = MemberStatus.ACTIVE)).items.map { it.id })
        // Another gym's cache is never mixed in.
        assertTrue(repo.cached("other-gym", MemberQuery()).items.isEmpty())
    }

    @Test
    fun `offline page failure is reported as a network error and leaves the cache intact`() = runTest {
        api.members = listOf(sampleMember(id = "m1"))
        repo.page("g1", MemberQuery(), 1).getOrThrow()
        api.fail = IOException("offline")
        assertTrue(repo.page("g1", MemberQuery(), 1).isFailure)
        assertEquals(1, repo.cached("g1", MemberQuery()).items.size)
    }

    @Test
    fun `stats are cached for offline display`() = runTest {
        repo.stats("g1").getOrThrow()
        assertEquals(MemberStatsDto(3, 2, 1, 0, 1), repo.cachedStats("g1"))
        assertNull(repo.cachedStats("g2"))
    }

    @Test
    fun `writes update the cache and signal open lists`() = runTest {
        api.members = listOf(sampleMember(id = "m1"))
        val before = repo.changes.value
        repo.deactivate("g1", "m1", MemberStatus.INACTIVE, "  moved  ").getOrThrow()
        assertEquals(before + 1, repo.changes.value)
        assertEquals(DeactivateRequest(MemberStatus.INACTIVE, "moved"), api.lastDeactivate)
        assertEquals(MemberStatus.INACTIVE, repo.observe("g1", "m1").first()?.member?.status)
    }

    @Test
    fun `registration sends the idempotency key`() = runTest {
        repo.create("g1", MemberForm(firstName = "A", lastName = "B", phone = "03001234567"), "key-abc-123", false).getOrThrow()
        assertEquals("key-abc-123", api.lastIdempotencyKey)
        assertEquals("A", api.lastCreateBody?.get("firstName")?.jsonPrimitive?.content)
    }

    @Test
    fun `a member the server no longer shows is removed from the cache`() = runTest {
        api.members = listOf(sampleMember(id = "m1"))
        repo.refresh("g1", "m1").getOrThrow()
        assertNotNull(repo.observe("g1", "m1").first())
        api.fail = HttpException(Response.error<Any>(404, """{"statusCode":404,"code":"MEMBER_NOT_FOUND","message":"x"}""".toResponseBody()))
        assertTrue(repo.refresh("g1", "m1").isFailure)
        assertNull(repo.observe("g1", "m1").first())
    }

    @Test
    fun `signing out wipes cached member data but keeps pending events`() = runTest {
        api.members = listOf(sampleMember(id = "m1"))
        repo.page("g1", MemberQuery(), 1).getOrThrow()
        repo.stats("g1").getOrThrow()
        db.pendingEventDao().insert(
            PendingEventEntity("e1", "g1", "t", "{}", "d1", 1, 0),
        )
        LocalCacheCleaner(db).clearUserCaches()
        assertTrue(repo.cached("g1", MemberQuery()).items.isEmpty())
        assertNull(repo.cachedStats("g1"))
        assertEquals(1, db.pendingEventDao().unsyncedCount())
    }

    @Test
    fun `version 1 database migrates to version 2 without losing pending events`() = runTest {
        val name = "migration-test.db"
        val file = context.getDatabasePath(name).apply { parentFile?.mkdirs(); delete() }
        createVersion1Database(file)

        val migrated = Room.databaseBuilder(context, GymFlowDatabase::class.java, name).allowMainThreadQueries().build()
        try {
            assertEquals(1, migrated.pendingEventDao().unsyncedCount())
            // The new table exists and works.
            val repo2 = DefaultMemberRepository(api, migrated.memberDao(), migrated.syncStateDao(), testJson)
            api.members = listOf(sampleMember(id = "m1"))
            repo2.page("g1", MemberQuery(), 1).getOrThrow()
            assertEquals(1, repo2.cached("g1", MemberQuery()).items.size)
        } finally {
            migrated.close()
            file.delete()
        }
    }

    /** Builds the exact v1 schema from the exported Room schema file, plus one pending event. */
    private fun createVersion1Database(file: File) {
        val schemaFile = listOf(
            File("schemas/com.hammadtauqir.gymflow.core.database.GymFlowDatabase/1.json"),
            File("app/schemas/com.hammadtauqir.gymflow.core.database.GymFlowDatabase/1.json"),
        ).first { it.exists() }
        val database = testJson.parseToJsonElement(schemaFile.readText()).jsonObject["database"]!!.jsonObject
        val sqlite = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            database["entities"]!!.jsonArray.forEach { entity ->
                val table = entity.jsonObject["tableName"]!!.jsonPrimitive.content
                sqlite.execSQL(entity.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                    sqlite.execSQL(index.jsonObject["createSql"]!!.jsonPrimitive.content.replace("\${TABLE_NAME}", table))
                }
            }
            database["setupQueries"]!!.jsonArray.forEach { sqlite.execSQL(it.jsonPrimitive.content) }
            sqlite.execSQL(
                "INSERT INTO pending_events (id, gym_id, type, payload_json, device_id, sequence, recorded_at_device, status, attempts) " +
                    "VALUES ('e1', 'g1', 't', '{}', 'd1', 1, 0, 'PENDING', 0)",
            )
            sqlite.version = 1
        } finally {
            sqlite.close()
        }
    }
}

private class FakeMembersApi : MembersApi {
    var members: List<MemberDto> = emptyList()
    var fail: Exception? = null
    var lastIdempotencyKey: String? = null
    var lastCreateBody: JsonObject? = null
    var lastDeactivate: DeactivateRequest? = null

    private fun check() { fail?.let { throw it } }

    override suspend fun list(query: String?, status: MemberStatus?, page: Int, pageSize: Int): MemberPageDto {
        check()
        return MemberPageDto(members, page, pageSize, members.size, 1)
    }

    override suspend fun stats(): MemberStatsDto {
        check()
        return MemberStatsDto(3, 2, 1, 0, 1)
    }

    override suspend fun get(id: String): MemberDto {
        check()
        return members.first { it.id == id }
    }

    override suspend fun create(idempotencyKey: String, body: JsonObject): MemberDto {
        check()
        lastIdempotencyKey = idempotencyKey
        lastCreateBody = body
        return sampleMember(id = "new1")
    }

    override suspend fun update(id: String, body: JsonObject): MemberDto {
        check()
        return members.first { it.id == id }
    }

    override suspend fun deactivate(id: String, body: DeactivateRequest): MemberDto {
        check()
        lastDeactivate = body
        return members.first { it.id == id }.copy(status = body.status)
    }

    override suspend fun reactivate(id: String, body: ReactivateRequest): MemberDto {
        check()
        return members.first { it.id == id }.copy(status = MemberStatus.ACTIVE)
    }
}

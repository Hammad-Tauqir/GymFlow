package com.hammadtauqir.gymflow.feature.members

import androidx.lifecycle.SavedStateHandle
import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.core.network.BranchDto
import com.hammadtauqir.gymflow.data.members.MemberStatus
import com.hammadtauqir.gymflow.testutil.MainDispatcherRule
import com.hammadtauqir.gymflow.testutil.testJson
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.addJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MemberViewModelsTest {

    @get:Rule val mainDispatcher = MainDispatcherRule()

    private val repo = FakeMemberRepository()
    private fun auth(vararg permissions: String = ALL_MEMBER_PERMISSIONS, branches: List<BranchDto>? = null) =
        SignedInAuthRepository(
            if (branches == null) memberProfile(*permissions) else memberProfile(*permissions, branches = branches),
        )

    // ------------------------------------------------------------ list

    @Test
    fun `list loads the first page and stats, then pages on demand`() = runTest {
        repo.server += (1..25).map { sampleMember(id = "m$it", firstName = "Name$it") }
        val vm = MemberListViewModel(repo, auth())

        var s = vm.state.value
        assertEquals(20, s.items.size)
        assertTrue(s.hasMore)
        assertEquals(25, s.stats?.total)
        assertFalse(s.offline)
        assertTrue(s.canCreate)

        vm.loadMore()
        s = vm.state.value
        assertEquals(25, s.items.size)
        assertFalse(s.hasMore)
        assertEquals(2, s.page)
    }

    @Test
    fun `search is debounced and resets to page one`() = runTest {
        repo.server += listOf(sampleMember(id = "m1", firstName = "Ali"), sampleMember(id = "m2", firstName = "Sara"))
        val vm = MemberListViewModel(repo, auth())
        repo.pageCalls.clear()

        vm.onQueryChange("s")
        vm.onQueryChange("sa")
        vm.onQueryChange("sar")
        assertTrue(repo.pageCalls.isEmpty())
        advanceTimeBy(MemberListViewModel.SEARCH_DEBOUNCE_MS + 1)

        assertEquals(1, repo.pageCalls.size)
        assertEquals("sar" to 1, repo.pageCalls.single().let { it.first.text to it.second })
        assertEquals(listOf("Sara"), vm.state.value.items.map { it.firstName })
    }

    @Test
    fun `status filter is sent to the server`() = runTest {
        repo.server += listOf(sampleMember(id = "m1"), sampleMember(id = "m2", status = MemberStatus.SUSPENDED))
        val vm = MemberListViewModel(repo, auth())
        vm.onStatusChange(MemberStatus.SUSPENDED)
        assertEquals(MemberStatus.SUSPENDED, repo.pageCalls.last().first.status)
        assertEquals(listOf("m2"), vm.state.value.items.map { it.id })
    }

    @Test
    fun `offline falls back to cached members and hides registration`() = runTest {
        repo.server += listOf(sampleMember(id = "m1", firstName = "Ali"))
        val vm = MemberListViewModel(repo, auth())
        repo.offline = true
        vm.refresh()

        val s = vm.state.value
        assertTrue(s.offline)
        assertEquals(listOf("m1"), s.items.map { it.id })
        assertEquals(1_000L, s.lastSyncedAt)
        assertFalse(s.hasMore)
        assertFalse(s.refreshing)
    }

    @Test
    fun `server errors are shown, not swallowed`() = runTest {
        val vm = MemberListViewModel(object : com.hammadtauqir.gymflow.data.members.MemberRepository by repo {
            override suspend fun page(gymId: String, query: com.hammadtauqir.gymflow.data.members.MemberQuery, page: Int, pageSize: Int) =
                apiFailure<com.hammadtauqir.gymflow.data.members.MemberPageDto>(403, "FORBIDDEN")
        }, auth())
        assertEquals(R.string.member_error_forbidden, vm.state.value.error)
        assertFalse(vm.state.value.loading)
    }

    @Test
    fun `a write elsewhere reloads the list`() = runTest {
        val vm = MemberListViewModel(repo, auth())
        assertTrue(vm.state.value.items.isEmpty())
        repo.server += sampleMember(id = "m9")
        repo.create("g1", com.hammadtauqir.gymflow.data.members.MemberForm(), "key-123456", false)
        assertEquals(listOf("m9"), vm.state.value.items.map { it.id })
    }

    @Test
    fun `users without members create permission cannot register`() = runTest {
        val vm = MemberListViewModel(repo, auth(MemberPermissions.VIEW))
        assertFalse(vm.state.value.canCreate)
    }

    // ------------------------------------------------------------ details

    private fun detailVm(vararg permissions: String = ALL_MEMBER_PERMISSIONS) =
        MemberDetailViewModel(SavedStateHandle(mapOf("id" to "m1")), repo, auth(*permissions))

    @Test
    fun `details load from the server and expose actions for the current status`() = runTest {
        repo.server += sampleMember(id = "m1")
        val vm = detailVm()
        val s = vm.state.value
        assertEquals("m1", s.member?.id)
        assertFalse(s.loading)
        assertEquals(listOf(StatusAction.SUSPEND, StatusAction.DEACTIVATE), s.availableActions)
    }

    @Test
    fun `actions follow permissions`() = runTest {
        repo.server += sampleMember(id = "m1", status = MemberStatus.INACTIVE)
        assertEquals(listOf(StatusAction.REACTIVATE), detailVm().state.value.availableActions)
        assertTrue(detailVm(MemberPermissions.VIEW, MemberPermissions.UPDATE).state.value.availableActions.isEmpty())
    }

    @Test
    fun `offline details show the cached copy and block status changes`() = runTest {
        repo.cache.value = mapOf("m1" to sampleMember(id = "m1"))
        repo.offline = true
        val vm = detailVm()
        assertTrue(vm.state.value.offline)
        assertEquals("m1", vm.state.value.member?.id)
        assertEquals(1_000L, vm.state.value.syncedAt)

        vm.changeStatus(StatusAction.DEACTIVATE, "")
        assertTrue(repo.statusCalls.isEmpty())
        assertEquals(R.string.members_offline_writes, vm.state.value.error)
    }

    @Test
    fun `a member that disappeared on the server shows not found`() = runTest {
        val vm = detailVm()
        assertTrue(vm.state.value.notFound)
    }

    @Test
    fun `status change updates the member and reports success`() = runTest {
        repo.server += sampleMember(id = "m1")
        val vm = detailVm()
        repo.nextWrite = { Result.success(sampleMember(id = "m1", status = MemberStatus.SUSPENDED)) }
        vm.changeStatus(StatusAction.SUSPEND, " unpaid ")

        assertEquals(MemberStatus.SUSPENDED to " unpaid ", repo.statusCalls.single())
        assertEquals(MemberStatus.SUSPENDED, vm.state.value.member?.status)
        assertEquals(R.string.member_status_updated, vm.state.value.message)
        assertEquals(listOf(StatusAction.REACTIVATE, StatusAction.DEACTIVATE), vm.state.value.availableActions)
    }

    @Test
    fun `a rejected transition shows the server reason`() = runTest {
        repo.server += sampleMember(id = "m1")
        val vm = detailVm()
        repo.nextWrite = { apiFailure(409, "INVALID_STATUS_TRANSITION") }
        vm.changeStatus(StatusAction.DEACTIVATE, "")
        assertEquals(R.string.member_error_transition, vm.state.value.error)
        assertFalse(vm.state.value.actionInProgress)
    }

    // ------------------------------------------------------------ form

    private fun formVm(memberId: String? = null, branches: List<BranchDto>? = null) = MemberFormViewModel(
        SavedStateHandle(if (memberId != null) mapOf("memberId" to memberId) else emptyMap()),
        repo,
        testJson,
        auth(branches = branches),
    ).apply { today = { "2026-12-10" } }

    private fun MemberFormViewModel.fillValid() {
        onFieldChange(MemberField.FIRST_NAME, "Ali")
        onFieldChange(MemberField.LAST_NAME, "Khan")
        onFieldChange(MemberField.PHONE, "0300 1234567")
    }

    @Test
    fun `invalid form never reaches the server`() = runTest {
        val vm = formVm()
        vm.submit()
        assertTrue(repo.createCalls.isEmpty())
        assertEquals(R.string.member_error_fix_fields, vm.state.value.formError)
        assertEquals(R.string.member_error_required, vm.state.value.fieldErrors[MemberField.FIRST_NAME]?.message)
    }

    @Test
    fun `single-branch users get their branch preselected and multi-branch users must choose`() = runTest {
        assertEquals("b1", formVm().state.value.form.branchId)
        val multi = formVm(branches = listOf(BranchDto("b1", "One", "A1"), BranchDto("b2", "Two", "A2")))
        assertTrue(multi.state.value.showBranchPicker)
        multi.fillValid()
        multi.submit()
        assertEquals(R.string.member_error_branch, multi.state.value.fieldErrors[null]?.message)
        multi.onBranchChange("b2")
        multi.submit()
        assertEquals("b2", repo.createCalls.single().first.branchId)
    }

    @Test
    fun `registration succeeds and reports the new member id`() = runTest {
        val vm = formVm()
        vm.fillValid()
        repo.nextWrite = { Result.success(sampleMember(id = "m7")) }
        vm.submit()
        assertEquals("m7", vm.state.value.savedMemberId)
        assertFalse(vm.state.value.submitting)
    }

    @Test
    fun `a retry reuses the idempotency key but edited content gets a new one`() = runTest {
        val vm = formVm()
        vm.fillValid()
        repo.nextWrite = { networkFailure() }
        vm.submit()
        vm.submit()
        val (first, second) = repo.createCalls.map { it.second }
        assertEquals(first, second)
        assertEquals(R.string.member_error_network, vm.state.value.formError)

        vm.onFieldChange(MemberField.CITY, "Lahore")
        vm.submit()
        assertNotEquals(first, repo.createCalls.last().second)
    }

    @Test
    fun `possible duplicate asks for confirmation and resubmits with the flag`() = runTest {
        val vm = formVm()
        vm.fillValid()
        val details = buildJsonObject {
            putJsonArray("matches") {
                addJsonObject { put("id", "m1"); put("memberCode", "M00001"); put("name", "Ali Khan") }
                addJsonObject { put("id", "m2"); put("memberCode", "M00002"); put("name", null as String?) }
            }
        }
        repo.nextWrite = { apiFailure(409, "POSSIBLE_DUPLICATE", details) }
        vm.submit()
        assertEquals(listOf("M00001", "M00002"), vm.state.value.duplicates?.map { it.memberCode })
        assertNull(vm.state.value.duplicates?.get(1)?.name)

        repo.nextWrite = { Result.success(sampleMember(id = "m3")) }
        vm.confirmDuplicate()
        assertTrue(repo.createCalls.last().third)
        assertEquals("m3", vm.state.value.savedMemberId)
        assertNull(vm.state.value.duplicates)
    }

    @Test
    fun `server phone rejection is shown on the right field`() = runTest {
        val vm = formVm()
        vm.fillValid()
        vm.onFieldChange(MemberField.EMERGENCY_PHONE, "0321 1234567")
        repo.nextWrite = { apiFailure(400, "INVALID_PHONE", buildJsonObject { put("field", "emergencyContactPhone") }) }
        vm.submit()
        assertEquals(R.string.member_error_server_phone, vm.state.value.fieldErrors[MemberField.EMERGENCY_PHONE]?.message)
        assertNull(vm.state.value.fieldErrors[MemberField.PHONE])
    }

    @Test
    fun `edit prefills from the member and sends an update`() = runTest {
        repo.server += sampleMember(id = "m1", firstName = "Ali", notes = "Knee")
        val vm = formVm(memberId = "m1")
        assertTrue(vm.state.value.isEdit)
        assertEquals("Ali", vm.state.value.form.firstName)
        assertEquals("Knee", vm.state.value.form.notes)
        assertFalse(vm.state.value.loading)

        vm.onFieldChange(MemberField.NOTES, "")
        vm.submit()
        assertEquals("", repo.updateCalls.single().first.notes)
        assertTrue(repo.createCalls.isEmpty())
        assertEquals("m1", vm.state.value.savedMemberId)
    }
}

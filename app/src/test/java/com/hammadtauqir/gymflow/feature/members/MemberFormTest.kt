package com.hammadtauqir.gymflow.feature.members

import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.data.members.Gender
import com.hammadtauqir.gymflow.data.members.MemberForm
import com.hammadtauqir.gymflow.data.members.offlineSearchTerm
import com.hammadtauqir.gymflow.data.members.toCreateBody
import com.hammadtauqir.gymflow.data.members.toUpdateBody
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemberFormTest {

    private val today = "2026-12-10"
    private val valid = MemberForm(firstName = "Ali", lastName = "Khan", phone = "0300 1234567", branchId = "b1")

    @Test
    fun `a complete minimal form is valid`() {
        assertTrue(validateMemberForm(valid, requireBranch = true, today = today).isEmpty())
    }

    @Test
    fun `required fields are reported`() {
        val errors = validateMemberForm(MemberForm(firstName = "  "), requireBranch = true, today = today)
        assertEquals(R.string.member_error_required, errors[MemberField.FIRST_NAME]?.message)
        assertEquals(R.string.member_error_required, errors[MemberField.LAST_NAME]?.message)
        assertEquals(R.string.member_error_required, errors[MemberField.PHONE]?.message)
        assertEquals(R.string.member_error_branch, errors[null]?.message)
    }

    @Test
    fun `phone, email and emergency phone formats are checked`() {
        val errors = validateMemberForm(
            valid.copy(phone = "12ab", email = "not-an-email", emergencyContactPhone = "123"),
            requireBranch = false,
            today = today,
        )
        assertEquals(R.string.member_error_phone, errors[MemberField.PHONE]?.message)
        assertEquals(R.string.member_error_email, errors[MemberField.EMAIL]?.message)
        assertEquals(R.string.member_error_phone, errors[MemberField.EMERGENCY_PHONE]?.message)
        assertTrue(isPlausiblePhone("+92 (300) 123-4567"))
    }

    @Test
    fun `date of birth must be a real past date within 120 years`() {
        assertTrue(isValidPastDate("1995-04-21", today))
        assertTrue(isValidPastDate("2024-02-29", today))
        assertFalse(isValidPastDate("2023-02-29", today))
        assertFalse(isValidPastDate("2001-13-01", today))
        assertFalse(isValidPastDate("2027-01-01", today))
        assertFalse(isValidPastDate(today, today))
        assertFalse(isValidPastDate("1890-01-01", today))
        assertFalse(isValidPastDate("21-04-1995", today))
    }

    @Test
    fun `over-long values report the limit`() {
        val errors = validateMemberForm(valid.copy(notes = "x".repeat(2001)), requireBranch = false, today = today)
        assertEquals(FieldError(R.string.member_error_too_long, 2000), errors[MemberField.NOTES])
    }

    @Test
    fun `create body sends only filled fields, trimmed, plus the confirmation flag`() {
        val body = valid.copy(firstName = " Ali ", email = "", gender = Gender.MALE).toCreateBody(confirmDuplicate = true)
        assertEquals(JsonPrimitive("Ali"), body["firstName"])
        assertFalse("email" in body)
        assertEquals(JsonPrimitive("MALE"), body["gender"])
        assertEquals(JsonPrimitive("b1"), body["branchId"])
        assertEquals(JsonPrimitive(true), body["confirmDuplicate"])
        // Tenant and server-owned fields are never sent by the client.
        assertFalse("gymId" in body || "memberCode" in body || "status" in body)
    }

    @Test
    fun `update body contains only changes and explicit nulls for cleared fields`() {
        val original = sampleMember(notes = "Knee injury", email = "ali@example.com")
        val form = MemberForm.from(original).copy(city = "Lahore", notes = "", email = "ali@example.com")
        val body = form.toUpdateBody(original, confirmDuplicate = false)
        assertEquals(setOf("city", "notes"), body.keys)
        assertEquals(JsonPrimitive("Lahore"), body["city"])
        assertEquals(JsonNull, body["notes"])
        assertTrue(MemberForm.from(original).toUpdateBody(original, false).isEmpty())
    }

    @Test
    fun `offline search reduces local phone input to E164-compatible digits`() {
        assertEquals("3001234", offlineSearchTerm("0300-1234"))
        assertEquals("92300", offlineSearchTerm("+92 300"))
        assertEquals("ali", offlineSearchTerm(" ali "))
        assertEquals("M00012", offlineSearchTerm("M00012"))
    }
}

package com.hammadtauqir.gymflow.feature.members

import androidx.annotation.StringRes
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.hammadtauqir.gymflow.R
import com.hammadtauqir.gymflow.core.network.AppError
import com.hammadtauqir.gymflow.core.network.MeResponse
import com.hammadtauqir.gymflow.data.members.Gender
import com.hammadtauqir.gymflow.data.members.MemberForm
import com.hammadtauqir.gymflow.data.members.MemberStatus
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Permission keys from the backend catalogue. UI hiding is usability only; the server enforces. */
object MemberPermissions {
    const val VIEW = "members.view"
    const val CREATE = "members.create"
    const val UPDATE = "members.update"
    const val DEACTIVATE = "members.deactivate"
    const val REACTIVATE = "members.reactivate"
}

fun MeResponse.can(permission: String) = permission in permissions

@StringRes
fun MemberStatus.labelRes(): Int = when (this) {
    MemberStatus.ACTIVE -> R.string.member_status_active
    MemberStatus.INACTIVE -> R.string.member_status_inactive
    MemberStatus.SUSPENDED -> R.string.member_status_suspended
}

@StringRes
fun Gender?.labelRes(): Int = when (this) {
    Gender.MALE -> R.string.member_gender_male
    Gender.FEMALE -> R.string.member_gender_female
    Gender.OTHER -> R.string.member_gender_other
    Gender.UNDISCLOSED -> R.string.member_gender_undisclosed
    null -> R.string.member_gender_not_set
}

/** Maps a failed member call to a user-facing message. Codes come from the API error envelope. */
@StringRes
fun memberErrorMessage(error: AppError): Int = when (error) {
    AppError.Network -> R.string.member_error_network
    is AppError.Api -> when {
        error.status == 403 -> R.string.member_error_forbidden
        error.code == "MEMBER_NOT_FOUND" || error.code == "BRANCH_NOT_FOUND" || error.status == 404 ->
            R.string.member_error_not_found
        error.code == "INVALID_STATUS_TRANSITION" -> R.string.member_error_transition
        error.code == "MEMBER_CHANGED" -> R.string.member_error_changed
        error.code == "INVALID_PHONE" -> R.string.member_error_server_phone
        error.code == "INVALID_DATE_OF_BIRTH" -> R.string.member_error_server_dob
        error.code == "BRANCH_REQUIRED" -> R.string.member_error_branch_required
        error.code == "IDEMPOTENCY_KEY_REUSED" -> R.string.member_error_idempotency
        error.code == "VALIDATION_FAILED" -> R.string.member_error_validation
        else -> R.string.member_error_unknown
    }
    is AppError.Unexpected -> R.string.member_error_unknown
}

fun formatSyncTime(millis: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))

/** "2026-12-10T06:10:42.123Z" -> "2026-12-10" without java.time (minSdk 24, no desugaring). */
fun isoDay(timestamp: String): String = timestamp.take(10)

@Composable
fun MemberStatusChip(status: MemberStatus, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val container = when (status) {
        MemberStatus.ACTIVE -> colors.primaryContainer
        MemberStatus.INACTIVE -> colors.surfaceVariant
        MemberStatus.SUSPENDED -> colors.errorContainer
    }
    AssistChip(
        onClick = {},
        enabled = false,
        label = { Text(stringResource(status.labelRes())) },
        colors = AssistChipDefaults.assistChipColors(
            disabledContainerColor = container,
            disabledLabelColor = colors.onSurface,
        ),
        border = null,
        modifier = modifier,
    )
}

// ---------------------------------------------------------------- Form fields & validation

enum class MemberField(@StringRes val label: Int, val maxLength: Int) {
    FIRST_NAME(R.string.member_field_first_name, 80),
    LAST_NAME(R.string.member_field_last_name, 80),
    PHONE(R.string.member_field_phone, 32),
    EMAIL(R.string.member_field_email, 254),
    DATE_OF_BIRTH(R.string.member_field_dob, 10),
    ADDRESS(R.string.member_field_address, 300),
    CITY(R.string.member_field_city, 100),
    EMERGENCY_NAME(R.string.member_field_emergency_name, 120),
    EMERGENCY_PHONE(R.string.member_field_emergency_phone, 32),
    EMERGENCY_RELATION(R.string.member_field_emergency_relation, 60),
    NOTES(R.string.member_field_notes, 2000),
}

fun MemberForm.value(field: MemberField): String = when (field) {
    MemberField.FIRST_NAME -> firstName
    MemberField.LAST_NAME -> lastName
    MemberField.PHONE -> phone
    MemberField.EMAIL -> email
    MemberField.DATE_OF_BIRTH -> dateOfBirth
    MemberField.ADDRESS -> addressLine
    MemberField.CITY -> city
    MemberField.EMERGENCY_NAME -> emergencyContactName
    MemberField.EMERGENCY_PHONE -> emergencyContactPhone
    MemberField.EMERGENCY_RELATION -> emergencyContactRelation
    MemberField.NOTES -> notes
}

fun MemberForm.with(field: MemberField, value: String): MemberForm = when (field) {
    MemberField.FIRST_NAME -> copy(firstName = value)
    MemberField.LAST_NAME -> copy(lastName = value)
    MemberField.PHONE -> copy(phone = value)
    MemberField.EMAIL -> copy(email = value)
    MemberField.DATE_OF_BIRTH -> copy(dateOfBirth = value)
    MemberField.ADDRESS -> copy(addressLine = value)
    MemberField.CITY -> copy(city = value)
    MemberField.EMERGENCY_NAME -> copy(emergencyContactName = value)
    MemberField.EMERGENCY_PHONE -> copy(emergencyContactPhone = value)
    MemberField.EMERGENCY_RELATION -> copy(emergencyContactRelation = value)
    MemberField.NOTES -> copy(notes = value)
}

data class FieldError(@StringRes val message: Int, val arg: Int? = null)

private val EMAIL_REGEX = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
private val PHONE_CHARS = Regex("^[+\\d\\s().-]+$")
private val DATE_REGEX = Regex("^(\\d{4})-(\\d{2})-(\\d{2})$")

fun todayIso(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

/** Local checks only. The server re-validates everything and normalises the phone number. */
fun validateMemberForm(form: MemberForm, requireBranch: Boolean, today: String): Map<MemberField?, FieldError> {
    val errors = linkedMapOf<MemberField?, FieldError>()
    for (field in MemberField.entries) {
        val v = form.value(field).trim()
        if (v.length > field.maxLength) errors[field] = FieldError(R.string.member_error_too_long, field.maxLength)
    }
    fun check(field: MemberField, error: FieldError?) {
        if (error != null && field !in errors) errors[field] = error
    }
    val required = FieldError(R.string.member_error_required)
    check(MemberField.FIRST_NAME, required.takeIf { form.firstName.isBlank() })
    check(MemberField.LAST_NAME, required.takeIf { form.lastName.isBlank() })
    check(
        MemberField.PHONE,
        when {
            form.phone.isBlank() -> required
            !isPlausiblePhone(form.phone) -> FieldError(R.string.member_error_phone)
            else -> null
        },
    )
    check(
        MemberField.EMERGENCY_PHONE,
        FieldError(R.string.member_error_phone).takeIf {
            form.emergencyContactPhone.isNotBlank() && !isPlausiblePhone(form.emergencyContactPhone)
        },
    )
    check(
        MemberField.EMAIL,
        FieldError(R.string.member_error_email).takeIf {
            form.email.isNotBlank() && !EMAIL_REGEX.matches(form.email.trim())
        },
    )
    check(
        MemberField.DATE_OF_BIRTH,
        FieldError(R.string.member_error_date).takeIf {
            form.dateOfBirth.isNotBlank() && !isValidPastDate(form.dateOfBirth.trim(), today)
        },
    )
    if (requireBranch && form.branchId == null) errors[null] = FieldError(R.string.member_error_branch)
    return errors
}

fun isPlausiblePhone(raw: String): Boolean {
    val text = raw.trim()
    return PHONE_CHARS.matches(text) && text.count(Char::isDigit) in 7..15
}

/** Real calendar date, before [today] (both YYYY-MM-DD, which compare correctly as strings), within 120 years. */
fun isValidPastDate(value: String, today: String): Boolean {
    val match = DATE_REGEX.matchEntire(value) ?: return false
    val (y, m, d) = match.destructured.toList().map(String::toInt)
    if (m !in 1..12) return false
    val leap = (y % 4 == 0 && y % 100 != 0) || y % 400 == 0
    val days = intArrayOf(31, if (leap) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)[m - 1]
    if (d !in 1..days) return false
    val currentYear = today.take(4).toIntOrNull() ?: return false
    return value < today && y >= currentYear - 120
}

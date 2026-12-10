package com.hammadtauqir.gymflow.data.members

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.PATCH
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

@Serializable
enum class MemberStatus { ACTIVE, INACTIVE, SUSPENDED }

@Serializable
enum class Gender { MALE, FEMALE, OTHER, UNDISCLOSED }

@Serializable
data class MemberBranchDto(val id: String, val name: String, val code: String)

/** Shape of a member returned by the API. The server owns memberCode, status and timestamps. */
@Serializable
data class MemberDto(
    val id: String,
    val memberCode: String,
    val firstName: String,
    val lastName: String,
    val phone: String,
    val email: String? = null,
    val gender: Gender? = null,
    val dateOfBirth: String? = null,
    val profileImageUrl: String? = null,
    val addressLine: String? = null,
    val city: String? = null,
    val emergencyContactName: String? = null,
    val emergencyContactPhone: String? = null,
    val emergencyContactRelation: String? = null,
    val notes: String? = null,
    val status: MemberStatus,
    val statusReason: String? = null,
    val statusChangedAt: String? = null,
    val branch: MemberBranchDto,
    val createdAt: String,
    val updatedAt: String,
) {
    val fullName: String get() = "$firstName $lastName"
}

@Serializable
data class MemberPageDto(
    val items: List<MemberDto>,
    val page: Int,
    val pageSize: Int,
    val total: Int,
    val totalPages: Int,
)

@Serializable
data class MemberStatsDto(
    val total: Int,
    val active: Int,
    val inactive: Int,
    val suspended: Int,
    val newThisMonth: Int,
)

@Serializable
data class DuplicateMatch(val id: String, val memberCode: String, val name: String? = null)

@Serializable
data class DuplicateDetails(val matches: List<DuplicateMatch> = emptyList())

@Serializable
data class DeactivateRequest(val status: MemberStatus, val reason: String? = null)

@Serializable
data class ReactivateRequest(val reason: String? = null)

interface MembersApi {
    @GET("api/v1/members")
    suspend fun list(
        @Query("q") query: String?,
        @Query("status") status: MemberStatus?,
        @Query("page") page: Int,
        @Query("pageSize") pageSize: Int,
    ): MemberPageDto

    @GET("api/v1/members/stats")
    suspend fun stats(): MemberStatsDto

    @GET("api/v1/members/{id}")
    suspend fun get(@Path("id") id: String): MemberDto

    /** [idempotencyKey] makes a retried registration return the first result instead of a second member. */
    @POST("api/v1/members")
    suspend fun create(@Header("Idempotency-Key") idempotencyKey: String, @Body body: JsonObject): MemberDto

    @PATCH("api/v1/members/{id}")
    suspend fun update(@Path("id") id: String, @Body body: JsonObject): MemberDto

    @PATCH("api/v1/members/{id}/deactivate")
    suspend fun deactivate(@Path("id") id: String, @Body body: DeactivateRequest): MemberDto

    @PATCH("api/v1/members/{id}/reactivate")
    suspend fun reactivate(@Path("id") id: String, @Body body: ReactivateRequest): MemberDto
}

/**
 * Editable member fields as the user typed them. The server normalises phones (E.164) and email
 * case; the app only checks what it can check locally.
 */
data class MemberForm(
    val firstName: String = "",
    val lastName: String = "",
    val phone: String = "",
    val email: String = "",
    val gender: Gender? = null,
    val dateOfBirth: String = "",
    val addressLine: String = "",
    val city: String = "",
    val emergencyContactName: String = "",
    val emergencyContactPhone: String = "",
    val emergencyContactRelation: String = "",
    val notes: String = "",
    val branchId: String? = null,
) {
    /** Text fields keyed by their API name, trimmed; blank means "not set". */
    fun textFields(): Map<String, String> = linkedMapOf(
        "firstName" to firstName.trim(),
        "lastName" to lastName.trim(),
        "phone" to phone.trim(),
        "email" to email.trim(),
        "dateOfBirth" to dateOfBirth.trim(),
        "addressLine" to addressLine.trim(),
        "city" to city.trim(),
        "emergencyContactName" to emergencyContactName.trim(),
        "emergencyContactPhone" to emergencyContactPhone.trim(),
        "emergencyContactRelation" to emergencyContactRelation.trim(),
        "notes" to notes.trim(),
    )

    companion object {
        fun from(member: MemberDto) = MemberForm(
            firstName = member.firstName,
            lastName = member.lastName,
            phone = member.phone,
            email = member.email.orEmpty(),
            gender = member.gender,
            dateOfBirth = member.dateOfBirth.orEmpty(),
            addressLine = member.addressLine.orEmpty(),
            city = member.city.orEmpty(),
            emergencyContactName = member.emergencyContactName.orEmpty(),
            emergencyContactPhone = member.emergencyContactPhone.orEmpty(),
            emergencyContactRelation = member.emergencyContactRelation.orEmpty(),
            notes = member.notes.orEmpty(),
            branchId = member.branch.id,
        )
    }
}

/** POST body: only filled-in fields are sent. */
fun MemberForm.toCreateBody(confirmDuplicate: Boolean): JsonObject = buildJsonObject {
    textFields().forEach { (key, value) -> if (value.isNotEmpty()) put(key, value) }
    gender?.let { put("gender", it.name) }
    branchId?.let { put("branchId", it) }
    if (confirmDuplicate) put("confirmDuplicate", true)
}

/**
 * PATCH body: only fields that differ from [original]. A cleared optional field is sent as an
 * explicit JSON null so the server clears it (the app's Json config drops nulls otherwise).
 */
fun MemberForm.toUpdateBody(original: MemberDto, confirmDuplicate: Boolean): JsonObject {
    val before = MemberForm.from(original)
    val beforeFields = before.textFields()
    return buildJsonObject {
        textFields().forEach { (key, value) ->
            if (value != beforeFields[key]) put(key, if (value.isEmpty()) JsonNull else JsonPrimitive(value))
        }
        if (gender != before.gender) put("gender", gender?.let { JsonPrimitive(it.name) } ?: JsonNull)
        if (branchId != null && branchId != before.branchId) put("branchId", branchId)
        if (confirmDuplicate) put("confirmDuplicate", true)
    }
}

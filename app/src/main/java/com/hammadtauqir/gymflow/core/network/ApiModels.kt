package com.hammadtauqir.gymflow.core.network

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
data class LoginRequest(
    val email: String,
    val password: String,
    val gymSlug: String? = null,
    val deviceId: String? = null,
    val deviceName: String? = null,
)

@Serializable
data class RefreshRequest(val refreshToken: String)

@Serializable
data class UserDto(val id: String, val email: String, val fullName: String)

@Serializable
data class GymDto(
    val id: String,
    val name: String,
    val slug: String,
    val timezone: String,
    val defaultCurrency: String,
)

@Serializable
data class RoleDto(val key: String, val name: String)

@Serializable
data class BranchDto(val id: String, val name: String, val code: String)

/** Shape of GET /auth/me. */
@Serializable
data class MeResponse(
    val sessionId: String,
    val user: UserDto,
    val gym: GymDto,
    val role: RoleDto,
    val permissions: List<String>,
    val allBranches: Boolean,
    val branches: List<BranchDto>,
)

/** Shape of POST /auth/login and /auth/refresh. */
@Serializable
data class TokenResponse(
    val tokenType: String,
    val accessToken: String,
    val accessTokenExpiresAt: String,
    val refreshToken: String,
    val refreshTokenExpiresAt: String,
    val sessionId: String,
    val user: UserDto,
    val gym: GymDto,
    val role: RoleDto,
    val permissions: List<String>,
    val allBranches: Boolean,
    val branches: List<BranchDto>,
) {
    fun toMe() = MeResponse(sessionId, user, gym, role, permissions, allBranches, branches)
}

/** Backend error envelope (see AllExceptionsFilter). */
@Serializable
data class ErrorEnvelope(
    val statusCode: Int,
    val code: String,
    val message: String,
    val details: JsonElement? = null,
    val requestId: String? = null,
)

@Serializable
data class GymChoice(val slug: String, val name: String)

@Serializable
data class GymSelectionDetails(val gyms: List<GymChoice>)

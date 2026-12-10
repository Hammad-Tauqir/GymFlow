package com.hammadtauqir.gymflow.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import retrofit2.HttpException
import java.io.IOException

/** Domain-level failure the UI can render without knowing about HTTP. */
sealed interface AppError {
    /** No connectivity / timeout. */
    data object Network : AppError
    /** Backend replied with an error envelope. */
    data class Api(val status: Int, val code: String, val message: String, val envelope: ErrorEnvelope?) : AppError
    data class Unexpected(val cause: Throwable) : AppError
}

class AppException(val error: AppError) : Exception(error.toString())

/** Runs [block] and maps transport/HTTP failures to [AppError]. Never swallows cancellation. */
suspend fun <T> apiCall(json: Json, block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: HttpException) {
    Result.failure(AppException(e.toAppError(json)))
} catch (e: IOException) {
    Result.failure(AppException(AppError.Network))
} catch (e: Exception) {
    Result.failure(AppException(AppError.Unexpected(e)))
}

fun HttpException.toAppError(json: Json): AppError.Api {
    val body = response()?.errorBody()?.string()
    val envelope = body?.let { runCatching { json.decodeFromString<ErrorEnvelope>(it) }.getOrNull() }
    return AppError.Api(
        status = code(),
        code = envelope?.code ?: "HTTP_${code()}",
        message = envelope?.message ?: "Request failed (${code()})",
        envelope = envelope,
    )
}

val Throwable.appError: AppError
    get() = (this as? AppException)?.error ?: AppError.Unexpected(this)

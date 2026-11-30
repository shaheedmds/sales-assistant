package com.salesassistant.core.common

/** Explicit success/failure type so callers can never mistake a failure for success. */
sealed interface AppResult<out T> {
    data class Success<T>(val value: T) : AppResult<T>
    data class Failure(val error: AppError) : AppResult<Nothing>
}

sealed class AppError(open val message: String) {
    data class Network(override val message: String = "No connection to the server") : AppError(message)
    data class Unauthorized(override val message: String = "Please sign in again") : AppError(message)
    data class Server(val code: String, override val message: String) : AppError(message)
    data class Validation(override val message: String) : AppError(message)
    data class Storage(override val message: String) : AppError(message)
    data class Unknown(override val message: String = "Something went wrong") : AppError(message)
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(value))
    is AppResult.Failure -> this
}

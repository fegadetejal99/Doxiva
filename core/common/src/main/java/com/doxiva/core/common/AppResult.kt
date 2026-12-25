package com.doxiva.core.common

/**
 * Typed domain and infrastructure error hierarchy for Doxiva.
 */
sealed interface AppError {
    val message: String
    val cause: Throwable?

    data class Database(
        override val message: String,
        override val cause: Throwable? = null
    ) : AppError

    data class Storage(
        override val message: String,
        override val cause: Throwable? = null
    ) : AppError

    data class Validation(
        override val message: String,
        override val cause: Throwable? = null
    ) : AppError

    data class NotFound(
        override val message: String,
        override val cause: Throwable? = null
    ) : AppError

    data class Unknown(
        override val message: String,
        override val cause: Throwable? = null
    ) : AppError
}

/**
 * Uniform result wrapper for repository and service operations.
 */
sealed interface AppResult<out T> {
    data class Success<T>(val data: T) : AppResult<T>
    data class Error(val error: AppError) : AppResult<Nothing>
}

inline fun <T, R> AppResult<T>.map(transform: (T) -> R): AppResult<R> = when (this) {
    is AppResult.Success -> AppResult.Success(transform(data))
    is AppResult.Error -> this
}

inline fun <T> AppResult<T>.getOrNull(): T? = when (this) {
    is AppResult.Success -> data
    is AppResult.Error -> null
}

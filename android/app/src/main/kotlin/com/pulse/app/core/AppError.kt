package com.pulse.app.core

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Failure categories surfaced to the UI. Messages are user-facing (French). */
enum class ErrorKind { NETWORK, UNAVAILABLE, RATE_LIMITED, PERMISSION, UNKNOWN }

class SourceException(
    val kind: ErrorKind,
    override val message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/** Typed loading state used by search / remote content. */
sealed interface Resource<out T> {
    data object Idle : Resource<Nothing>
    data object Loading : Resource<Nothing>
    data class Success<T>(val data: T) : Resource<T>
    data class Failure(val kind: ErrorKind, val message: String) : Resource<Nothing>
}

fun Throwable.toSourceException(fallback: String = "Une erreur est survenue"): SourceException = when (this) {
    is SourceException -> this
    is UnknownHostException, is SocketTimeoutException ->
        SourceException(ErrorKind.NETWORK, "Pas de connexion internet", this)
    is IOException -> SourceException(ErrorKind.NETWORK, "Erreur réseau : ${message ?: "inconnue"}", this)
    else -> SourceException(ErrorKind.UNKNOWN, message ?: fallback, this)
}

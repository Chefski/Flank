package com.chefski.flank.data.api

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.MissingFieldException

/** Why a request failed. [message] can be shown to the user. */
sealed class VlrApiException(override val message: String) : Exception(message) {
    data object InvalidUrl : VlrApiException("The VLR API URL could not be created.") {
        private fun readResolve(): Any = InvalidUrl
    }

    data object InvalidResponse : VlrApiException("The VLR API returned an invalid response.") {
        private fun readResolve(): Any = InvalidResponse
    }

    data class HttpStatus(val statusCode: Int) : VlrApiException(
        when (statusCode) {
            429 -> "Too many requests. Wait a minute, then try again."
            in 500..599 -> "The data service is having trouble right now (error $statusCode). Try again shortly."
            else -> "The VLR API returned HTTP status $statusCode."
        },
    )

    data class Transport(val kind: TransportFailure) : VlrApiException(
        when (kind) {
            TransportFailure.Offline, TransportFailure.ConnectionLost ->
                "You’re offline. Check your connection and try again."
            TransportFailure.TimedOut -> "The request timed out. Try again in a moment."
            TransportFailure.HostUnreachable -> "Couldn’t reach the Flank data service. Try again in a moment."
            TransportFailure.Other -> "A network error occurred. Try again."
        },
    )

    data class RequestFailed(val reason: String?) : VlrApiException(reason ?: "The VLR API request failed.")

    val isRetryable: Boolean
        get() = when (this) {
            is HttpStatus -> statusCode == 408 || statusCode == 429 || statusCode in 500..599
            is Transport -> true
            InvalidUrl, InvalidResponse, is RequestFailed -> false
        }

    /** True only when the device's connection was the problem. */
    val isOffline: Boolean
        get() = this is Transport && (kind == TransportFailure.Offline || kind == TransportFailure.ConnectionLost)

    internal companion object {
        /** Says no more than that; the details are in the cause. */
        @OptIn(ExperimentalSerializationApi::class)
        fun undecodable(
            error: Throwable? = null,
            isMissing: Boolean = error is MissingFieldException,
        ): VlrApiException {
            val reason = if (isMissing) "it is missing" else "it isn’t in the correct format"
            val failure = RequestFailed(
                "The VLR API response could not be decoded: The data couldn’t be read because $reason.",
            )
            if (error != null) failure.initCause(error)
            return failure
        }
    }
}

enum class TransportFailure {
    Offline,
    ConnectionLost,
    TimedOut,
    HostUnreachable,
    Other,
}

/** What to tell the user about any error. */
val Throwable.userMessage: String
    get() = message?.takeIf { it.isNotBlank() } ?: "A network error occurred. Try again."

/** Whether asking again can help. An error nobody knows gets the benefit of the doubt. */
val Throwable.canRetry: Boolean
    get() = (this as? VlrApiException)?.isRetryable ?: true

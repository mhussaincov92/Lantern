package com.localchat.app

/**
 * An HTTP response was received from the configured provider.
 *
 * This is deliberately distinct from IOException: the host is reachable, and
 * retry policy can use the status code instead of treating every non-2xx
 * response as a network outage.
 */
internal open class ProviderHttpException(
    val statusCode: Int,
    details: String
) : IllegalStateException("The server responded with HTTP $statusCode. $details") {
    val isRetryable: Boolean
        get() = statusCode == 408 ||
            statusCode == 425 ||
            statusCode == 429 ||
            statusCode in 500..599
}

package com.localchat.app

/** Outcome of one probe-and-model-catalog reconnect attempt. */
internal enum class ReconnectAttemptOutcome {
    CONNECTED,
    RETRY,
    WAIT_FOR_USER,
    STALE_SELECTION
}

/** Backoff and discovery guardrails for automatic endpoint recovery. */
internal object ReconnectPolicy {
    private val delaysMs = longArrayOf(
        5_000L,
        10_000L,
        20_000L,
        30_000L,
        60_000L,
        120_000L
    )

    fun outcomeForFailure(error: Throwable): ReconnectAttemptOutcome = when (error) {
        is ProviderAuthenticationException -> ReconnectAttemptOutcome.WAIT_FOR_USER
        is ProviderHttpException -> if (error.isRetryable) {
            ReconnectAttemptOutcome.RETRY
        } else {
            ReconnectAttemptOutcome.WAIT_FOR_USER
        }
        // ProtocolException generally means a malformed/unsupported HTTP exchange,
        // not a transient transport outage worth retrying indefinitely.
        is java.net.ProtocolException,
        is javax.net.ssl.SSLHandshakeException,
        is javax.net.ssl.SSLPeerUnverifiedException,
        is java.security.cert.CertificateException -> ReconnectAttemptOutcome.WAIT_FOR_USER
        is java.io.IOException -> ReconnectAttemptOutcome.RETRY
        is kotlinx.coroutines.CancellationException -> ReconnectAttemptOutcome.STALE_SELECTION
        // Unsupported APIs, malformed catalogues and invalid endpoint setup
        // are actionable configuration problems, not transient network loss.
        else -> ReconnectAttemptOutcome.WAIT_FOR_USER
    }

    fun delayAfterFailureMs(failureCount: Int): Long {
        if (failureCount <= 0) return 0L
        return delaysMs[(failureCount - 1).coerceAtMost(delaysMs.lastIndex)]
    }

    fun shouldRunSubnetDiscovery(failureCount: Int, elapsedSinceLastScanMs: Long): Boolean =
        failureCount >= 6 && elapsedSinceLastScanMs >= 120_000L

    /**
     * A different listener found by a LAN scan is only a suggestion. It must
     * never silently replace the configured endpoint without explicit user
     * selection, even when it responds on the same port.
     */
    fun mayAutoReconnectDiscoveredEndpoint(configuredUrl: String, candidateUrl: String): Boolean {
        val configured = ServerUrlValidator.normalize(configuredUrl)
        val candidate = ServerUrlValidator.normalize(candidateUrl)
        return configured.isNotBlank() && configured == candidate
    }
}

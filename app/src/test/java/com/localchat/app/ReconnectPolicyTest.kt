package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {
    @Test
    fun authenticationAndNonRetryableProviderResponsesWaitForUserAction() {
        assertEquals(
            ReconnectAttemptOutcome.WAIT_FOR_USER,
            ReconnectPolicy.outcomeForFailure(
                ProviderAuthenticationException(401, "API key rejected")
            )
        )
        assertEquals(
            ReconnectAttemptOutcome.WAIT_FOR_USER,
            ReconnectPolicy.outcomeForFailure(
                ProviderHttpException(404, "Model endpoint not found")
            )
        )
        assertEquals(
            ReconnectAttemptOutcome.WAIT_FOR_USER,
            ReconnectPolicy.outcomeForFailure(
                ProviderHttpException(422, "Invalid request")
            )
        )
    }

    @Test
    fun unsupportedProviderResponsesAndMalformedConfigurationWaitForUser() {
        listOf(
            IllegalStateException("Provider API is unsupported"),
            IllegalArgumentException("Invalid endpoint"),
            java.net.ProtocolException("Unexpected response")
        ).forEach { error ->
            assertEquals(
                ReconnectAttemptOutcome.WAIT_FOR_USER,
                ReconnectPolicy.outcomeForFailure(error)
            )
        }
    }

    @Test
    fun tlsCertificateAndHostnameFailuresRequireUserAction() {
        listOf(
            javax.net.ssl.SSLHandshakeException("certificate rejected"),
            javax.net.ssl.SSLPeerUnverifiedException("hostname mismatch"),
            java.security.cert.CertificateException("untrusted issuer"),
            java.net.ProtocolException("malformed HTTP response")
        ).forEach { error ->
            assertEquals(
                ReconnectAttemptOutcome.WAIT_FOR_USER,
                ReconnectPolicy.outcomeForFailure(error)
            )
        }
    }

    @Test
    fun transientProviderResponsesAndNetworkFailuresRemainRetryable() {
        listOf(408, 425, 429, 500, 502, 503, 599).forEach { status ->
            assertEquals(
                "HTTP $status",
                ReconnectAttemptOutcome.RETRY,
                ReconnectPolicy.outcomeForFailure(ProviderHttpException(status, "temporary"))
            )
        }
        assertEquals(
            ReconnectAttemptOutcome.RETRY,
            ReconnectPolicy.outcomeForFailure(java.io.IOException("connection reset"))
        )
    }

    @Test
    fun retryDelayUsesCappedExponentialBackoff() {
        assertEquals(0L, ReconnectPolicy.delayAfterFailureMs(0))
        assertEquals(5_000L, ReconnectPolicy.delayAfterFailureMs(1))
        assertEquals(10_000L, ReconnectPolicy.delayAfterFailureMs(2))
        assertEquals(20_000L, ReconnectPolicy.delayAfterFailureMs(3))
        assertEquals(30_000L, ReconnectPolicy.delayAfterFailureMs(4))
        assertEquals(60_000L, ReconnectPolicy.delayAfterFailureMs(5))
        assertEquals(120_000L, ReconnectPolicy.delayAfterFailureMs(6))
        assertEquals(120_000L, ReconnectPolicy.delayAfterFailureMs(20))
    }

    @Test
    fun subnetDiscoveryWaitsUntilRepeatedFailureAndTwoMinutesBetweenScans() {
        assertFalse(ReconnectPolicy.shouldRunSubnetDiscovery(5, 120_000L))
        assertFalse(ReconnectPolicy.shouldRunSubnetDiscovery(6, 119_999L))
        assertTrue(ReconnectPolicy.shouldRunSubnetDiscovery(6, 120_000L))
        assertTrue(ReconnectPolicy.shouldRunSubnetDiscovery(10, 500_000L))
    }

    @Test
    fun discoveredEndpointNeverReplacesDifferentConfiguredHostAutomatically() {
        assertFalse(
            ReconnectPolicy.mayAutoReconnectDiscoveredEndpoint(
                "http://192.168.1.20:11434",
                "http://192.168.1.30:11434"
            )
        )
        assertFalse(
            ReconnectPolicy.mayAutoReconnectDiscoveredEndpoint(
                "http://192.168.1.20:11434",
                "http://192.168.1.20:1234"
            )
        )
        assertTrue(
            ReconnectPolicy.mayAutoReconnectDiscoveredEndpoint(
                "http://192.168.1.20:11434/",
                "http://192.168.1.20:11434"
            )
        )
    }
}

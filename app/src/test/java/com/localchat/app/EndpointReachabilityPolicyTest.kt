package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointReachabilityPolicyTest {
    @Test
    fun providerResponsesProveTheHostIsReachable() {
        listOf(200, 301, 401, 403, 404, 429, 500, 503).forEach { status ->
            assertTrue("HTTP $status should count as reachable", EndpointReachabilityPolicy.hasHttpResponse(status))
        }
    }

    @Test
    fun unknownProviderStillHasAGenericLivenessProbeBeforeFirstSuccessfulDiscovery() {
        assertEquals(
            "/v1/models",
            EndpointReachabilityPolicy.livenessPath("", "")
        )
        assertEquals(
            "/api/tags",
            EndpointReachabilityPolicy.livenessPath("", "ollama")
        )
        assertEquals(
            "/api/extra/version",
            EndpointReachabilityPolicy.livenessPath("koboldcpp", "")
        )
        assertEquals(
            "/health",
            EndpointReachabilityPolicy.livenessPath("lantern_kb", "")
        )
        assertEquals(
            "/api/v1/models",
            EndpointReachabilityPolicy.livenessPath("lm_studio", "")
        )
    }

    @Test
    fun absentOrInvalidHttpStatusDoesNotCountAsReachable() {
        listOf(-1, 0, 99, 600, 999).forEach { status ->
            assertFalse("HTTP status $status must not count as reachable", EndpointReachabilityPolicy.hasHttpResponse(status))
        }
    }
}

package com.localchat.app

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
    fun absentOrInvalidHttpStatusDoesNotCountAsReachable() {
        listOf(-1, 0, 99, 600, 999).forEach { status ->
            assertFalse("HTTP status $status must not count as reachable", EndpointReachabilityPolicy.hasHttpResponse(status))
        }
    }
}

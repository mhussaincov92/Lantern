package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ChatHttpClientPolicyTest {
    @Test
    fun chatPostRequestsAreNeverAutomaticallyReplayedOrRedirected() {
        val client = createLanternChatHttpClient()

        assertFalse(client.retryOnConnectionFailure)
        assertFalse(client.followRedirects)
        assertFalse(client.followSslRedirects)
    }

    @Test
    fun streamingHasNoTotalDeadlineAndAllowsLongModelThinkingPeriods() {
        val client = createLanternChatHttpClient()

        assertEquals(0, client.callTimeoutMillis)
        assertEquals(30_000, client.connectTimeoutMillis)
        assertEquals(10 * 60 * 1000, client.readTimeoutMillis)
    }
}

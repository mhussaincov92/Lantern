package com.localchat.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AssistantLaunchTokenTest {
    @Test
    fun validTokenCanOnlyBeConsumedOnce() {
        AssistantLaunchToken.clearForTest()
        val token = AssistantLaunchToken.issue(nowMs = 1_000L)
        assertTrue(AssistantLaunchToken.consume(token, nowMs = 1_100L))
        assertFalse(AssistantLaunchToken.consume(token, nowMs = 1_101L))
    }

    @Test
    fun wrongTokenDoesNotConsumeTheValidCapability() {
        AssistantLaunchToken.clearForTest()
        val token = AssistantLaunchToken.issue(nowMs = 1_000L)
        assertFalse(AssistantLaunchToken.consume("attacker-supplied", nowMs = 1_100L))
        assertTrue(AssistantLaunchToken.consume(token, nowMs = 1_101L))
    }

    @Test
    fun expiredTokenIsRejectedAndConsumed() {
        AssistantLaunchToken.clearForTest()
        val token = AssistantLaunchToken.issue(nowMs = 1_000L)
        assertFalse(AssistantLaunchToken.consume(token, nowMs = 31_001L))
        assertFalse(AssistantLaunchToken.consume(token, nowMs = 31_002L))
    }

    @Test
    fun blankCandidatesAreRejected() {
        AssistantLaunchToken.clearForTest()
        AssistantLaunchToken.issue(nowMs = 1_000L)
        assertFalse(AssistantLaunchToken.consume(null, nowMs = 1_100L))
        assertFalse(AssistantLaunchToken.consume("", nowMs = 1_100L))
        AssistantLaunchToken.clearForTest()
    }
}

package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecognitionFinalResultDeliveryTest {
    @Test
    fun emptyResultReleasesExactlyOnceAndReportsEmptyResultExactlyOnce() {
        var releaseCalls = 0
        var resultCalls = 0
        var emptyResultCalls = 0

        deliverFinalRecognitionResult(
            result = null as String?,
            release = { releaseCalls++; true },
            onResult = { resultCalls++ },
            onEmptyResult = { emptyResultCalls++ }
        )

        assertEquals(1, releaseCalls)
        assertEquals(0, resultCalls)
        assertEquals(1, emptyResultCalls)
    }

    @Test
    fun nonEmptyResultReleasesOnceAndForwardsTheOriginalValue() {
        var releaseCalls = 0
        val delivered = mutableListOf<String>()
        var emptyResultCalls = 0

        deliverFinalRecognitionResult(
            result = "final transcript",
            release = { releaseCalls++; true },
            onResult = delivered::add,
            onEmptyResult = { emptyResultCalls++ }
        )

        assertEquals(1, releaseCalls)
        assertEquals(listOf("final transcript"), delivered)
        assertEquals(0, emptyResultCalls)
    }

    @Test
    fun staleCallbackDoesNotDeliverResultsOrEmptyResult() {
        var releaseCalls = 0
        var resultCalls = 0
        var emptyResultCalls = 0

        deliverFinalRecognitionResult(
            result = "stale transcript",
            release = { releaseCalls++; false },
            onResult = { resultCalls++ },
            onEmptyResult = { emptyResultCalls++ }
        )

        assertEquals(1, releaseCalls)
        assertEquals(0, resultCalls)
        assertEquals(0, emptyResultCalls)
        assertTrue(releaseCalls > 0)
    }
}

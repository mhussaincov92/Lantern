package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageFrameLifecycleTest {
    @Test
    fun closesFrameAfterSuccessfulAnalysis() {
        val events = mutableListOf<String>()

        withImageFrameClosed(
            analyze = { events += "analyze" },
            closeFrame = { events += "close" }
        )

        assertEquals(listOf("analyze", "close"), events)
    }

    @Test
    fun closesFrameWhenAnalysisThrows() {
        val events = mutableListOf<String>()
        val failure = runCatching {
            withImageFrameClosed(
                analyze = {
                    events += "analyze"
                    throw IllegalStateException("injected analyzer failure")
                },
                closeFrame = { events += "close" }
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals(listOf("analyze", "close"), events)
    }
}

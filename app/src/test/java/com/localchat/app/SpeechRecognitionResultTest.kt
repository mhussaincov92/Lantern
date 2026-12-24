package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SpeechRecognitionResultTest {
    @Test
    fun selectsFirstNonBlankTranscript() {
        assertEquals(
            "turn on the lights",
            SpeechRecognitionResult.firstUsableTranscript(
                listOf("  ", " turn on the lights ", "another option")
            )
        )
    }

    @Test
    fun rejectsEmptyOrMissingResults() {
        assertNull(SpeechRecognitionResult.firstUsableTranscript(null))
        assertNull(SpeechRecognitionResult.firstUsableTranscript(emptyList()))
        assertNull(SpeechRecognitionResult.firstUsableTranscript(listOf("", "   ")))
    }
}

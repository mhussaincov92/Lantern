package com.localchat.app

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechRecognitionRecoveryPolicyTest {
    @Test
    fun missingOrBlankSelectedProviderIsDetectedBeforeRecognitionStarts() {
        assertFalse(SpeechRecognitionRecoveryPolicy.hasSelectedProvider(null))
        assertFalse(SpeechRecognitionRecoveryPolicy.hasSelectedProvider(""))
        assertFalse(SpeechRecognitionRecoveryPolicy.hasSelectedProvider("   "))
        assertTrue(
            SpeechRecognitionRecoveryPolicy.hasSelectedProvider(
                "com.example.speech/.RecognitionService"
            )
        )
    }

    @Test
    fun clientErrorDuringCustomAudioGetsOneManagedMicrophoneFallback() {
        assertTrue(
            SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                error = SpeechRecognizer.ERROR_CLIENT,
                customAudioInUse = true,
                fallbackAlreadyAttempted = false,
                stopRequested = false
            )
        )
    }

    @Test
    fun otherErrorsDoNotTriggerCustomAudioFallback() {
        listOf(
            SpeechRecognizer.ERROR_NO_MATCH,
            SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
            SpeechRecognizer.ERROR_AUDIO,
            SpeechRecognizer.ERROR_SERVER
        ).forEach { error ->
            assertFalse(
                "Unexpected fallback for error $error",
                SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                    error = error,
                    customAudioInUse = true,
                    fallbackAlreadyAttempted = false,
                    stopRequested = false
                )
            )
        }
    }

    @Test
    fun clientErrorDoesNotRetryWhenManagedMicrophoneIsAlreadyInUse() {
        assertFalse(
            SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                error = SpeechRecognizer.ERROR_CLIENT,
                customAudioInUse = false,
                fallbackAlreadyAttempted = false,
                stopRequested = false
            )
        )
    }

    @Test
    fun clientErrorDoesNotRetryMoreThanOnce() {
        assertFalse(
            SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                error = SpeechRecognizer.ERROR_CLIENT,
                customAudioInUse = true,
                fallbackAlreadyAttempted = true,
                stopRequested = false
            )
        )
    }

    @Test
    fun clientErrorDoesNotRestartAfterUserRequestedStop() {
        assertFalse(
            SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                error = SpeechRecognizer.ERROR_CLIENT,
                customAudioInUse = true,
                fallbackAlreadyAttempted = false,
                stopRequested = true
            )
        )
    }

    @Test
    fun knownErrorCodesAreLoggedWithPlatformNames() {
        assertEquals(
            "ERROR_CLIENT",
            SpeechRecognitionRecoveryPolicy.errorName(SpeechRecognizer.ERROR_CLIENT)
        )
        assertEquals(
            "ERROR_SPEECH_TIMEOUT",
            SpeechRecognitionRecoveryPolicy.errorName(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        )
        assertEquals("ERROR_UNKNOWN", SpeechRecognitionRecoveryPolicy.errorName(-1))
    }
}

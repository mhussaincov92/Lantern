package com.localchat.app

import android.speech.SpeechRecognizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechRecognitionRecoveryPolicyTest {
    private val installed = setOf(
        "com.example.speech/com.example.speech.RecognitionService"
    )

    @Test
    fun missingMalformedOrUnavailableProviderIsRejected() {
        assertFalse(
            SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
                null, "com.localchat.app", installed
            )
        )
        assertFalse(
            SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
                "   ", "com.localchat.app", installed
            )
        )
        assertFalse(
            SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
                "not-a-component", "com.localchat.app", installed
            )
        )
        assertFalse(
            SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
                "com.example.missing/.RecognitionService", "com.localchat.app", installed
            )
        )
    }

    @Test
    fun installedExternalProviderAcceptsFlattenedAndRelativeClassNames() {
        assertTrue(
            SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
                "com.example.speech/com.example.speech.RecognitionService",
                "com.localchat.app",
                installed
            )
        )
        assertTrue(
            SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
                "com.example.speech/.RecognitionService",
                "com.localchat.app",
                installed
            )
        )
    }

    @Test
    fun lanternCompatibilityBridgeCannotBeSelectedAsItsOwnRecognitionProvider() {
        assertFalse(
            SpeechRecognitionRecoveryPolicy.hasUsableSelectedProvider(
                "com.localchat.app/com.localchat.app.LocalRecognitionService",
                "com.localchat.app",
                setOf("com.localchat.app/com.localchat.app.LocalRecognitionService")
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
    fun fallbackIsNeverRepeatedOrStartedAfterStop() {
        assertFalse(
            SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                SpeechRecognizer.ERROR_CLIENT, true, true, false
            )
        )
        assertFalse(
            SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                SpeechRecognizer.ERROR_CLIENT, true, false, true
            )
        )
        assertFalse(
            SpeechRecognitionRecoveryPolicy.shouldFallbackToManagedMicrophone(
                SpeechRecognizer.ERROR_CLIENT, false, false, false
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

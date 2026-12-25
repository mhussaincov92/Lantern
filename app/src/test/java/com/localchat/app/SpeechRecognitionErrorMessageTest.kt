package com.localchat.app

import android.speech.SpeechRecognizer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechRecognitionErrorMessageTest {
    @Test
    fun networkErrorsExplainTheProblemAndOfferRecovery() {
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                .contains("Check your network")
        )
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_NETWORK)
                .contains("offline speech recognizer")
        )
    }

    @Test
    fun microphoneAndPermissionErrorsExplainWhatToCheck() {
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_AUDIO)
                .contains("microphone")
        )
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                .contains("Android app settings")
        )
    }

    @Test
    fun busyAndLanguageErrorsGiveARecoverableNextStep() {
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
                .contains("Wait a moment")
        )
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED)
                .contains("Choose another language")
        )
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
                .contains("Download it")
        )
    }

    @Test
    fun noMatchAndTimeoutExplainHowToTryAgain() {
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_NO_MATCH)
                .contains("quieter place")
        )
        assertTrue(
            SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
                .contains("begin speaking")
        )
    }

    @Test
    fun clientErrorGivesProviderNeutralRecoveryAdvice() {
        val message = SpeechRecognitionErrorMessage.forError(SpeechRecognizer.ERROR_CLIENT)

        assertTrue(message.contains("could not start the speech recognition session"))
        assertTrue(message.contains("choose another provider"))
        assertFalse(message.contains("no speech recognition provider is selected"))
    }

    @Test
    fun unexpectedErrorsUseFriendlyFallbackInsteadOfRawNumber() {
        val unknownError = 987654
        val message = SpeechRecognitionErrorMessage.forError(unknownError)

        assertTrue(message.contains("stopped unexpectedly"))
        assertFalse(message.contains(unknownError.toString()))
    }
}

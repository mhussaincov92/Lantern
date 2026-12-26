package com.localchat.app

import android.speech.SpeechRecognizer

/**
 * Turns Android speech-recognizer failures into actionable messages.
 *
 * Keep platform error numbers in Logcat for diagnosis; they are not useful
 * as the only feedback presented to someone using a screen reader.
 */
internal object SpeechRecognitionErrorMessage {
    fun forError(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT ->
            "The speech service timed out while connecting. Check your network, or use an offline speech recognizer."

        SpeechRecognizer.ERROR_NETWORK ->
            "The speech service could not reach its server. Check your network, or use an offline speech recognizer."

        SpeechRecognizer.ERROR_AUDIO ->
            "Lantern could not capture microphone audio. Check microphone access and close other apps using the microphone, then try again."

        SpeechRecognizer.ERROR_SERVER ->
            "The speech service reported an error. Try again; if it keeps happening, choose another speech recognition service."

        SpeechRecognizer.ERROR_CLIENT ->
            "Android could not start the speech recognition session. Try again. If this keeps happening, check the selected speech recognition service in Android Voice Input settings, or choose another provider."

        SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
            "No speech was detected before listening timed out. Try again and begin speaking after Lantern says Listening."

        SpeechRecognizer.ERROR_NO_MATCH ->
            "The speech recognizer could not make out the speech. Try again in a quieter place, or type your message."

        SpeechRecognizer.ERROR_RECOGNIZER_BUSY ->
            "The speech recognizer is busy with another request. Wait a moment and try again."

        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS ->
            "Microphone permission is unavailable. Allow microphone access for Lantern in Android app settings, then try again."

        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS ->
            "Android has temporarily limited speech recognition requests. Wait a moment before trying again."

        SpeechRecognizer.ERROR_SERVER_DISCONNECTED ->
            "The speech recognition service disconnected. Try again, or choose another recognizer."

        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ->
            "The speech recognizer does not support the selected language. Choose another language or recognizer."

        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
            "The selected speech language is not available on this device yet. Download it in Android speech settings or choose another language."

        else ->
            "Voice recognition stopped unexpectedly. You can try again, or type your message."
    }
}

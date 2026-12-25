package com.localchat.app

/** Parses the final result returned by Android's external speech recognizer. */
internal object SpeechRecognitionResult {
    fun firstUsableTranscript(results: List<String>?): String? =
        results?.firstOrNull { it.isNotBlank() }?.trim()?.takeIf { it.isNotEmpty() }
}

package com.localchat.app

import android.speech.SpeechRecognizer

/**
 * Recovery rules for recognition providers that reject Android's optional
 * custom-audio input, plus validation of the system-selected provider.
 */
internal object SpeechRecognitionRecoveryPolicy {
    /**
     * Confirms that Android's configured provider is a real installed external
     * RecognitionService, rather than a blank/stale setting or Lantern's own
     * legacy compatibility bridge.
     *
     * Component strings in [installedComponents] must be flattened using
     * ComponentName.flattenToString() by the caller.
     */
    fun hasUsableSelectedProvider(
        configuredComponent: String?,
        ownPackageName: String,
        installedComponents: Set<String>
    ): Boolean {
        val raw = configuredComponent?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val separator = raw.indexOf('/')
        if (separator <= 0 || separator == raw.lastIndex) return false

        val providerPackage = raw.substring(0, separator)
        if (providerPackage == ownPackageName) return false

        val rawClass = raw.substring(separator + 1)
        val providerClass = when {
            rawClass.isBlank() -> return false
            rawClass.startsWith(".") -> providerPackage + rawClass
            else -> rawClass
        }
        return "$providerPackage/$providerClass" in installedComponents
    }

    fun shouldFallbackToManagedMicrophone(
        error: Int,
        customAudioInUse: Boolean,
        fallbackAlreadyAttempted: Boolean,
        stopRequested: Boolean
    ): Boolean =
        error == SpeechRecognizer.ERROR_CLIENT &&
            customAudioInUse &&
            !fallbackAlreadyAttempted &&
            !stopRequested

    fun errorName(error: Int): String = when (error) {
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "ERROR_NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_NETWORK -> "ERROR_NETWORK"
        SpeechRecognizer.ERROR_AUDIO -> "ERROR_AUDIO"
        SpeechRecognizer.ERROR_SERVER -> "ERROR_SERVER"
        SpeechRecognizer.ERROR_CLIENT -> "ERROR_CLIENT"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "ERROR_SPEECH_TIMEOUT"
        SpeechRecognizer.ERROR_NO_MATCH -> "ERROR_NO_MATCH"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "ERROR_RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "ERROR_INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_TOO_MANY_REQUESTS -> "ERROR_TOO_MANY_REQUESTS"
        SpeechRecognizer.ERROR_SERVER_DISCONNECTED -> "ERROR_SERVER_DISCONNECTED"
        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED -> "ERROR_LANGUAGE_NOT_SUPPORTED"
        SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> "ERROR_LANGUAGE_UNAVAILABLE"
        SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT -> "ERROR_CANNOT_CHECK_SUPPORT"
        SpeechRecognizer.ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS -> "ERROR_CANNOT_LISTEN_TO_DOWNLOAD_EVENTS"
        else -> "ERROR_UNKNOWN"
    }
}

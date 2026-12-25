package com.localchat.app

/**
 * Delivers a terminal recognizer result only when the callback still owns the active
 * recognizer. The release callback is invoked exactly once, including for an empty result.
 */
internal fun <T : Any> deliverFinalRecognitionResult(
    result: T?,
    release: () -> Boolean,
    onResult: (T) -> Unit,
    onEmptyResult: () -> Unit
) {
    if (!release()) return
    if (result == null) {
        onEmptyResult()
    } else {
        onResult(result)
    }
}

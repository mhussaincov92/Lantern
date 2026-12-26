package com.localchat.app

/**
 * Identifies one user-initiated speech-capture request.
 *
 * SpeechRecognizer callbacks may already be queued when a request is stopped,
 * destroyed or replaced. Each request receives a new token, and late callbacks
 * may only mutate Activity state while their original token is still current.
 */
internal class VoiceRecognitionSessionGuard {
    private var nextSessionId = 0L
    private var activeSessionId: Long? = null

    @Synchronized
    fun begin(): Long {
        check(nextSessionId < Long.MAX_VALUE) {
            "Voice recognition session identifier exhausted."
        }
        val id = ++nextSessionId
        activeSessionId = id
        return id
    }

    @Synchronized
    fun isCurrent(sessionId: Long): Boolean =
        activeSessionId == sessionId

    @Synchronized
    fun release(sessionId: Long): Boolean {
        if (activeSessionId != sessionId) return false
        activeSessionId = null
        return true
    }

    @Synchronized
    fun invalidate() {
        activeSessionId = null
    }
}

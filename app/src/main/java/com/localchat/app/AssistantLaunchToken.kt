package com.localchat.app

import android.os.SystemClock
import java.util.UUID

/**
 * One-use in-process capability proving that an ACTION_ASSIST launch came
 * from Lantern's permission-protected VoiceInteractionSession.
 *
 * An exported ACTION_ASSIST activity filter alone is not proof that Android's
 * system assistant invoked the Activity. This token prevents an arbitrary app
 * from triggering the user's opt-in auto-listening behavior by sending an
 * ordinary explicit ACTION_ASSIST intent.
 */
internal object AssistantLaunchToken {
    const val EXTRA = "com.localchat.app.extra.TRUSTED_ASSIST_LAUNCH"

    private const val MAX_AGE_MS = 30_000L
    private var pendingToken: String? = null
    private var issuedAtMs: Long = 0L

    @Synchronized
    fun issue(nowMs: Long = SystemClock.elapsedRealtime()): String {
        val token = UUID.randomUUID().toString()
        pendingToken = token
        issuedAtMs = nowMs
        return token
    }

    @Synchronized
    fun consume(candidate: String?, nowMs: Long = SystemClock.elapsedRealtime()): Boolean {
        val expected = pendingToken ?: return false
        if (candidate.isNullOrBlank() || candidate != expected) return false
        val age = nowMs - issuedAtMs
        pendingToken = null
        issuedAtMs = 0L
        return age in 0..MAX_AGE_MS
    }

    @Synchronized
    fun revoke(candidate: String?) {
        if (candidate != null && candidate == pendingToken) {
            pendingToken = null
            issuedAtMs = 0L
        }
    }

    @Synchronized
    internal fun clearForTest() {
        pendingToken = null
        issuedAtMs = 0L
    }
}

package com.localchat.app

/** The outcome of a permission result arriving for a pending voice request. */
internal enum class VoicePermissionLaunchDecision {
    START,
    STOPPED,
    STALE
}

/** Keeps a cancelled or obsolete permission request from starting microphone capture. */
internal object VoicePermissionLaunchPolicy {
    fun decide(
        sessionIsCurrent: Boolean,
        requestIsPending: Boolean,
        recognitionIsActive: Boolean,
        stopRequested: Boolean
    ): VoicePermissionLaunchDecision {
        if (!sessionIsCurrent || !requestIsPending || !recognitionIsActive) {
            return VoicePermissionLaunchDecision.STALE
        }
        return if (stopRequested) {
            VoicePermissionLaunchDecision.STOPPED
        } else {
            VoicePermissionLaunchDecision.START
        }
    }
}

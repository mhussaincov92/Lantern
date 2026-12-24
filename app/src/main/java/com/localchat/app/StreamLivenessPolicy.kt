package com.localchat.app

/** Timing policy for detecting a stalled provider stream without interrupting slow local inference. */
internal object StreamLivenessPolicy {
    const val PROBE_INTERVAL_MS = 15_000L
    const val IDLE_BEFORE_PROBE_MS = 120_000L
    const val FAILED_PROBES_BEFORE_DISCONNECT = 3

    fun shouldProbe(idleForMs: Long): Boolean =
        idleForMs >= IDLE_BEFORE_PROBE_MS

    fun nextConsecutiveFailures(
        currentFailures: Int,
        probeSucceeded: Boolean,
        pausedForPower: Boolean = false
    ): Int = when {
        pausedForPower || probeSucceeded -> 0
        else -> (currentFailures + 1).coerceAtLeast(0)
    }

    fun shouldDeclareDisconnected(consecutiveFailures: Int): Boolean =
        consecutiveFailures >= FAILED_PROBES_BEFORE_DISCONNECT
}

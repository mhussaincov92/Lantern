package com.localchat.app

/**
 * Shared policy for foreground generation, Doze and automatic recovery.
 * Doze is a platform battery state, not a connection failure: network probes
 * pause and generation locks are released until Android exits idle mode.
 */
internal object RuntimePowerPolicy {
    fun shouldProbeNetwork(deviceIdle: Boolean): Boolean = !deviceIdle

    fun shouldHoldGenerationLocks(
        generating: Boolean,
        deviceIdle: Boolean
    ): Boolean = generating && !deviceIdle

    fun shouldAttemptAutomaticReconnect(
        disconnected: Boolean,
        busy: Boolean,
        finalizingTurn: Boolean,
        testing: Boolean,
        requiresUserAction: Boolean,
        deviceIdle: Boolean,
        networkAvailable: Boolean,
        serverUrl: String
    ): Boolean =
        disconnected &&
            !busy &&
            !finalizingTurn &&
            !testing &&
            !requiresUserAction &&
            !deviceIdle &&
            networkAvailable &&
            serverUrl.isNotBlank()
}

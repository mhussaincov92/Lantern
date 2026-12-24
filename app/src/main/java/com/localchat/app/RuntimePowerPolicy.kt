package com.localchat.app

import android.content.Context
import android.os.Build
import android.os.PowerManager

/**
 * Shared policy for foreground generation, Doze, Low Power Standby and automatic recovery.
 *
 * Low Power Standby is separate from Doze. On supported Android versions it can block
 * network access and ignore wake locks while the device is non-interactive, even for
 * foreground services. API 34+ also exposes whether this app is exempt.
 */
internal object RuntimePowerPolicy {
    fun isLowPowerStandbyBlocking(
        sdkInt: Int,
        enabled: Boolean,
        interactive: Boolean,
        exempt: Boolean = false
    ): Boolean =
        sdkInt >= Build.VERSION_CODES.TIRAMISU && enabled && !interactive && !exempt

    fun shouldProbeNetwork(
        deviceIdle: Boolean,
        lowPowerStandbyRestricted: Boolean = false
    ): Boolean = !deviceIdle && !lowPowerStandbyRestricted

    fun shouldHoldGenerationLocks(
        generating: Boolean,
        deviceIdle: Boolean,
        lowPowerStandbyRestricted: Boolean = false
    ): Boolean = generating && !deviceIdle && !lowPowerStandbyRestricted

    fun shouldAttemptAutomaticReconnect(
        disconnected: Boolean,
        busy: Boolean,
        finalizingTurn: Boolean,
        testing: Boolean,
        requiresUserAction: Boolean,
        deviceIdle: Boolean,
        networkAvailable: Boolean,
        serverUrl: String,
        lowPowerStandbyRestricted: Boolean = false
    ): Boolean =
        disconnected &&
            !busy &&
            !finalizingTurn &&
            !testing &&
            !requiresUserAction &&
            !deviceIdle &&
            !lowPowerStandbyRestricted &&
            networkAvailable &&
            serverUrl.isNotBlank()
}

/**
 * Returns true only while Low Power Standby can restrict this app's network and wake locks.
 * API 33 introduced the state query; API 34 added the public app-exemption query.
 */
internal fun isLowPowerStandbyRestrictingApp(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
    val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        ?: return false
    val exempt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
        powerManager.isExemptFromLowPowerStandby
    return RuntimePowerPolicy.isLowPowerStandbyBlocking(
        sdkInt = Build.VERSION.SDK_INT,
        enabled = powerManager.isLowPowerStandbyEnabled,
        interactive = powerManager.isInteractive,
        exempt = exempt
    )
}

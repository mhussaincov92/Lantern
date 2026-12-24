package com.localchat.app

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class LanternForegroundServicePolicyTest {
    @Test
    fun generationUsesDataSyncTypeOnly() {
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            activeForegroundServiceTypes(generating = true, speaking = false)
        )
    }

    @Test
    fun speechUsesMediaPlaybackTypeOnly() {
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            activeForegroundServiceTypes(generating = false, speaking = true)
        )
    }

    @Test
    fun generationAndSpeechRequestBothForegroundTypes() {
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            activeForegroundServiceTypes(generating = true, speaking = true)
        )
    }

    @Test
    fun wifiLockIsUsedOnlyWhereHighPerformanceModeIsNotRemapped() {
        assertEquals(
            android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,
            wifiLockModeForSdk(26)
        )
        assertEquals(
            android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF,
            wifiLockModeForSdk(33)
        )
        assertEquals(null, wifiLockModeForSdk(34))
        assertEquals(null, wifiLockModeForSdk(35))
        assertEquals(null, wifiLockModeForSdk(37))
    }

    @Test
    fun idleWorkRequestsNoForegroundType() {
        assertEquals(0, activeForegroundServiceTypes(generating = false, speaking = false))
    }
}

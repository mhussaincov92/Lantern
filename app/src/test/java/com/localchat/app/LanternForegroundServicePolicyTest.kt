package com.localchat.app

import android.content.pm.ServiceInfo
import org.junit.Assert.assertEquals
import org.junit.Test

class LanternForegroundServicePolicyTest {
    @Test
    fun generationServiceUsesOnlyDataSyncType() {
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            generationForegroundServiceType()
        )
    }

    @Test
    fun speechServiceUsesOnlyMediaPlaybackType() {
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            speechForegroundServiceType()
        )
    }

    @Test
    fun generationAndSpeechAreSeparateForegroundServiceTypes() {
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            generationForegroundServiceType()
        )
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            speechForegroundServiceType()
        )
        assertEquals(
            0,
            generationForegroundServiceType() and
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )
        assertEquals(
            0,
            speechForegroundServiceType() and
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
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

package com.localchat.app

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Looper
import android.os.PowerManager
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowPowerManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class LanternForegroundServiceLifecycleTest {
    private lateinit var controller: ServiceController<LanternForegroundService>
    private lateinit var service: LanternForegroundService
    private var destroyed = false

    @Before
    fun setUp() {
        controller = Robolectric.buildService(LanternForegroundService::class.java)
            .withIntent(Intent().setAction(ACTION_START))
            .create()
        service = controller.get()
    }

    @After
    fun tearDown() {
        if (!destroyed) controller.destroy()
    }

    @Test
    fun startPromotesToDataSyncAndAcquiresBothLocks() {
        assertEquals(Service.START_NOT_STICKY, startGeneration())

        val foreground = shadowOf(service)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            service.foregroundServiceType
        )
        assertTrue(foreground.isLastForegroundNotificationAttached)
        val notification = foreground.lastForegroundNotification
        assertNotNull(notification)
        assertTrue((notification!!.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0)

        val manager = service.getSystemService(NotificationManager::class.java)
        assertNotNull(manager.getNotificationChannel(ACTIVE_CHANNEL_ID))

        val wakeLock = requireNotNull(ShadowPowerManager.getLatestWakeLock())
        assertEquals("Lantern::ActiveSessionLock", shadowOf(wakeLock).getTag())
        assertFalse(shadowOf(wakeLock).isReferenceCounted)
        assertTrue(wakeLock.isHeld)

        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager
        assertEquals(1, shadowOf(wifiManager).getActiveLockCount())
    }

    @Test
    fun enteringDozeReleasesBothLocksAndLeavingDozeRestoresThem() {
        startGeneration()
        val powerManager = service.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = requireNotNull(ShadowPowerManager.getLatestWakeLock())
        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager

        assertTrue(wakeLock.isHeld)
        assertEquals(1, shadowOf(wifiManager).getActiveLockCount())

        shadowOf(powerManager).setIsDeviceIdleMode(true)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(wakeLock.isHeld)
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())

        shadowOf(powerManager).setIsDeviceIdleMode(false)
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(wakeLock.isHeld)
        assertEquals(1, shadowOf(wifiManager).getActiveLockCount())
    }

    @Test
    fun stopActionReleasesLocksAndRemovesForegroundNotification() {
        startGeneration()

        val result = service.onStartCommand(
            Intent().setAction(ACTION_STOP),
            0,
            2
        )

        assertEquals(Service.START_NOT_STICKY, result)
        val foreground = shadowOf(service)
        assertTrue(foreground.isStoppedBySelf)
        assertEquals(2, foreground.stopSelfResultId)
        assertTrue(foreground.isForegroundStopped)
        assertTrue(foreground.notificationShouldRemoved)
        assertFalse(foreground.isLastForegroundNotificationAttached)

        assertFalse(requireNotNull(ShadowPowerManager.getLatestWakeLock()).isHeld)
        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())
    }

    @Test
    fun destroyingAnActiveServiceUnregistersAndReleasesItsResources() {
        startGeneration()
        val wakeLock = requireNotNull(ShadowPowerManager.getLatestWakeLock())
        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager
        assertTrue(wakeLock.isHeld)
        assertEquals(1, shadowOf(wifiManager).getActiveLockCount())

        controller.destroy()
        destroyed = true

        assertFalse(wakeLock.isHeld)
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())
        shadowOf(RuntimeEnvironment.getApplication()).assertNoBroadcastListenersOfActionRegistered(
            service,
            PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED
        )
    }

    @Test
    fun activeGenerationRenewsItsLockLeaseInsteadOfLosingProtectionAfterSixHours() {
        startGeneration()
        val wakeLock = requireNotNull(ShadowPowerManager.getLatestWakeLock())
        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager

        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.HOURS)
        shadowOf(Looper.getMainLooper()).idleFor(1, TimeUnit.MINUTES)

        assertTrue(
            "The generation CPU wake lock should still be held while generation is active",
            wakeLock.isHeld
        )
        assertTrue(
            "The CPU wake lock should have been renewed at least once",
            shadowOf(wakeLock).getTimesHeld() >= 2
        )
        assertEquals(
            "The generation Wi-Fi lease should be renewed while generation is active",
            1,
            shadowOf(wifiManager).getActiveLockCount()
        )
    }

    private fun startGeneration(): Int =
        service.onStartCommand(
            Intent()
                .setAction(ACTION_START)
                .putExtra("generating", true),
            0,
            1
        )

    companion object {
        private const val ACTION_START = "com.localchat.app.ACTION_START_SESSION"
        private const val ACTION_STOP = "com.localchat.app.ACTION_STOP_SESSION"
        private const val ACTIVE_CHANNEL_ID = "lantern_active_session"
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LanternForegroundServiceTimeoutTest {
    private lateinit var controller: ServiceController<LanternForegroundService>
    private lateinit var service: LanternForegroundService

    @Before
    fun setUp() {
        controller = Robolectric.buildService(LanternForegroundService::class.java)
            .withIntent(Intent().setAction(ACTION_START))
            .create()
        service = controller.get()
        service.onStartCommand(
            Intent()
                .setAction(ACTION_START)
                .putExtra("generating", true),
            0,
            1
        )
    }

    @After
    fun tearDown() {
        controller.destroy()
    }

    @Test
    fun dataSyncTimeoutCancelsTheActiveCallAndStopsTheService() {
        val app = RuntimeEnvironment.getApplication() as LanternApplication
        val call = OkHttpClient().newCall(
            Request.Builder().url("http://127.0.0.1:1/").build()
        )
        app.setActiveStreamingCall(call)

        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        assertTrue(call.isCanceled())
        assertTrue(shadowOf(service).isStoppedBySelf)
        assertTrue(shadowOf(service).isForegroundStopped)
        assertFalse(requireNotNull(ShadowPowerManager.getLatestWakeLock()).isHeld)
    }

    @Test
    fun timeoutForAnUnrelatedServiceTypeDoesNotStopGeneration() {
        service.onTimeout(1, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)

        assertFalse(shadowOf(service).isStoppedBySelf)
        assertFalse(shadowOf(service).isForegroundStopped)
        assertTrue(requireNotNull(ShadowPowerManager.getLatestWakeLock()).isHeld)
    }

    companion object {
        private const val ACTION_START = "com.localchat.app.ACTION_START_SESSION"
    }
}


@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LanternForegroundServiceLowPowerStandbyTest {
    private lateinit var controller: ServiceController<LanternForegroundService>
    private lateinit var service: LanternForegroundService

    @After
    fun tearDown() {
        if (::controller.isInitialized) controller.destroy()
    }

    @Test
    fun lowPowerStandbyReleasesLocksAndScreenInteractivityRestoresThem() {
        startService(lowPowerStandbyExempt = false)

        val powerManager = service.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager
        assertTrue(shadowOf(service).isLastForegroundNotificationAttached)
        assertEquals(null, ShadowPowerManager.getLatestWakeLock())
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())

        shadowOf(powerManager).turnScreenOn(true)
        shadowOf(Looper.getMainLooper()).idle()

        val wakeLock = requireNotNull(ShadowPowerManager.getLatestWakeLock())
        assertTrue(wakeLock.isHeld)
        // Android 14+ skips the legacy HIGH_PERF lock, including after LPS is lifted.
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())

        shadowOf(powerManager).turnScreenOn(false)
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(wakeLock.isHeld)
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())
    }

    @Test
    fun appExemptionAllowsGenerationLocksDuringLowPowerStandby() {
        startService(lowPowerStandbyExempt = true)

        assertTrue(requireNotNull(ShadowPowerManager.getLatestWakeLock()).isHeld)
        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager
        // API 35 follows the explicit no-legacy-Wi-Fi-lock policy.
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())
    }

    @Test
    fun togglingLowPowerStandbyWhileScreenOffReleasesAndRestoresTheCpuWakeLock() {
        startService(lowPowerStandbyExempt = false)

        val app = RuntimeEnvironment.getApplication()
        val powerManager = service.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wifiManager = service.getSystemService(Context.WIFI_SERVICE) as WifiManager

        assertEquals(null, ShadowPowerManager.getLatestWakeLock())
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())

        shadowOf(powerManager).setLowPowerStandbyEnabled(false)
        app.sendBroadcast(Intent(PowerManager.ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()

        val wakeLock = requireNotNull(ShadowPowerManager.getLatestWakeLock())
        assertTrue(wakeLock.isHeld)

        shadowOf(powerManager).setLowPowerStandbyEnabled(true)
        app.sendBroadcast(Intent(PowerManager.ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED))
        shadowOf(Looper.getMainLooper()).idle()

        assertFalse(wakeLock.isHeld)
        assertEquals(0, shadowOf(wifiManager).getActiveLockCount())
    }

    private fun startService(lowPowerStandbyExempt: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        ShadowPowerManager.clearWakeLocks()
        val powerManager = app.getSystemService(Context.POWER_SERVICE) as PowerManager
        val shadow = shadowOf(powerManager)
        shadow.setLowPowerStandbySupported(true)
        shadow.setLowPowerStandbyEnabled(true)
        shadow.setExemptFromLowPowerStandby(lowPowerStandbyExempt)
        shadow.turnScreenOn(false)

        controller = Robolectric.buildService(LanternForegroundService::class.java)
            .withIntent(Intent().setAction(ACTION_START))
            .create()
        service = controller.get()
        service.onStartCommand(
            Intent().setAction(ACTION_START).putExtra("generating", true),
            0,
            1
        )
    }

    companion object {
        private const val ACTION_START = "com.localchat.app.ACTION_START_SESSION"
    }
}

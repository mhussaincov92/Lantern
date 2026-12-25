package com.localchat.app

import android.app.Notification
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LanternSpeechForegroundServiceLifecycleTest {
    private lateinit var controller: ServiceController<LanternSpeechForegroundService>
    private lateinit var service: LanternSpeechForegroundService
    private var destroyed = false

    @Before
    fun setUp() {
        controller = Robolectric.buildService(LanternSpeechForegroundService::class.java)
            .withIntent(Intent().setAction(ACTION_START))
            .create()
        service = controller.get()
    }

    @After
    fun tearDown() {
        if (!destroyed) controller.destroy()
    }

    @Test
    fun startPromotesMediaPlaybackAndCreatesAnOngoingSpeechNotification() {
        assertEquals(
            Service.START_NOT_STICKY,
            service.onStartCommand(Intent().setAction(ACTION_START), 0, 1)
        )

        val foreground = shadowOf(service)
        assertEquals(
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            service.foregroundServiceType
        )
        assertTrue(foreground.isLastForegroundNotificationAttached)

        val notification = requireNotNull(foreground.lastForegroundNotification)
        assertEquals(NOTIFICATION_ID, foreground.lastForegroundNotificationId)
        assertEquals(CHANNEL_ID, notification.channelId)
        assertTrue((notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0)
        assertTrue((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertEquals("Lantern", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(
            "Lantern is speaking…",
            notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        )

        val manager = service.getSystemService(NotificationManager::class.java)
        val channel = manager.getNotificationChannel(CHANNEL_ID)
        assertNotNull(channel)
        assertEquals(NotificationManager.IMPORTANCE_LOW, channel.importance)
        assertEquals("Shows when Lantern is speaking a response", channel.description)
    }

    @Test
    fun repeatedStartKeepsTheSameMediaPlaybackForegroundNotification() {
        service.onStartCommand(Intent().setAction(ACTION_START), 0, 1)
        val first = requireNotNull(shadowOf(service).lastForegroundNotification)

        service.onStartCommand(Intent().setAction(ACTION_START), 0, 2)

        val foreground = shadowOf(service)
        assertTrue(foreground.isLastForegroundNotificationAttached)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK, service.foregroundServiceType)
        assertEquals(NOTIFICATION_ID, foreground.lastForegroundNotificationId)
        assertEquals(CHANNEL_ID, foreground.lastForegroundNotification?.channelId)
        assertEquals(
            first.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
            foreground.lastForegroundNotification?.extras
                ?.getCharSequence(Notification.EXTRA_TEXT).toString()
        )
    }

    @Test
    fun stopActionRemovesTheSpeechForegroundNotification() {
        service.onStartCommand(Intent().setAction(ACTION_START), 0, 1)
        assertTrue(shadowOf(service).isLastForegroundNotificationAttached)

        assertEquals(
            Service.START_NOT_STICKY,
            service.onStartCommand(Intent().setAction(ACTION_STOP), 0, 2)
        )

        val foreground = shadowOf(service)
        assertTrue(foreground.isStoppedBySelf)
        assertEquals(2, foreground.stopSelfResultId)
        assertTrue(foreground.isForegroundStopped)
        assertTrue(foreground.notificationShouldRemoved)
        assertFalse(foreground.isLastForegroundNotificationAttached)
    }

    @Test
    fun destroyingAnActiveSpeechServiceRemovesItsForegroundNotification() {
        service.onStartCommand(Intent().setAction(ACTION_START), 0, 1)
        assertTrue(shadowOf(service).isLastForegroundNotificationAttached)

        controller.destroy()
        destroyed = true

        assertTrue(shadowOf(service).isForegroundStopped)
        assertTrue(shadowOf(service).notificationShouldRemoved)
        assertFalse(shadowOf(service).isLastForegroundNotificationAttached)
    }

    @Test
    fun syncStartsAndStopsTheServiceOnlyForSpeakingStateTransitions() {
        val app = RuntimeEnvironment.getApplication()
        val shadowApp = shadowOf(app)

        // Establish a known inactive state and drain any stop intent left by a
        // prior test execution before testing the active/inactive transitions.
        LanternSpeechForegroundService.sync(app, false)
        shadowApp.nextStartedService

        LanternSpeechForegroundService.sync(app, true)
        val start = shadowApp.nextStartedService
        assertNotNull(start)
        assertEquals(ACTION_START, start?.action)
        assertEquals(LanternSpeechForegroundService::class.java.name, start?.component?.className)

        LanternSpeechForegroundService.sync(app, true)
        val refresh = shadowApp.nextStartedService
        assertNotNull(refresh)
        assertEquals(ACTION_START, refresh?.action)

        LanternSpeechForegroundService.sync(app, false)
        val stop = shadowApp.nextStartedService
        assertNotNull(stop)
        assertEquals(ACTION_STOP, stop?.action)
        assertEquals(LanternSpeechForegroundService::class.java.name, stop?.component?.className)

        LanternSpeechForegroundService.sync(app, false)
        assertNull(shadowApp.nextStartedService)
    }

    companion object {
        private const val ACTION_START = "com.localchat.app.ACTION_START_SPEECH"
        private const val ACTION_STOP = "com.localchat.app.ACTION_STOP_SPEECH"
        private const val CHANNEL_ID = "lantern_speech_playback"
        private const val NOTIFICATION_ID = 4102
    }
}


@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26])
class LanternSpeechForegroundServiceLegacyApiTest {
    @Test
    fun api26UsesTheLegacyTwoArgumentForegroundPromotionPath() {
        val controller = Robolectric.buildService(LanternSpeechForegroundService::class.java)
            .withIntent(Intent().setAction(ACTION_START))
            .create()
        try {
            val service = controller.get()
            assertEquals(
                Service.START_NOT_STICKY,
                service.onStartCommand(Intent().setAction(ACTION_START), 0, 1)
            )

            val foreground = shadowOf(service)
            assertTrue(foreground.isLastForegroundNotificationAttached)
            assertEquals(NOTIFICATION_ID, foreground.lastForegroundNotificationId)

            val notification = requireNotNull(foreground.lastForegroundNotification)
            assertEquals(CHANNEL_ID, notification.channelId)
            assertTrue((notification.flags and Notification.FLAG_FOREGROUND_SERVICE) != 0)
            assertTrue((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0)

            val manager = service.getSystemService(NotificationManager::class.java)
            assertNotNull(manager.getNotificationChannel(CHANNEL_ID))

            service.onStartCommand(Intent().setAction(ACTION_STOP), 0, 2)
            assertTrue(shadowOf(service).isForegroundStopped)
            assertFalse(shadowOf(service).isLastForegroundNotificationAttached)
        } finally {
            controller.destroy()
        }
    }

    companion object {
        private const val ACTION_START = "com.localchat.app.ACTION_START_SPEECH"
        private const val ACTION_STOP = "com.localchat.app.ACTION_STOP_SPEECH"
        private const val CHANNEL_ID = "lantern_speech_playback"
        private const val NOTIFICATION_ID = 4102
    }
}

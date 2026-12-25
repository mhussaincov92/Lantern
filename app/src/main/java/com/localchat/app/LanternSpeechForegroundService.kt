package com.localchat.app

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat

internal fun speechForegroundServiceType(): Int =
    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK

/**
 * Keeps only real TTS playback represented by a mediaPlayback foreground
 * service. It is separate from dataSync so Android's data-sync quota timeout
 * cannot invalidate an ongoing spoken response.
 *
 * The TTS engine remains the audio producer; this service owns the playback
 * notification and lifecycle only. It does not keep CPU/Wi-Fi locks.
 */
class LanternSpeechForegroundService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            if (stopSelfResult(startId)) {
                stopForegroundCompat()
            }
            return START_NOT_STICKY
        }

        if (!promoteToForeground()) {
            lastActive = false
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForegroundCompat()
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Lantern speech playback",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Shows when Lantern is speaking a response"
                    setShowBadge(false)
                }
            )
        }
    }

    private fun promoteToForeground(): Boolean {
        return try {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                this,
                NOTIFICATION_ID,
                launchIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val icon = applicationInfo.icon.takeIf { it != 0 }
                ?: android.R.drawable.sym_def_app_icon
            val notification = Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Lantern")
                .setContentText("Lantern is speaking…")
                .setSmallIcon(icon)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setContentIntent(pendingIntent)
                .build()

            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    speechForegroundServiceType()
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (error: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && error is ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "Cannot start speech foreground service: ${error.message}")
            } else {
                Log.w(TAG, "Could not start speech foreground service: ${error.message}")
            }
            false
        }
    }

    private fun stopForegroundCompat() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
    }

    companion object {
        private const val TAG = "LanternSpeechService"
        private const val CHANNEL_ID = "lantern_speech_playback"
        private const val NOTIFICATION_ID = 4102
        private const val ACTION_START = "com.localchat.app.ACTION_START_SPEECH"
        private const val ACTION_STOP = "com.localchat.app.ACTION_STOP_SPEECH"

        @Volatile
        private var lastActive = false

        fun sync(context: Context, speaking: Boolean) {
            val appContext = context.applicationContext
            if (speaking) {
                // Start/update on every active-state transition. If Android
                // reclaimed the service while the Activity remained alive,
                // this call re-establishes the mediaPlayback notification.
                lastActive = true
                try {
                    ContextCompat.startForegroundService(
                        appContext,
                        Intent(appContext, LanternSpeechForegroundService::class.java)
                            .setAction(ACTION_START)
                    )
                } catch (error: Exception) {
                    lastActive = false
                    if (Build.VERSION.SDK_INT >= 31 && error is ForegroundServiceStartNotAllowedException) {
                        Log.w(TAG, "Speech foreground service start not allowed: ${error.message}")
                    } else {
                        Log.w(TAG, "Speech foreground service start failed: ${error.message}")
                    }
                }
            } else if (lastActive) {
                lastActive = false
                runCatching {
                    appContext.startService(
                        Intent(appContext, LanternSpeechForegroundService::class.java)
                            .setAction(ACTION_STOP)
                    )
                }.onFailure {
                    runCatching {
                        appContext.stopService(
                            Intent(appContext, LanternSpeechForegroundService::class.java)
                        )
                    }
                }
            }
        }
    }
}

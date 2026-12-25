package com.localchat.app

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Android 14/API 34 remaps HIGH_PERF to LOW_LATENCY. LOW_LATENCY is inactive
 * when the screen is off or Lantern is backgrounded, so acquiring it there
 * cannot protect a background stream. Use HIGH_PERF only where it still has
 * the documented screen-off behavior; on newer releases, don't acquire a
 * Wi-Fi lock that cannot provide the requested protection.
 */
@Suppress("DEPRECATION")
internal fun wifiLockModeForSdk(sdkInt: Int): Int? =
    if (sdkInt < 34) WifiManager.WIFI_MODE_FULL_HIGH_PERF else null

internal fun generationForegroundServiceType(): Int =
    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

class LanternForegroundService : Service() {
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var activeGenerating = false
    private var idleReceiverRegistered = false
    private val idleReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val powerRestricted = isDeviceIdle() || isLowPowerStandbyRestrictingApp(this@LanternForegroundService)
            if (powerRestricted) {
                Log.i(TAG, "Android power restrictions active; releasing Lantern CPU and Wi-Fi locks")
                releaseLocks()
            } else if (activeGenerating) {
                Log.i(TAG, "Android power restrictions lifted; restoring generation locks")
                acquireLocks(generating = true)
            }
        }
    }
    private val serviceHandler = Handler(Looper.getMainLooper())
    private val lockLeaseRefresh = Runnable {
        if (activeGenerating) {
            Log.i(TAG, "Refreshing active generation CPU and Wi-Fi lock leases")
            releaseLocks()
            acquireLocks(generating = true)
        } else {
            releaseLocks()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        runCatching {
            val powerStateFilter = IntentFilter(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED).apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    addAction(PowerManager.ACTION_LOW_POWER_STANDBY_ENABLED_CHANGED)
                }
            }
            ContextCompat.registerReceiver(
                this,
                idleReceiver,
                powerStateFilter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            idleReceiverRegistered = true
        }.onFailure {
            Log.w(TAG, "Could not register Doze state receiver: ${it.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START
        if (action == ACTION_STOP) {
            // Only tear down the active session if this is still the latest start request.
            // A newer ACTION_START must retain its foreground notification and locks.
            if (stopSelfResult(startId)) {
                activeGenerating = false
                releaseLocks()
                stopForegroundCompat()
            }
            return START_NOT_STICKY
        }
        val generating = intent?.getBooleanExtra(EXTRA_GENERATING, true) ?: true
        activeGenerating = generating
        val text = intent?.getStringExtra(EXTRA_STATUS) ?: "Lantern is generating a response…"
        if (!generating || !promoteToForeground(text)) {
            activeGenerating = false
            releaseLocks()
            stopSelf(startId)
            return START_NOT_STICKY
        }
        acquireLocks(generating)
        return START_NOT_STICKY
    }

    /**
     * Android 15+ removes the timed-out service's foreground status before
     * calling this callback. Cancel generation and stop this dataSync service
     * immediately. Speech uses a separate mediaPlayback service, so it is not
     * tied to this dataSync timeout.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        if (Build.VERSION.SDK_INT >= 35) {
            super.onTimeout(startId, fgsType)
        }
        if ((fgsType and ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) == 0) return

        Log.w(TAG, "dataSync foreground-service time limit reached; cancelling active generation")
        activeGenerating = false
        (application as? LanternApplication)?.cancelActiveStreamingCall()
        releaseLocks()
        stopForegroundCompat()
        stopSelf()
    }

    override fun onDestroy() {
        activeGenerating = false
        if (idleReceiverRegistered) {
            runCatching { unregisterReceiver(idleReceiver) }
            idleReceiverRegistered = false
        }
        releaseLocks()
        stopForegroundCompat()
        super.onDestroy()
    }

    private fun isDeviceIdle(): Boolean =
        (getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isDeviceIdleMode == true

    private fun ensureNotificationChannel() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Lantern active session",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows while Lantern is generating a model response"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val iconRes = applicationInfo.icon.takeIf { it != 0 } ?: android.R.drawable.sym_def_app_icon
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Lantern")
            .setContentText(statusText)
            .setSmallIcon(iconRes)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }

    private fun promoteToForeground(statusText: String): Boolean {
        return try {
            val notification = buildNotification(statusText)
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    generationForegroundServiceType()
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                Log.w(TAG, "Foreground service start not allowed: ${e.message}")
            } else {
                Log.w(TAG, "Failed to enter foreground: ${e.message}")
            }
            false
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireLocks(generating: Boolean) {
        serviceHandler.removeCallbacks(lockLeaseRefresh)
        if (!RuntimePowerPolicy.shouldHoldGenerationLocks(
                generating,
                isDeviceIdle(),
                isLowPowerStandbyRestrictingApp(this)
            )
        ) {
            releaseLocks()
            return
        }

        runCatching {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "Lantern::ActiveSessionLock"
                ).apply {
                    setReferenceCounted(false)
                }
            }
            if (wakeLock?.isHeld != true) {
                wakeLock?.acquire(MAX_LOCK_DURATION_MS)
            }
        }.onFailure {
            Log.w(TAG, "Could not acquire generation CPU wake lock: ${it.message}")
        }

        acquireWifiLockIfSupported()

        // Android automatically expires timed wake locks. Refresh both leases
        // before the six-hour safety limit while this generation remains active.
        // The same refresh is used for Wi-Fi because WifiLock has no timed acquire.
        if (activeGenerating && !isDeviceIdle() && !isLowPowerStandbyRestrictingApp(this)) {
            serviceHandler.postDelayed(lockLeaseRefresh, LOCK_LEASE_REFRESH_INTERVAL_MS)
        }
    }

    @Suppress("DEPRECATION")
    private fun acquireWifiLockIfSupported() {
        if (!activeGenerating || isDeviceIdle() || isLowPowerStandbyRestrictingApp(this)) return
        val mode = wifiLockModeForSdk(Build.VERSION.SDK_INT) ?: return
        runCatching {
            if (wifiLock == null) {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                wifiLock = wm.createWifiLock(mode, "Lantern::ActiveWifiLock").apply {
                    setReferenceCounted(false)
                }
            }
            if (wifiLock?.isHeld != true) {
                wifiLock?.acquire()
            }
        }.onFailure {
            Log.w(TAG, "Could not acquire generation Wi-Fi lock: ${it.message}")
        }
    }

    private fun releaseLocks() {
        serviceHandler.removeCallbacks(lockLeaseRefresh)
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
    }

    companion object {
        private const val TAG = "LanternForegroundSvc"
        private const val CHANNEL_ID = "lantern_active_session"
        private const val NOTIFICATION_ID = 4101
        // A broken callback/state path must not hold CPU or Wi-Fi awake forever.
        private const val MAX_LOCK_DURATION_MS = 6L * 60L * 60L * 1000L
        // Renew with a 30-minute safety margin before the timed wake-lock lease expires.
        private const val LOCK_LEASE_REFRESH_INTERVAL_MS = 5L * 60L * 60L * 1000L + 30L * 60L * 1000L
        private const val ACTION_START = "com.localchat.app.ACTION_START_SESSION"
        private const val ACTION_STOP = "com.localchat.app.ACTION_STOP_SESSION"
        private const val EXTRA_STATUS = "status"
        private const val EXTRA_GENERATING = "generating"

        @Volatile
        private var lastGenerating = false

        fun sync(context: Context, generating: Boolean, speaking: Boolean) {
            val appCtx = context.applicationContext

            if (generating) {
                lastGenerating = true
                val intent = Intent(appCtx, LanternForegroundService::class.java)
                    .setAction(ACTION_START)
                    .putExtra(EXTRA_STATUS, "Lantern is generating a response…")
                    .putExtra(EXTRA_GENERATING, true)
                try {
                    ContextCompat.startForegroundService(appCtx, intent)
                } catch (e: Exception) {
                    if (Build.VERSION.SDK_INT >= 31 && e is ForegroundServiceStartNotAllowedException) {
                        Log.w(TAG, "Cannot start generation foreground service: ${e.message}")
                    } else {
                        Log.w(TAG, "Error starting generation foreground service: ${e.message}")
                    }
                }
            } else if (lastGenerating) {
                lastGenerating = false
                runCatching {
                    appCtx.startService(
                        Intent(appCtx, LanternForegroundService::class.java).setAction(ACTION_STOP)
                    )
                }.onFailure {
                    runCatching { appCtx.stopService(Intent(appCtx, LanternForegroundService::class.java)) }
                }
            }

            // Audio playback owns a separate mediaPlayback service. A dataSync
            // timeout can stop generation without tearing down active TTS.
            LanternSpeechForegroundService.sync(appCtx, speaking)
        }
    }
}

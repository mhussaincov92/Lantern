package com.localchat.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume

/**
 * Best-effort LM Studio DNS-SD discovery.
 *
 * This is an accelerator, not the source of truth: the caller must still probe
 * the returned URL and retain subnet/manual discovery as fallbacks.
 */
internal object LanMdnsDiscovery {
    /**
     * Android 12 and earlier, plus Android 13 before T extension 7, require
     * applications to hold a multicast lock to reliably receive mDNS packets.
     */
    internal fun requiresMulticastLock(sdkInt: Int, tiramisuExtensionVersion: Int): Boolean =
        sdkInt < 33 || (sdkInt == 33 && tiramisuExtensionVersion < 7)

    private fun shouldAcquireMulticastLock(): Boolean {
        val sdkInt = Build.VERSION.SDK_INT
        val tiramisuExtensionVersion = if (sdkInt == 33) {
            SdkExtensions.getExtensionVersion(Build.VERSION_CODES.TIRAMISU)
        } else {
            0
        }
        return requiresMulticastLock(sdkInt, tiramisuExtensionVersion)
    }

    private val serviceTypes = listOf(
        "_lmstudio._tcp.",
        "_lmstudio-server._tcp."
    )

    internal fun serviceUrl(hostAddress: String, port: Int): String? {
        val host = hostAddress.trim().removePrefix("[").removeSuffix("]")
        if (host.isBlank() || port !in 1..65535) return null
        val formattedHost = if (host.contains(':')) "[$host]" else host
        return "http://$formattedHost:$port/v1"
    }

    suspend fun discoverLmStudio(
        context: Context,
        timeoutMs: Long = 1800L
    ): List<String> = withContext(Dispatchers.Main.immediate) {
        val manager = context.getSystemService(NsdManager::class.java)
            ?: return@withContext emptyList()

        suspendCancellableCoroutine { continuation ->
            val found = linkedSetOf<String>()
            val listeners = mutableListOf<NsdManager.DiscoveryListener>()
            val handler = Handler(Looper.getMainLooper())
            var finished = false

            val multicastLock = if (shouldAcquireMulticastLock()) {
                runCatching {
                    val wifiManager = context.applicationContext
                        .getSystemService(Context.WIFI_SERVICE) as WifiManager
                    wifiManager.createMulticastLock("Lantern::MdnsDiscovery").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }.onFailure {
                    android.util.Log.w(
                        "LanternNetwork",
                        "Could not acquire the mDNS multicast lock; discovery may be incomplete: ${it.message}"
                    )
                }.getOrNull()
            } else {
                null
            }

            fun releaseMulticastLock() {
                runCatching {
                    if (multicastLock?.isHeld == true) multicastLock.release()
                }
            }

            fun stopAll() {
                listeners.forEach { listener ->
                    runCatching { manager.stopServiceDiscovery(listener) }
                }
            }

            fun finish() {
                if (finished) return
                finished = true
                handler.removeCallbacksAndMessages(null)
                stopAll()
                releaseMulticastLock()
                if (continuation.isActive) continuation.resume(found.toList())
            }

            val timeout = Runnable { finish() }
            handler.postDelayed(timeout, timeoutMs.coerceAtLeast(250L))

            continuation.invokeOnCancellation {
                // NsdManager discovery operations are driven on the main
                // looper. Marshal cancellation cleanup there as well so finish
                // and cancellation cannot race to stop listeners/release locks.
                handler.post {
                    if (!finished) {
                        finished = true
                        handler.removeCallbacks(timeout)
                        stopAll()
                        releaseMulticastLock()
                    }
                }
            }

            serviceTypes.forEach { serviceType ->
                val listener = object : NsdManager.DiscoveryListener {
                    override fun onDiscoveryStarted(type: String) = Unit

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        // Resolve host addresses asynchronously. A discovered
                        // service is not trusted until Lantern probes its API.
                        runCatching {
                            manager.resolveService(
                                serviceInfo,
                                object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(
                                        service: NsdServiceInfo,
                                        errorCode: Int
                                    ) = Unit

                                    override fun onServiceResolved(service: NsdServiceInfo) {
                                        val address = service.host?.hostAddress ?: return
                                        serviceUrl(address, service.port)?.let(found::add)
                                    }
                                }
                            )
                        }
                    }

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
                    override fun onDiscoveryStopped(type: String) = Unit

                    override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                        runCatching { manager.stopServiceDiscovery(this) }
                    }

                    override fun onStopDiscoveryFailed(type: String, errorCode: Int) {
                        runCatching { manager.stopServiceDiscovery(this) }
                    }
                }
                listeners += listener
                runCatching {
                    manager.discoverServices(
                        serviceType,
                        NsdManager.PROTOCOL_DNS_SD,
                        listener
                    )
                }.onFailure {
                    android.util.Log.d(
                        "LanternNetwork",
                        "mDNS discovery unavailable for $serviceType: ${it.message}"
                    )
                }
            }
        }
    }
}

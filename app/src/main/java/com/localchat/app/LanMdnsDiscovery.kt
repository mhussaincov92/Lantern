package com.localchat.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import java.net.InetAddress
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

    internal fun serviceUrl(hostAddress: String, port: Int): String? =
        serviceUrl(listOf(hostAddress), port)

    /**
     * Selects a usable literal address from an mDNS response. OkHttp 4.12
     * does not preserve IPv6 zone identifiers, so scoped and link-local IPv6
     * addresses are skipped. Prefer IPv4 when the service publishes one.
     * The result is the server root; callers append API-specific paths.
     */
    internal fun serviceUrl(hostAddresses: List<String>, port: Int): String? {
        if (port !in 1..65535) return null
        val candidates = hostAddresses.mapNotNull { rawAddress ->
            val host = rawAddress.trim().removePrefix("[").removeSuffix("]")
            if (host.isBlank() || '%' in host) return@mapNotNull null

            if (host.contains(':')) {
                val address = runCatching { InetAddress.getByName(host) }.getOrNull()
                    ?: return@mapNotNull null
                if (address.address.size != 16 || address.isLinkLocalAddress) {
                    return@mapNotNull null
                }
                "http://[$host]:$port"
            } else {
                if (!isCanonicalIpv4Literal(host)) return@mapNotNull null
                "http://$host:$port"
            }
        }
        return candidates.firstOrNull { "://[" !in it } ?: candidates.firstOrNull()
    }

    private fun isCanonicalIpv4Literal(host: String): Boolean {
        val octets = host.split('.')
        return octets.size == 4 && octets.all { label ->
            label.isNotEmpty() &&
                (label == "0" || !label.startsWith('0')) &&
                label.all(Char::isDigit) &&
                label.toIntOrNull()?.let { it in 0..255 } == true
        }
    }

    suspend fun discoverLmStudio(
        context: Context,
        timeoutMs: Long = 1800L
    ): List<String> = withContext(Dispatchers.Main.immediate) {
        val manager = context.getSystemService(NsdManager::class.java)
        if (manager == null) {
            android.util.Log.w("LanternDiscovery", "mDNS unavailable: Android returned no NsdManager")
            return@withContext emptyList()
        }
        android.util.Log.i(
            "LanternDiscovery",
            "mDNS scan started serviceTypes=${serviceTypes.joinToString(",")} timeoutMs=$timeoutMs sdk=${Build.VERSION.SDK_INT}"
        )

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
                android.util.Log.i(
                    "LanternDiscovery",
                    "mDNS scan finished resolvedCandidates=${found.size} candidates=${found.joinToString(",")}"
                )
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
                    override fun onDiscoveryStarted(type: String) {
                        android.util.Log.i("LanternDiscovery", "mDNS discovery started type=$type")
                    }

                    override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                        android.util.Log.i(
                            "LanternDiscovery",
                            "mDNS service found type=${serviceInfo.serviceType} name=${serviceInfo.serviceName}"
                        )
                        // Resolve host addresses asynchronously. A discovered
                        // service is not trusted until Lantern probes its API.
                        runCatching {
                            manager.resolveService(
                                serviceInfo,
                                object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(
                                        service: NsdServiceInfo,
                                        errorCode: Int
                                    ) {
                                        android.util.Log.w(
                                            "LanternDiscovery",
                                            "mDNS resolve failed name=${service.serviceName} errorCode=$errorCode"
                                        )
                                    }

                                    override fun onServiceResolved(service: NsdServiceInfo) {
                                        val addresses = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                            service.hostAddresses.mapNotNull { it.hostAddress }
                                        } else {
                                            listOfNotNull(service.host?.hostAddress)
                                        }
                                        val candidate = serviceUrl(addresses, service.port)
                                        android.util.Log.i(
                                            "LanternDiscovery",
                                            "mDNS service resolved name=${service.serviceName} port=${service.port} addressCount=${addresses.size} usable=${candidate != null}"
                                        )
                                        if (candidate != null && found.add(candidate)) {
                                            android.util.Log.i("LanternDiscovery", "mDNS candidate accepted host=${candidate.substringBeforeLast(':')}")
                                        }
                                    }
                                }
                            )
                        }
                    }

                    override fun onServiceLost(serviceInfo: NsdServiceInfo) {
                        android.util.Log.i(
                            "LanternDiscovery",
                            "mDNS service lost type=${serviceInfo.serviceType} name=${serviceInfo.serviceName}"
                        )
                    }

                    override fun onDiscoveryStopped(type: String) {
                        android.util.Log.i("LanternDiscovery", "mDNS discovery stopped type=$type")
                    }

                    override fun onStartDiscoveryFailed(type: String, errorCode: Int) {
                        android.util.Log.e(
                            "LanternDiscovery",
                            "mDNS discovery start failed type=$type errorCode=$errorCode"
                        )
                        runCatching { manager.stopServiceDiscovery(this) }
                    }

                    override fun onStopDiscoveryFailed(type: String, errorCode: Int) {
                        android.util.Log.e(
                            "LanternDiscovery",
                            "mDNS discovery stop failed type=$type errorCode=$errorCode"
                        )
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
                    android.util.Log.e(
                        "LanternDiscovery",
                        "mDNS discoverServices threw for type=$serviceType: ${it.message}",
                        it
                    )
                }
            }
        }
    }
}

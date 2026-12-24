package com.localchat.app

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Best-effort LM Studio DNS-SD discovery.
 *
 * This is an accelerator, not the source of truth: the caller must still probe
 * the returned URL and retain subnet/manual discovery as fallbacks.
 */
internal object LanMdnsDiscovery {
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
                if (continuation.isActive) continuation.resume(found.toList())
            }

            val timeout = Runnable { finish() }
            handler.postDelayed(timeout, timeoutMs.coerceAtLeast(250L))

            continuation.invokeOnCancellation {
                handler.removeCallbacks(timeout)
                stopAll()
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

package com.localchat.app

import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * Validates and canonicalizes user-configured inference server base URLs.
 * Returns an empty string for invalid input; callers must fail closed.
 */
internal object ServerUrlValidator {
    /**
     * Prevent bearer credentials from being sent over cleartext HTTP to a
     * public host. HTTP remains available for local inference servers, but
     * callers should warn that private-LAN traffic is still unencrypted.
     */
    fun isSafeConnectionTransport(rawBase: String): Boolean {
        val normalized = normalize(rawBase)
        if (normalized.isBlank()) return false
        val uri = URI(normalized)
        return uri.scheme.equals("https", ignoreCase = true) ||
            isPrivateOrLocalHost(uri.host.orEmpty())
    }

    fun requireSafeConnectionTransport(rawBase: String) {
        require(isSafeConnectionTransport(rawBase)) {
            "Lantern refused this public HTTP connection because prompts and attachments would be unencrypted. Switch the server to HTTPS, or use a private LAN address."
        }
    }

    fun requireSafeBearerTransport(rawBase: String, bearerKey: String) {
        if (bearerKey.isBlank()) return
        requireSafeConnectionTransport(rawBase)
    }

    internal fun isPrivateOrLocalHost(rawHost: String): Boolean {
        val host = rawHost.trim().removePrefix("[").removeSuffix("]").lowercase(Locale.ROOT)
        if (host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".local") || host.endsWith(".home.arpa")
        ) return true

        // Single-label names are commonly supplied by local DNS or mDNS
        // search domains. Do not treat legacy numeric IPv4 encodings as local
        // hostnames: 2130706433 and 0x7f000001 can represent public/loopback
        // addresses without containing dots.
        if (!host.contains('.') && !host.contains(':')) {
            val decimalAddress = host.all(Char::isDigit)
            val hexAddress = host.startsWith("0x") &&
                host.length > 2 && host.drop(2).all { it in '0'..'9' || it in 'a'..'f' }
            return host.isNotBlank() && !decimalAddress && !hexAddress
        }

        val labels = host.split('.')
        // Parse only an exact IPv4 literal. Do not discard non-numeric DNS
        // labels: 192.168.1.5.attacker.example is a public hostname, not LAN.
        if (labels.size == 4 && labels.all { label ->
                label.isNotEmpty() && label.all(Char::isDigit) &&
                    label.toIntOrNull()?.let { it in 0..255 } == true
            }
        ) {
            val octets = labels.map { it.toInt() }
            val first = octets[0]
            val second = octets[1]
            return first == 10 ||
                first == 127 ||
                (first == 169 && second == 254) ||
                (first == 172 && second in 16..31) ||
                (first == 192 && second == 168)
        }

        // Resolve only IPv6 literals. Never perform DNS resolution here.
        if (!host.contains(':')) return false
        val address = runCatching { InetAddress.getByName(host) }.getOrNull() ?: return false
        val bytes = address.address
        val uniqueLocalIpv6 = bytes.isNotEmpty() && (bytes[0].toInt() and 0xfe) == 0xfc
        return address.isAnyLocalAddress || address.isLoopbackAddress ||
            address.isLinkLocalAddress || address.isSiteLocalAddress || uniqueLocalIpv6
    }

    fun normalize(raw: String): String {
        val trimmed = raw.trim().trimEnd('/')
        if (trimmed.isBlank()) return ""
        val withScheme = if ("://" in trimmed) trimmed else "http://$trimmed"
        return runCatching {
            val uri = URI(withScheme)
            val scheme = (uri.scheme ?: "").lowercase(Locale.ROOT)
            val host = (uri.host ?: "").lowercase(Locale.ROOT)
            require(scheme == "http" || scheme == "https")
            require(host.isNotBlank())
            require(uri.rawUserInfo == null && uri.rawQuery == null && uri.rawFragment == null)
            require(uri.port == -1 || uri.port in 1..65535)
            buildString {
                append(scheme).append("://").append(host)
                if (uri.port != -1) append(":").append(uri.port)
                val path = uri.rawPath?.trimEnd('/').orEmpty()
                if (path.isNotBlank()) append(path)
            }
        }.getOrDefault("")
    }
}

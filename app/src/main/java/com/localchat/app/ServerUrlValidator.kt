package com.localchat.app

import java.net.URI
import java.util.Locale

/**
 * Validates and canonicalizes user-configured inference server base URLs.
 * Returns an empty string for invalid input; callers must fail closed.
 */
internal object ServerUrlValidator {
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

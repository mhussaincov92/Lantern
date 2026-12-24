package com.localchat.app

/**
 * Resolves an API credential only from the exact endpoint it belongs to.
 *
 * A current active key may be reused for the same normalized server URL.
 * Otherwise, a saved profile must match the target URL exactly. A newly
 * discovered host, DHCP/IP change, or same-port listener receives no key.
 */
internal object ServerCredentialPolicy {
    fun resolve(
        targetUrl: String,
        activeUrl: String,
        activeKey: String,
        savedProfiles: List<Pair<String, String>>
    ): String {
        val target = ServerUrlValidator.normalize(targetUrl)
        if (target.isBlank()) return ""

        val savedKey = savedProfiles.firstOrNull { (base, _) ->
            ServerUrlValidator.normalize(base) == target
        }?.second.orEmpty()
        if (savedKey.isNotBlank()) return savedKey

        return if (ServerUrlValidator.normalize(activeUrl) == target) activeKey else ""
    }
}

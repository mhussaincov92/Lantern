package com.localchat.app

/**
 * Controls whether Lantern has an endpoint that it is allowed to contact at
 * startup. A missing server is a normal first-run state, not an invitation to
 * guess an address.
 */
internal object ServerStartupPolicy {
    const val LEGACY_DEFAULT_SERVER_URL = "http://192.168.1.1:11434"

    fun initialServerUrl(
        storedUrl: String?,
        explicitlyConfigured: Boolean,
        savedServerUrls: Collection<String>
    ): String {
        val normalized = ServerUrlValidator.normalize(storedUrl.orEmpty())
        if (normalized.isBlank() || !ServerUrlValidator.isSafeConnectionTransport(normalized)) return ""

        val hasMatchingSavedServer = savedServerUrls.any {
            ServerUrlValidator.normalize(it) == normalized
        }
        if (
            normalized == LEGACY_DEFAULT_SERVER_URL &&
            !explicitlyConfigured &&
            !hasMatchingSavedServer
        ) {
            return ""
        }
        return normalized
    }

    fun shouldAutoConnect(serverUrl: String): Boolean =
        ServerUrlValidator.isSafeConnectionTransport(serverUrl)

    fun shouldClearPersistedUrl(
        storedUrl: String?,
        explicitlyConfigured: Boolean,
        savedServerUrls: Collection<String>
    ): Boolean {
        val raw = storedUrl.orEmpty()
        return raw.isNotBlank() &&
            initialServerUrl(raw, explicitlyConfigured, savedServerUrls).isBlank()
    }
}

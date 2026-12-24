package com.localchat.app

/**
 * The endpoint answered, but the configured client credential was rejected.
 * This is an authentication/configuration problem, not a network outage.
 */
internal class ProviderAuthenticationException(
    val statusCode: Int,
    details: String
) : IllegalStateException(
    "The server responded with HTTP $statusCode and rejected the configured API key. $details"
)

package com.localchat.app

/**
 * The endpoint answered, but the configured client credential was rejected.
 * This is an authentication/configuration problem, not a network outage.
 */
internal class ProviderAuthenticationException(
    statusCode: Int,
    details: String
) : ProviderHttpException(
    statusCode,
    "The provider rejected the configured API key. $details"
) {
    init {
        require(statusCode == 401 || statusCode == 403) {
            "Authentication failures must use HTTP 401 or 403"
        }
    }
}

package com.localchat.app

/**
 * HTTP liveness is about whether the endpoint answered, not whether the API
 * operation succeeded. Authentication, rate-limit, loading and route errors
 * are surfaced separately by model discovery or chat.
 */
internal object EndpointReachabilityPolicy {
    fun hasHttpResponse(statusCode: Int): Boolean = statusCode in 100..599
}

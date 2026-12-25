package com.localchat.app

/**
 * HTTP liveness is about whether the endpoint answered, not whether the API
 * operation succeeded. Authentication, rate-limit, loading and route errors
 * are surfaced separately by model discovery or chat.
 */
internal object EndpointReachabilityPolicy {
    fun hasHttpResponse(statusCode: Int): Boolean = statusCode in 100..599

    /**
     * An endpoint may have failed its first model catalogue request, so its
     * protocol metadata can legitimately be blank. In that case, use the
     * generic OpenAI-compatible catalogue route as a liveness probe; any HTTP
     * response proves the host answered, and full discovery will fingerprint it.
     */
    fun livenessPath(serverType: String, apiProtocol: String): String = when {
        serverType == "koboldcpp" -> "/api/extra/version"
        serverType == "lantern_kb" || serverType == "llama_cpp" -> "/health"
        serverType == "ollama" || apiProtocol == "ollama" -> "/api/tags"
        serverType == "lm_studio" -> "/api/v1/models"
        else -> "/v1/models"
    }
}

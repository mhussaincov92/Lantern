package com.localchat.app

import org.json.JSONObject

internal data class LmStudioModelMetadata(
    val id: String,
    val displayName: String,
    val loaded: Boolean,
    val type: String,
    val capabilitySummary: String,
    val supportsModelManagement: Boolean
)

internal data class OpenAiModelMetadata(
    val id: String,
    val loaded: Boolean,
    val capabilitySummary: String
)

internal data class OpenAiModelCatalog(
    val models: List<OpenAiModelMetadata>,
    val hasAvailabilityMetadata: Boolean
)

internal data class KoboldCppDiagnostics(
    val version: String?,
    val features: List<String>,
    val contextTokens: Int?,
    val visionInput: Boolean?,
    val audioInput: Boolean?,
    val queueLength: Int?,
    val lastTokensPerSecond: Double?
)

internal data class LanternKbHealth(
    val readiness: String,
    val cacheReady: Boolean,
    val cacheGeneration: Long?,
    val cacheModel: String?,
    val configuredEmbeddingModel: String?,
    val embeddingProvider: String?,
    val embeddingStorageIdentity: String?
)

/**
 * Parses product metadata without assuming that an OpenAI-compatible endpoint
 * implies identical model capabilities or server-specific routes.
 */
internal object ServerMetadataParser {
    fun parseKoboldCppDiagnostics(
        versionPayload: JSONObject?,
        props: JSONObject?,
        contextPayload: JSONObject?,
        performance: JSONObject?
    ): KoboldCppDiagnostics {
        val features = buildList {
            val array = versionPayload?.optJSONArray("features")
            if (array != null) {
                for (index in 0 until array.length()) {
                    array.optString(index).takeIf { it.isNotBlank() && it != "null" }?.let(::add)
                }
            } else {
                listOf("llm", "vision", "audio", "transcribe", "tts", "embeddings", "jinja", "mcp")
                    .filter { versionPayload?.optBoolean(it, false) == true }
                    .forEach(::add)
            }
        }.distinct()

        val modalities = props?.optJSONObject("modalities")
        val context = contextPayload?.let { payload ->
            sequenceOf("value", "context_length", "n_ctx", "max_context_length")
                .mapNotNull { key -> payload.optInt(key, 0).takeIf { it > 0 } }
                .firstOrNull()
        } ?: props?.optInt("n_ctx", 0)?.takeIf { it > 0 }

        val queue = performance?.let { payload ->
            sequenceOf("queue", "queue_length", "queue_size", "queued")
                .mapNotNull { key -> payload.optInt(key, -1).takeIf { it >= 0 } }
                .firstOrNull()
        }
        val speed = performance?.let { payload ->
            sequenceOf("tokens_per_second", "tokens_per_sec", "gen_tps", "speed")
                .mapNotNull { key -> payload.optDouble(key, Double.NaN).takeIf { it.isFinite() && it >= 0 } }
                .firstOrNull()
        }

        return KoboldCppDiagnostics(
            version = versionPayload?.optString("version")?.takeIf { it.isNotBlank() && it != "null" },
            features = features,
            contextTokens = context,
            visionInput = modalities?.optBoolean("vision"),
            audioInput = modalities?.optBoolean("audio"),
            queueLength = queue,
            lastTokensPerSecond = speed
        )
    }

    fun parseOpenAiModelCatalog(payload: JSONObject, arrayKey: String = "data"): OpenAiModelCatalog? {
        val rows = payload.optJSONArray(arrayKey) ?: return null
        val hasMetadata = (0 until rows.length()).any { index ->
            rows.optJSONObject(index)?.let { model ->
                listOf("cached", "loaded", "downloaded", "is_loaded", "is_downloaded")
                    .any(model::has)
            } == true
        }
        val models = buildList {
            for (index in 0 until rows.length()) {
                val model = rows.optJSONObject(index) ?: continue
                val id = model.optString("name").takeIf { it.isNotBlank() && it != "null" }
                    ?: model.optString("id").takeIf { it.isNotBlank() && it != "null" }
                    ?: continue
                val loaded = model.optBoolean("cached", false) ||
                    model.optBoolean("loaded", false) ||
                    model.optBoolean("downloaded", false) ||
                    model.optBoolean("is_loaded", false) ||
                    model.optBoolean("is_downloaded", false)
                add(
                    OpenAiModelMetadata(
                        id = id,
                        loaded = loaded,
                        capabilitySummary = llamaCppCapabilitySummary(model).orEmpty()
                    )
                )
            }
        }
        return OpenAiModelCatalog(models, hasMetadata)
    }

    fun parseLmStudioModels(payload: JSONObject): List<LmStudioModelMetadata>? {
        val v1Models = payload.optJSONArray("models")
        val v0Models = payload.optJSONArray("data")
        val models = v1Models ?: v0Models ?: return null
        val isV1 = v1Models != null

        return buildList {
            for (index in 0 until models.length()) {
                val item = models.optJSONObject(index) ?: continue
                val type = item.optString("type").lowercase()
                val isChatModel = if (isV1) type == "llm" else type == "llm" || type == "vlm"
                if (!isChatModel) continue

                val id = (if (isV1) item.optString("key") else item.optString("id"))
                    .takeIf { it.isNotBlank() && it != "null" } ?: continue
                val displayName = if (isV1) {
                    item.optString("display_name").takeIf { it.isNotBlank() && it != "null" } ?: id
                } else {
                    id
                }
                val loaded = if (isV1) {
                    (item.optJSONArray("loaded_instances")?.length() ?: 0) > 0
                } else {
                    item.optString("state").equals("loaded", ignoreCase = true) ||
                        item.optString("state").equals("loading", ignoreCase = true)
                }
                val capabilitySummary = buildList {
                    val context = if (isV1) {
                        item.optInt("max_context_length", 0)
                    } else {
                        item.optInt("max_context_length", 0)
                    }
                    if (context > 0) add("Maximum context $context tokens")

                    if (isV1) {
                        val capabilities = item.optJSONObject("capabilities")
                        if (capabilities?.optBoolean("vision", false) == true) add("Image input")
                        if (capabilities?.optBoolean("trained_for_tool_use", false) == true) add("Tool use")
                        val reasoning = capabilities?.optJSONObject("reasoning")
                        val options = reasoning?.optJSONArray("allowed_options")
                        if (options != null && options.length() > 0) {
                            val values = (0 until options.length())
                                .mapNotNull { options.optString(it).takeIf(String::isNotBlank) }
                            if (values.isNotEmpty()) add("Reasoning: ${values.joinToString(", ")}")
                        }
                    } else if (type == "vlm") {
                        add("Image input")
                    }
                }.joinToString(" · ")

                add(
                    LmStudioModelMetadata(
                        id = id,
                        displayName = displayName,
                        loaded = loaded,
                        type = type,
                        capabilitySummary = capabilitySummary,
                        supportsModelManagement = isV1
                    )
                )
            }
        }
    }

    /** Returns a capability summary only when llama.cpp's documented architecture shape exists. */
    fun llamaCppCapabilitySummary(model: JSONObject): String? {
        val architecture = model.optJSONObject("architecture") ?: return null
        val inputs = readStringArray(architecture.optJSONArray("input_modalities"))
        val outputs = readStringArray(architecture.optJSONArray("output_modalities"))
        if (inputs.isEmpty() && outputs.isEmpty()) return null

        val details = mutableListOf<String>()
        if (inputs.isNotEmpty()) details += "Input: ${inputs.joinToString(", ")}"
        if (outputs.isNotEmpty()) details += "Output: ${outputs.joinToString(", ")}"
        val meta = model.optJSONObject("meta")
        val context = meta?.optInt("n_ctx_train", 0)?.takeIf { it > 0 }
            ?: meta?.optInt("n_ctx", 0)?.takeIf { it > 0 }
        if (context != null) details += "Training context $context tokens"
        return details.joinToString(" · ")
    }

    /**
     * LanternKB's health route is deliberately identified by its cache-generation
     * fields, not by generic health fields shared by unrelated services.
     */
    fun parseLanternKbHealth(payload: JSONObject): LanternKbHealth? {
        if (payload.optString("status") != "ok") return null
        val fingerprintFields = listOf(
            "cache_ready",
            "cache_generation",
            "cache_model",
            "configured_embed_model",
            "cached_rows"
        )
        if (fingerprintFields.any { !payload.has(it) }) return null

        val generation = payload.opt("cache_generation")
            .let { value -> (value as? Number)?.toLong() }
        return LanternKbHealth(
            readiness = payload.optString("readiness", "unknown"),
            cacheReady = payload.optBoolean("cache_ready", false),
            cacheGeneration = generation,
            cacheModel = payload.optString("cache_model").takeIf { it.isNotBlank() && it != "null" },
            configuredEmbeddingModel = payload.optString("configured_embed_model")
                .takeIf { it.isNotBlank() && it != "null" },
            embeddingProvider = payload.optString("embedding_provider")
                .takeIf { it.isNotBlank() && it != "null" },
            embeddingStorageIdentity = payload.optString("embedding_storage_identity")
                .takeIf { it.isNotBlank() && it != "null" }
        )
    }

    private fun readStringArray(values: org.json.JSONArray?): List<String> {
        if (values == null) return emptyList()
        return (0 until values.length()).mapNotNull { index ->
            values.optString(index).takeIf { it.isNotBlank() && it != "null" }
        }
    }
}

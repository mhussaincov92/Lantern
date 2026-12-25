package com.localchat.app

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServerMetadataParserTest {
    @Test
    fun parsesLmStudioV1ModelsAndSkipsEmbeddingModels() {
        val payload = JSONObject(
            """
            {
              "models": [
                {
                  "type": "llm",
                  "key": "publisher/vision-model",
                  "display_name": "Vision Model",
                  "loaded_instances": [{"id": "instance-1", "config": {"context_length": 8192}}],
                  "max_context_length": 65536,
                  "capabilities": {
                    "vision": true,
                    "trained_for_tool_use": true,
                    "reasoning": {"allowed_options": ["off", "low", "high"], "default": "low"}
                  }
                },
                {
                  "type": "embedding",
                  "key": "publisher/embed-model",
                  "display_name": "Embed Model",
                  "loaded_instances": []
                }
              ]
            }
            """.trimIndent()
        )

        val models = ServerMetadataParser.parseLmStudioModels(payload)
        assertNotNull(models)
        assertEquals(1, models!!.size)
        assertEquals("publisher/vision-model", models.single().id)
        assertEquals("Vision Model", models.single().displayName)
        assertTrue(models.single().loaded)
        assertTrue(models.single().supportsModelManagement)
        assertTrue(models.single().capabilitySummary.contains("Image input"))
        assertTrue(models.single().capabilitySummary.contains("Tool use"))
        assertTrue(models.single().capabilitySummary.contains("Reasoning: off, low, high"))
        assertTrue(models.single().capabilitySummary.contains("65536 tokens"))
    }

    @Test
    fun parsesLmStudioV0ModelsAndRecognisesVisionType() {
        val payload = JSONObject(
            """
            {
              "object": "list",
              "data": [
                {"id": "vision-model", "type": "vlm", "state": "not-loaded", "max_context_length": 32768},
                {"id": "text-model", "type": "llm", "state": "loaded"},
                {"id": "embedding-model", "type": "embeddings", "state": "loaded"}
              ]
            }
            """.trimIndent()
        )

        val models = ServerMetadataParser.parseLmStudioModels(payload)
        assertNotNull(models)
        assertEquals(2, models!!.size)
        assertEquals("vision-model", models[0].id)
        assertFalse(models[0].loaded)
        assertFalse(models[0].supportsModelManagement)
        assertTrue(models[0].capabilitySummary.contains("Image input"))
        assertEquals("text-model", models[1].id)
        assertTrue(models[1].loaded)
    }

    @Test
    fun parsesKoboldCppCapabilitiesContextAndPerformance() {
        val version = JSONObject(
            """{"result":"KoboldCpp","version":"1.124.2","features":["llm","vision","audio","jinja"]}"""
        )
        val props = JSONObject(
            """{"n_ctx":8192,"modalities":{"vision":true,"audio":false}}"""
        )
        val context = JSONObject("""{"value":16384}""")
        val performance = JSONObject("""{"queue":2,"tokens_per_second":34.6}""")

        val diagnostics = ServerMetadataParser.parseKoboldCppDiagnostics(version, props, context, performance)
        assertEquals("1.124.2", diagnostics.version)
        assertTrue(diagnostics.features.contains("vision"))
        assertEquals(16384, diagnostics.contextTokens)
        assertEquals(true, diagnostics.visionInput)
        assertEquals(false, diagnostics.audioInput)
        assertEquals(2, diagnostics.queueLength)
        assertEquals(34.6, diagnostics.lastTokensPerSecond!!, 0.001)
    }

    @Test
    fun handlesMissingOptionalKoboldCppDiagnostics() {
        val diagnostics = ServerMetadataParser.parseKoboldCppDiagnostics(null, null, null, null)
        assertTrue(diagnostics.features.isEmpty())
        assertNull(diagnostics.version)
        assertNull(diagnostics.contextTokens)
        assertNull(diagnostics.visionInput)
        assertNull(diagnostics.audioInput)
        assertNull(diagnostics.queueLength)
        assertNull(diagnostics.lastTokensPerSecond)
    }

    @Test
    fun preservesLanternKbCachedAndLoadedModelFlags() {
        val payload = JSONObject(
            """
            {
              "object": "list",
              "data": [
                {"id": "qwen3:8b", "cached": true, "loaded": true},
                {"id": "gemma4:4b", "cached": true, "loaded": true},
                {"id": "broken", "cached": false, "loaded": false},
                null
              ]
            }
            """.trimIndent()
        )
        val catalogue = ServerMetadataParser.parseOpenAiModelCatalog(payload)
        assertNotNull(catalogue)
        assertTrue(catalogue!!.hasAvailabilityMetadata)
        assertEquals(3, catalogue.models.size)
        assertTrue(catalogue.models[0].loaded)
        assertTrue(catalogue.models[1].loaded)
        assertFalse(catalogue.models[2].loaded)
    }

    @Test
    fun genericOpenAiCatalogueWithoutFlagsRemainsRecognisableAsMetadataFree() {
        val payload = JSONObject(
            """{"object":"list","data":[{"id":"model-a"},{"id":"model-b"}]}"""
        )
        val catalogue = ServerMetadataParser.parseOpenAiModelCatalog(payload)
        assertNotNull(catalogue)
        assertFalse(catalogue!!.hasAvailabilityMetadata)
        assertEquals(2, catalogue.models.size)
    }

    @Test
    fun recognisesLlamaCppArchitectureModalitiesAndContext() {
        val model = JSONObject(
            """
            {
              "id": "local-model.gguf",
              "architecture": {
                "input_modalities": ["text", "image"],
                "output_modalities": ["text"]
              },
              "meta": {"n_ctx_train": 131072}
            }
            """.trimIndent()
        )

        val summary = ServerMetadataParser.llamaCppCapabilitySummary(model)
        assertNotNull(summary)
        assertTrue(summary!!.contains("Input: text, image"))
        assertTrue(summary.contains("Output: text"))
        assertTrue(summary.contains("131072 tokens"))
    }

    @Test
    fun ignoresGenericOpenAiModelWithoutLlamaCppMetadata() {
        val model = JSONObject("""{"id":"generic-model","object":"model"}""")
        assertNull(ServerMetadataParser.llamaCppCapabilitySummary(model))
    }

    @Test
    fun recognisesLanternKbHealthWithoutConfusingGenericHealthEndpoints() {
        val health = JSONObject(
            """
            {
              "status": "ok",
              "readiness": "degraded",
              "cache_ready": false,
              "cache_generation": 7,
              "cache_model": "nomic-embed-text",
              "configured_embed_model": "nomic-embed-text",
              "embedding_provider": "ollama",
              "embedding_storage_identity": "ollama:nomic-embed-text",
              "cached_rows": 0
            }
            """.trimIndent()
        )

        val parsed = ServerMetadataParser.parseLanternKbHealth(health)
        assertNotNull(parsed)
        assertEquals("degraded", parsed!!.readiness)
        assertFalse(parsed.cacheReady)
        assertEquals(7L, parsed.cacheGeneration)
        assertEquals("nomic-embed-text", parsed.configuredEmbeddingModel)
        assertEquals("ollama", parsed.embeddingProvider)
        assertEquals("ollama:nomic-embed-text", parsed.embeddingStorageIdentity)

        assertNull(ServerMetadataParser.parseLanternKbHealth(JSONObject("""{"status":"ok"}""")))
    }

    @Test
    fun rejectsNonOkLanternKbHealthPayloads() {
        val health = JSONObject(
            """
            {
              "status": "starting",
              "readiness": "degraded",
              "cache_ready": false,
              "cache_generation": null,
              "cache_model": null,
              "configured_embed_model": "nomic-embed-text",
              "cached_rows": 0
            }
            """.trimIndent()
        )
        assertNull(ServerMetadataParser.parseLanternKbHealth(health))
    }
}

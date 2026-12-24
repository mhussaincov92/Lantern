package com.localchat.app

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlainSettingsBackupTest {
    private val allowed = setOf(
        "url", "model", "key", "saved_servers", "auto_read", "speech_rate",
        "system_prompts", "server_settings_abc_ollama_num_ctx"
    )

    @Test
    fun plaintextExportOmitsActiveAndSavedServerCredentials() {
        val preferences = mapOf(
            "url" to "http://192.168.1.20:8080",
            "key" to "active-secret",
            "saved_servers" to """[
                {"name":"LanternKB","base":"http://192.168.1.20:8080","key":"proxy-secret","backend":"OpenAI"},
                {"name":"Ollama","base":"http://192.168.1.20:11434","api_key":"other-secret"}
            ]""",
            "auto_read" to true,
            "unrelated_secret" to "must-not-export"
        )

        val output = PlainSettingsBackup.export(preferences, allowed)
        assertFalse(output.has("key"))
        assertTrue(output.getBoolean("auto_read"))
        assertEquals("http://192.168.1.20:8080", output.getString("url"))
        assertFalse(output.toString().contains("active-secret"))
        assertFalse(output.toString().contains("proxy-secret"))
        assertFalse(output.toString().contains("other-secret"))
        assertFalse(output.has("unrelated_secret"))

        val saved = JSONArray(output.getString("saved_servers"))
        assertFalse(saved.getJSONObject(0).has("key"))
        assertFalse(saved.getJSONObject(1).has("api_key"))
        assertEquals("LanternKB", saved.getJSONObject(0).getString("name"))
    }

    @Test
    fun importingLegacyPlaintextBackupIgnoresItsSecretsAndRetainsMatchingLocalKey() {
        val oldSavedServers = JSONArray()
            .put(JSONObject()
                .put("name", "LanternKB")
                .put("base", "http://192.168.1.20:8080/")
                .put("key", "old-proxy-secret"))
            .put(JSONObject()
                .put("name", "New server")
                .put("base", "https://example.test")
                .put("authorization", "old-bearer"))
        val oldBackup = JSONObject()
            .put("key", "old-active-secret")
            .put("saved_servers", oldSavedServers.toString())
        val existing = JSONArray()
            .put(JSONObject()
                .put("name", "My LanternKB")
                .put("base", "http://192.168.1.20:8080")
                .put("key", "current-local-secret"))
            .toString()

        val safe = PlainSettingsBackup.sanitizeForImport(oldBackup, existing)
        assertFalse(safe.has("key"))
        val servers = JSONArray(safe.getString("saved_servers"))
        assertEquals("current-local-secret", servers.getJSONObject(0).getString("key"))
        assertFalse(servers.getJSONObject(1).has("key"))
        assertFalse(safe.toString().contains("old-active-secret"))
        assertFalse(safe.toString().contains("old-proxy-secret"))
        assertFalse(safe.toString().contains("old-bearer"))
    }

    @Test
    fun recursivelyRemovesSecretFieldsFromNestedJson() {
        val backup = JSONObject()
            .put("system_prompts", JSONArray().put(JSONObject()
                .put("id", "one")
                .put("prompt", "helpful text")
                .put("apiKey", "nested-secret")
                .put("bearerToken", "nested-bearer")
                .put("authToken", "nested-auth-token")
                .put("serverKey", "nested-server-key")
                .put("monkey", "ordinary-word-must-survive")
                .put("cookie", "nested-cookie")))
            .put("auto_read", false)

        val safe = PlainSettingsBackup.sanitizeForImport(backup, null)
        assertEquals(false, safe.getBoolean("auto_read"))
        assertFalse(safe.toString().contains("nested-secret"))
        assertFalse(safe.toString().contains("nested-bearer"))
        assertFalse(safe.toString().contains("nested-auth-token"))
        assertFalse(safe.toString().contains("nested-server-key"))
        assertFalse(safe.toString().contains("nested-cookie"))
        assertFalse(safe.getJSONArray("system_prompts").getJSONObject(0).has("apiKey"))
        assertFalse(safe.getJSONArray("system_prompts").getJSONObject(0).has("bearerToken"))
        assertFalse(safe.getJSONArray("system_prompts").getJSONObject(0).has("authToken"))
        assertFalse(safe.getJSONArray("system_prompts").getJSONObject(0).has("serverKey"))
        assertTrue(safe.getJSONArray("system_prompts").getJSONObject(0).has("monkey"))
        assertEquals("ordinary-word-must-survive", safe.getJSONArray("system_prompts").getJSONObject(0).getString("monkey"))
        assertFalse(safe.getJSONArray("system_prompts").getJSONObject(0).has("cookie"))
    }

    @Test
    fun activeCredentialIsClearedOnlyWhenImportedUrlChanges() {
        assertFalse(
            PlainSettingsBackup.shouldClearActiveCredential(
                "http://192.168.1.20:11434/",
                "http://192.168.1.20:11434"
            )
        )
        assertTrue(
            PlainSettingsBackup.shouldClearActiveCredential(
                "http://192.168.1.20:11434",
                "http://192.168.1.30:11434"
            )
        )
        assertTrue(
            PlainSettingsBackup.shouldClearActiveCredential(
                "http://192.168.1.20:11434",
                "https://inference.example"
            )
        )
        assertFalse(
            PlainSettingsBackup.shouldClearActiveCredential(
                "http://192.168.1.20:11434",
                null
            )
        )
    }

    @Test
    fun malformedSavedServersFailClosedInsteadOfPublishingPartialExport() {
        val failure = runCatching {
            PlainSettingsBackup.export(
                mapOf("saved_servers" to "[not-json", "url" to "http://127.0.0.1"),
                allowed
            )
        }.exceptionOrNull()
        assertTrue(failure is Exception)
    }
}

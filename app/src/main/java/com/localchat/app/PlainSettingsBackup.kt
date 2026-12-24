package com.localchat.app

import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

/**
 * Redacts secrets from the legacy human-readable settings transfer format.
 *
 * This format is intentionally not a full backup: credentials are not portable
 * through plaintext JSON. Matching credentials already present on the receiving
 * device may be retained for the same saved-server URL during import.
 */
internal object PlainSettingsBackup {
    private val serverSettingPattern = Regex(
        "^server_settings_[A-Za-z0-9_-]+_(?:ollama_num_ctx|ollama_keep_alive|lmstudio_[A-Za-z0-9_-]+)$"
    )

    private val sensitiveNames = setOf(
        "key",
        "apikey",
        "accesskey",
        "token",
        "accesstoken",
        "refreshtoken",
        "authorization",
        "auth",
        "bearer",
        "bearertoken",
        "cookie",
        "cookies",
        "sessionid",
        "jwt",
        "password",
        "passwd",
        "secret",
        "credential",
        "credentials",
        "clientsecret",
        "privatekey"
    )

    fun export(preferences: Map<String, *>, allowedKeys: Set<String>): JSONObject {
        val output = JSONObject()
        preferences.toSortedMap().forEach { (name, value) ->
            if (isSensitiveName(name)) return@forEach
            if (name !in allowedKeys && !serverSettingPattern.matches(name)) return@forEach

            when (name) {
                "saved_servers" -> {
                    val serialized = value as? String
                        ?: throw IllegalArgumentException("Saved server settings are not valid text")
                    output.put(name, redactSavedServers(serialized))
                }
                else -> {
                    val safe = jsonValue(value) ?: return@forEach
                    output.put(name, safe)
                }
            }
        }
        return output
    }

    /**
     * Sanitises both new and old plaintext settings exports. API keys from a
     * legacy backup are ignored. Existing device credentials are preserved only
     * when the imported saved-server record has the same server URL.
     */
    fun sanitizeForImport(
        backup: JSONObject,
        existingSavedServers: String?
    ): JSONObject {
        val output = JSONObject()
        val keys = backup.keys().asSequence().toList()
        keys.forEach { name ->
            if (isSensitiveName(name)) return@forEach
            val value = backup.opt(name)
            when (name) {
                "saved_servers" -> {
                    val serialized = value as? String
                        ?: throw IllegalArgumentException("Saved server settings are not valid text")
                    output.put(
                        name,
                        mergeExistingServerCredentials(serialized, existingSavedServers.orEmpty())
                    )
                }
                else -> {
                    val safe = sanitiseJsonValue(value)
                    if (safe != null) output.put(name, safe)
                }
            }
        }
        return output
    }

    internal fun shouldClearActiveCredential(
        existingBaseUrl: String?,
        importedBaseUrl: String?
    ): Boolean {
        if (importedBaseUrl == null) return false
        return ServerUrlValidator.normalize(existingBaseUrl.orEmpty()) !=
            ServerUrlValidator.normalize(importedBaseUrl)
    }

    internal fun redactSavedServers(serialized: String): String {
        val servers = JSONArray(serialized)
        val output = JSONArray()
        for (index in 0 until servers.length()) {
            val item = servers.opt(index) as? JSONObject
                ?: throw IllegalArgumentException("Saved server backup contains an invalid record")
            output.put(redactObject(item))
        }
        return output.toString()
    }

    private fun mergeExistingServerCredentials(
        importedSerialized: String,
        existingSerialized: String
    ): String {
        val imported = JSONArray(importedSerialized)
        val existing = runCatching { JSONArray(existingSerialized) }.getOrDefault(JSONArray())
        val existingKeys = mutableMapOf<String, String>()

        for (index in 0 until existing.length()) {
            val item = existing.optJSONObject(index) ?: continue
            val identity = serverIdentity(item.optString("base"))
            val key = item.optString("key")
            if (identity.isNotBlank() && key.isNotBlank()) existingKeys[identity] = key
        }

        val output = JSONArray()
        for (index in 0 until imported.length()) {
            val item = imported.opt(index) as? JSONObject
                ?: throw IllegalArgumentException("Saved server backup contains an invalid record")
            val clean = redactObject(item)
            val identity = serverIdentity(clean.optString("base"))
            existingKeys[identity]?.takeIf { it.isNotBlank() }?.let { clean.put("key", it) }
            output.put(clean)
        }
        return output.toString()
    }

    private fun serverIdentity(value: String): String =
        ServerUrlValidator.normalize(value)

    private fun redactObject(source: JSONObject): JSONObject {
        val output = JSONObject()
        val keys = source.keys().asSequence().toList()
        keys.forEach { name ->
            if (isSensitiveName(name)) return@forEach
            sanitiseJsonValue(source.opt(name))?.let { output.put(name, it) }
        }
        return output
    }

    private fun sanitiseJsonValue(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> JSONObject.NULL
        is JSONObject -> redactObject(value)
        is JSONArray -> {
            val output = JSONArray()
            for (index in 0 until value.length()) {
                val safe = sanitiseJsonValue(value.opt(index))
                if (safe != null) output.put(safe)
            }
            output
        }
        is String, is Boolean, is Number -> value
        else -> null
    }

    private fun jsonValue(value: Any?): Any? = when (value) {
        null -> null
        is Set<*> -> JSONArray().also { array -> value.forEach { item -> if (item is String) array.put(item) } }
        is String, is Boolean, is Int, is Long, is Float, is Double -> value
        else -> null
    }

    private fun isSensitiveName(value: String): Boolean {
        val normalised = value.lowercase(Locale.ROOT).filter(Char::isLetterOrDigit)
        return normalised in sensitiveNames ||
            normalised.endsWith("apikey") ||
            normalised.endsWith("accesskey") ||
            normalised.endsWith("privatekey") ||
            normalised.endsWith("publickey") ||
            normalised.endsWith("clientkey") ||
            normalised.endsWith("serverkey") ||
            normalised.endsWith("sessionkey") ||
            normalised.endsWith("encryptionkey") ||
            normalised.endsWith("signingkey") ||
            normalised.endsWith("secretkey") ||
            normalised.endsWith("token") ||
            normalised.endsWith("secret") ||
            normalised.endsWith("password") ||
            normalised.endsWith("credential")
    }
}

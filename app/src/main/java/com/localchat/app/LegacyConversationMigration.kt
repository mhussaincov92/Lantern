package com.localchat.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal data class LegacyMigrationResult(
    val alreadyMigrated: Boolean,
    val conversationsImported: Int,
    val messagesImported: Int,
    val attachmentsPreserved: Int
)

/**
 * One-way, non-destructive import of the legacy conversation preferences.
 *
 * Call from a background thread. The old SharedPreferences values are never
 * removed or rewritten by this importer. A single SQLite transaction covers
 * the import and completion marker, so a failed import can safely be retried.
 */
internal object LegacyConversationMigration {
    private const val MIGRATION_KEY = "legacy_conversations_v1"
    private const val CURRENT_CHAT_KEY = "current_chat"

    private data class LegacyConversation(
        val legacyKey: String,
        val title: String,
        val updatedAt: Long,
        val turns: JSONArray
    )

    fun migrate(
        database: LanternDatabase,
        preferences: Map<String, *>,
        attachmentStore: AttachmentStore
    ): LegacyMigrationResult {
        // A single SharedPreferences.all snapshot should be supplied by the caller,
        // preventing different keys from being read from different save moments.
        if (hasMigrationMarker(database)) {
            return LegacyMigrationResult(true, 0, 0, 0)
        }
        val historyText = preferences["history"] as? String ?: "{}"
        val timesText = preferences["history_times"] as? String ?: "{}"
        val currentText = preferences[CURRENT_CHAT_KEY] as? String ?: "[]"
        val systemPrompt = preferences["system_prompt"] as? String ?: ""

        // Parse and validate before opening the transaction. Invalid legacy JSON
        // must fail the migration rather than silently marking data as imported.
        val history = JSONObject(historyText)
        val times = JSONObject(timesText)
        val legacyConversations = mutableListOf<LegacyConversation>()
        val historyArrays = mutableListOf<String>()
        val historyKeys = history.keys()
        while (historyKeys.hasNext()) {
            val title = historyKeys.next()
            val raw = history.opt(title)
            val turns = when (raw) {
                is JSONArray -> raw
                is JSONObject -> raw.optJSONArray("turns")
                    ?: throw IllegalStateException("History entry '$title' has no turns array")
                else -> throw IllegalStateException("History entry '$title' is not a conversation")
            }
            validateTurns(turns, "history entry '$title'")
            historyArrays += turns.toString()
            legacyConversations += LegacyConversation(
                legacyKey = "history:$title",
                title = title.ifBlank { "Untitled chat" },
                updatedAt = times.optLong(title).takeIf { it > 0L } ?: System.currentTimeMillis(),
                turns = turns
            )
        }

        val currentTurns = JSONArray(currentText)
        validateTurns(currentTurns, "current chat")
        val matchingHistoryIndex = if (currentTurns.length() > 0) {
            historyArrays.indexOf(currentTurns.toString())
        } else {
            -1
        }
        var activeLegacyKey: String? = null
        if (matchingHistoryIndex >= 0) {
            activeLegacyKey = legacyConversations[matchingHistoryIndex].legacyKey
        } else if (currentTurns.length() > 0) {
            val firstUser = currentTurns.optJSONObject(0)?.optString("user").orEmpty()
            val title = firstUser.lineSequence().firstOrNull().orEmpty()
                .take(48).ifBlank { "Current chat" }
            legacyConversations += LegacyConversation(
                legacyKey = CURRENT_CHAT_KEY,
                title = title,
                updatedAt = System.currentTimeMillis(),
                turns = currentTurns
            )
            activeLegacyKey = CURRENT_CHAT_KEY
        }

        val db = database.writableDatabase
        val createdAttachmentPaths = mutableListOf<String>()
        db.beginTransaction()
        try {
            val marker = db.query(
                "app_state",
                arrayOf("value"),
                "key = ?",
                arrayOf(MIGRATION_KEY),
                null,
                null,
                null
            ).use { cursor -> cursor.moveToFirst() }
            if (marker) {
                db.setTransactionSuccessful()
                return LegacyMigrationResult(true, 0, 0, 0)
            }

            var conversationsImported = 0
            var messagesImported = 0
            var attachmentsPreserved = 0
            for (conversation in legacyConversations) {
                val exists = db.query(
                    "conversations",
                    arrayOf("id"),
                    "legacy_key = ?",
                    arrayOf(conversation.legacyKey),
                    null,
                    null,
                    null
                ).use { cursor -> cursor.moveToFirst() }
                if (exists) continue

                val conversationId = UUID.randomUUID().toString()
                val conversationValues = ContentValues().apply {
                    put("id", conversationId)
                    put("title", conversation.title)
                    put("created_at", conversation.updatedAt)
                    put("updated_at", conversation.updatedAt)
                    put("system_prompt", systemPrompt)
                    putNull("prompt_preset_id")
                    put("legacy_key", conversation.legacyKey)
                }
                db.insertOrThrow("conversations", null, conversationValues)
                conversationsImported++

                for (position in 0 until conversation.turns.length()) {
                    val turn = conversation.turns.getJSONObject(position)
                    val messageId = UUID.randomUUID().toString()
                    val messageValues = ContentValues().apply {
                        put("id", messageId)
                        put("conversation_id", conversationId)
                        put("position", position)
                        put("user_text", turn.optString("user"))
                        put("assistant_text", turn.optString("answer"))
                        put("token_count", turn.optInt("tokens", 0))
                        put("speed_tps", turn.optDouble("speed", 0.0))
                        put("created_at", conversation.updatedAt)
                    }
                    db.insertOrThrow("messages", null, messageValues)
                    messagesImported++

                    val images = legacyImages(turn)
                    for ((attachmentPosition, imageData) in images.withIndex()) {
                        val storedFile = attachmentStore.storeBase64("image", imageData, "image/jpeg")
                        createdAttachmentPaths += storedFile.relativePath
                        attachmentStore.readBytes(
                            storedFile.relativePath,
                            storedFile.sha256,
                            storedFile.byteSize
                        )
                        val attachmentValues = ContentValues().apply {
                            put("id", UUID.randomUUID().toString())
                            put("message_id", messageId)
                            put("attachment_type", "image")
                            put("position", attachmentPosition)
                            put("relative_path", storedFile.relativePath)
                            putNull("legacy_data")
                            put("mime_type", storedFile.mimeType)
                            put("byte_size", storedFile.byteSize)
                            put("sha256", storedFile.sha256)
                        }
                        db.insertOrThrow("attachments", null, attachmentValues)
                        attachmentsPreserved++
                    }
                }
            }

            activeLegacyKey?.let { legacyKey ->
                val activeConversationId = db.query(
                    "conversations",
                    arrayOf("id"),
                    "legacy_key = ?",
                    arrayOf(legacyKey),
                    null,
                    null,
                    null
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) else null
                }
                if (activeConversationId != null) {
                    val activeValues = ContentValues().apply {
                        put("key", "active_conversation_id")
                        put("value", activeConversationId)
                    }
                    db.insertWithOnConflict(
                        "app_state",
                        null,
                        activeValues,
                        SQLiteDatabase.CONFLICT_REPLACE
                    )
                }
            }

            val markerValues = ContentValues().apply {
                put("key", MIGRATION_KEY)
                put("value", System.currentTimeMillis().toString())
            }
            db.insertOrThrow("app_state", null, markerValues)
            db.setTransactionSuccessful()
            return LegacyMigrationResult(
                alreadyMigrated = false,
                conversationsImported = conversationsImported,
                messagesImported = messagesImported,
                attachmentsPreserved = attachmentsPreserved
            )
        } catch (error: Exception) {
            createdAttachmentPaths.forEach { path ->
                runCatching { attachmentStore.delete(path) }
            }
            throw error
        } finally {
            db.endTransaction()
        }
    }

    private fun hasMigrationMarker(database: LanternDatabase): Boolean {
        return database.readableDatabase.query(
            "app_state",
            arrayOf("value"),
            "key = ?",
            arrayOf(MIGRATION_KEY),
            null,
            null,
            null
        ).use { cursor -> cursor.moveToFirst() }
    }

    private fun validateTurns(turns: JSONArray, source: String) {
        for (index in 0 until turns.length()) {
            if (turns.opt(index) !is JSONObject) {
                throw IllegalStateException("$source contains an invalid turn at position $index")
            }
        }
    }

    private fun legacyImages(turn: JSONObject): List<String> {
        val imagesValue = turn.opt("images")
        if (imagesValue != null && imagesValue !== JSONObject.NULL) {
            require(imagesValue is JSONArray) {
                "Legacy image attachments must be stored as an array"
            }
            return (0 until imagesValue.length()).map { index ->
                val value = imagesValue.opt(index)
                require(value is String && value.isNotBlank() && value != "null") {
                    "Legacy image attachment $index is missing or invalid"
                }
                value
            }
        }

        return when (val imageValue = turn.opt("image")) {
            null, JSONObject.NULL -> emptyList()
            is String -> if (imageValue.isBlank() || imageValue == "null") {
                emptyList()
            } else {
                listOf(imageValue)
            }
            else -> throw IllegalStateException("Legacy image attachment is not text data")
        }
    }


}

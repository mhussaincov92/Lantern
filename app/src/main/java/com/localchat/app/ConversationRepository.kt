package com.localchat.app

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * Application-level access to saved conversations.
 *
 * Callers should perform database work off the main thread.
 */
internal class ConversationRepository(
    private val database: LanternDatabase,
    private val attachmentStore: AttachmentStore
) {
    /** Read a small piece of durable application state stored alongside conversations. */
    /**
     * Reconcile app-private attachment files against committed SQLite references.
     * The write transaction serializes this scan with repository attachment writes.
     */
    fun cleanupUnreferencedAttachments(): Int {
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val referencedPaths = db.rawQuery(
                "SELECT relative_path FROM attachments WHERE relative_path IS NOT NULL",
                null
            ).use { cursor ->
                buildSet {
                    while (cursor.moveToNext()) add(cursor.getString(0))
                }
            }
            val deleted = attachmentStore.cleanupUnreferencedFiles(referencedPaths)
            db.setTransactionSuccessful()
            return deleted
        } finally {
            db.endTransaction()
        }
    }

    fun getAppState(key: String): String? {
        require(key.isNotBlank()) { "State key must not be blank" }
        return database.readableDatabase.rawQuery(
            "SELECT value FROM app_state WHERE key = ?",
            arrayOf(key)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
    }

    /** Persist a small piece of application state in the conversation database. */
    fun setAppState(key: String, value: String?) {
        require(key.isNotBlank()) { "State key must not be blank" }
        val db = database.writableDatabase
        if (value == null) {
            db.delete("app_state", "key = ?", arrayOf(key))
        } else {
            val values = ContentValues().apply {
                put("key", key)
                put("value", value)
            }
            db.insertWithOnConflict(
                "app_state",
                null,
                values,
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    /**
     * Clear the active conversation only if it still points to the expected ID.
     * This makes cleanup safe when a newer chat is selected concurrently.
     */
    fun clearActiveConversationIfMatches(conversationId: String): Boolean {
        require(conversationId.isNotBlank()) { "Conversation ID must not be blank" }
        return database.writableDatabase.delete(
            "app_state",
            "key = ? AND value = ?",
            arrayOf("active_conversation_id", conversationId)
        ) > 0
    }

    fun saveConversation(conversation: StoredConversation) {
        require(conversation.id.isNotBlank()) { "Conversation ID must not be blank" }
        require(conversation.title.isNotBlank()) { "Conversation title must not be blank" }

        val db = database.writableDatabase
        val newAttachmentPaths = mutableListOf<String>()
        val oldAttachmentPaths = mutableListOf<String>()
        val retainedAttachmentPaths = conversation.turns.flatMap { turn ->
            turn.imageReferences.map { it.relativePath } +
                listOfNotNull(turn.audioReference?.relativePath)
        }.toSet()
        var transactionCommitted = false
        db.beginTransaction()
        try {
            // Read the paths from the same write transaction as the replacement.
            // Concurrent saves must never clean up based on a stale pre-transaction snapshot.
            db.rawQuery(
                """
                SELECT a.relative_path
                FROM attachments a
                INNER JOIN messages m ON m.id = a.message_id
                WHERE m.conversation_id = ? AND a.relative_path IS NOT NULL
                """.trimIndent(),
                arrayOf(conversation.id)
            ).use { cursor ->
                while (cursor.moveToNext()) oldAttachmentPaths.add(cursor.getString(0))
            }

            val existingCreatedAt = db.rawQuery(
                "SELECT created_at FROM conversations WHERE id = ?",
                arrayOf(conversation.id)
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getLong(0) else null
            }

            val values = ContentValues().apply {
                put("id", conversation.id)
                put("title", conversation.title)
                put("created_at", existingCreatedAt ?: conversation.createdAt)
                put("updated_at", conversation.updatedAt)
                put("system_prompt", conversation.systemPrompt)
                if (conversation.promptPresetId == null) {
                    putNull("prompt_preset_id")
                } else {
                    put("prompt_preset_id", conversation.promptPresetId)
                }
            }
            val updated = db.update(
                "conversations",
                values,
                "id = ?",
                arrayOf(conversation.id)
            )
            if (updated == 0) {
                db.insertOrThrow("conversations", null, values)
            }

            // Replacing the message set is atomic with the conversation update.
            // ON DELETE CASCADE also removes the previous attachment rows.
            db.delete("messages", "conversation_id = ?", arrayOf(conversation.id))

            conversation.turns.forEachIndexed { position, turn ->
                val messageId = turn.id
                val messageValues = ContentValues().apply {
                    put("id", messageId)
                    put("conversation_id", conversation.id)
                    put("position", position)
                    put("user_text", turn.user)
                    put("assistant_text", turn.answer)
                    put("token_count", turn.tokenCount)
                    put("speed_tps", turn.speedTps)
                    put("created_at", turn.createdAt)
                }
                check(db.insertOrThrow("messages", null, messageValues) != -1L)

                turn.images.forEachIndexed { attachmentPosition, image ->
                    insertAttachment(
                        db = db,
                        messageId = messageId,
                        type = "image",
                        data = image,
                        mimeType = "image/jpeg",
                        position = attachmentPosition,
                        createdPaths = newAttachmentPaths
                    )
                }
                turn.imageReferences.forEachIndexed { attachmentIndex, reference ->
                    insertAttachmentReference(
                        db = db,
                        messageId = messageId,
                        type = "image",
                        reference = reference,
                        position = turn.images.size + attachmentIndex
                    )
                }
                check(turn.audio == null || turn.audioReference == null) {
                    "A stored turn cannot contain both inline and file-backed audio"
                }
                turn.audio?.let { audio ->
                    insertAttachment(
                        db = db,
                        messageId = messageId,
                        type = "audio",
                        data = audio,
                        mimeType = "audio/wav",
                        position = turn.images.size + turn.imageReferences.size,
                        createdPaths = newAttachmentPaths
                    )
                }
                turn.audioReference?.let { reference ->
                    insertAttachmentReference(
                        db = db,
                        messageId = messageId,
                        type = "audio",
                        reference = reference,
                        position = turn.images.size + turn.imageReferences.size
                    )
                }
            }

            db.setTransactionSuccessful()
            transactionCommitted = true
        } catch (error: Exception) {
            newAttachmentPaths.forEach { path -> runCatching { attachmentStore.delete(path) } }
            throw error
        } finally {
            db.endTransaction()
            if (transactionCommitted) {
                deleteUnreferencedAttachmentFiles(
                    db,
                    oldAttachmentPaths.filterNot { it in retainedAttachmentPaths }
                )
            }
        }
    }

    /**
     * Creates or updates the conversation header and inserts one durable user turn.
     * The caller supplies a stable message ID so later streaming checkpoints update
     * this exact row rather than creating duplicate turns.
     */
    fun checkpointNewTurn(
        conversationId: String,
        title: String,
        createdAt: Long,
        systemPrompt: String,
        promptPresetId: String?,
        position: Int,
        messageId: String,
        userText: String,
        images: List<String> = emptyList(),
        audio: String? = null
    ) {
        require(conversationId.isNotBlank()) { "Conversation ID must not be blank" }
        require(title.isNotBlank()) { "Conversation title must not be blank" }
        require(messageId.isNotBlank()) { "Message ID must not be blank" }
        require(position >= 0) { "Message position must not be negative" }
        val db = database.writableDatabase
        val newAttachmentPaths = mutableListOf<String>()
        val obsoleteAttachmentPaths = mutableListOf<String>()
        var transactionCommitted = false
        db.beginTransaction()
        try {
            val now = System.currentTimeMillis()
            val originalCreatedAt = db.rawQuery(
                "SELECT created_at FROM conversations WHERE id = ?",
                arrayOf(conversationId)
            ).use { cursor -> if (cursor.moveToFirst()) cursor.getLong(0) else createdAt }
            val header = ContentValues().apply {
                put("id", conversationId)
                put("title", title)
                put("created_at", originalCreatedAt)
                put("updated_at", now)
                put("system_prompt", systemPrompt)
                if (promptPresetId == null) putNull("prompt_preset_id")
                else put("prompt_preset_id", promptPresetId)
            }
            val changed = db.update("conversations", header, "id = ?", arrayOf(conversationId))
            if (changed == 0) db.insertOrThrow("conversations", null, header)

            val existingMessage = db.rawQuery(
                "SELECT conversation_id, position, user_text FROM messages WHERE id = ?",
                arrayOf(messageId)
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    Triple(cursor.getString(0), cursor.getInt(1), cursor.getString(2))
                } else null
            }
            if (existingMessage == null) {
                // Regeneration and editing an earlier turn shorten the in-memory
                // conversation before send(). Remove the old database tail in the
                // same transaction as inserting its replacement, otherwise the
                // unique (conversation_id, position) index rejects the new turn.
                db.rawQuery(
                    """
                    SELECT a.relative_path
                    FROM attachments a
                    INNER JOIN messages m ON m.id = a.message_id
                    WHERE m.conversation_id = ? AND m.position >= ?
                      AND a.relative_path IS NOT NULL
                    """.trimIndent(),
                    arrayOf(conversationId, position.toString())
                ).use { cursor ->
                    while (cursor.moveToNext()) obsoleteAttachmentPaths.add(cursor.getString(0))
                }
                db.delete(
                    "messages",
                    "conversation_id = ? AND position >= ?",
                    arrayOf(conversationId, position.toString())
                )

                val message = ContentValues().apply {
                    put("id", messageId)
                    put("conversation_id", conversationId)
                    put("position", position)
                    put("user_text", userText)
                    put("assistant_text", "")
                    put("token_count", 0)
                    put("speed_tps", 0.0)
                    put("created_at", now)
                }
                db.insertOrThrow("messages", null, message)
                images.forEachIndexed { attachmentPosition, image ->
                    insertAttachment(
                        db = db,
                        messageId = messageId,
                        type = "image",
                        data = image,
                        mimeType = "image/jpeg",
                        position = attachmentPosition,
                        createdPaths = newAttachmentPaths
                    )
                }
                audio?.let { audioData ->
                    insertAttachment(
                        db = db,
                        messageId = messageId,
                        type = "audio",
                        data = audioData,
                        mimeType = "audio/wav",
                        position = images.size,
                        createdPaths = newAttachmentPaths
                    )
                }
            } else {
                check(
                    existingMessage.first == conversationId &&
                        existingMessage.second == position &&
                        existingMessage.third == userText
                ) { "Checkpoint ID already belongs to a different message" }
                verifyExistingAttachments(
                    db = db,
                    messageId = messageId,
                    images = images,
                    audio = audio
                )
            }

            // Keep the active-chat pointer in the same transaction as the first
            // durable user-message checkpoint. A crash cannot leave the message
            // committed while the active conversation still points elsewhere.
            val activeState = ContentValues().apply {
                put("key", "active_conversation_id")
                put("value", conversationId)
            }
            db.insertWithOnConflict(
                "app_state",
                null,
                activeState,
                SQLiteDatabase.CONFLICT_REPLACE
            )
            db.setTransactionSuccessful()
            transactionCommitted = true
        } catch (error: Exception) {
            newAttachmentPaths.forEach { path -> runCatching { attachmentStore.delete(path) } }
            throw error
        } finally {
            db.endTransaction()
            if (transactionCommitted) {
                deleteUnreferencedAttachmentFiles(db, obsoleteAttachmentPaths)
            }
        }
    }

    private fun deleteUnreferencedAttachmentFiles(db: SQLiteDatabase, paths: Collection<String>) {
        if (paths.isEmpty()) return
        // Keep the reference check and file deletion under a SQLite write
        // transaction. Otherwise another conversation could attach the same
        // path after the check but before the file is removed.
        db.beginTransaction()
        try {
            paths.distinct().forEach { path ->
                val stillReferenced = db.rawQuery(
                    "SELECT 1 FROM attachments WHERE relative_path = ? LIMIT 1",
                    arrayOf(path)
                ).use { cursor -> cursor.moveToFirst() }
                if (!stillReferenced) {
                    runCatching { attachmentStore.delete(path) }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Persist a streaming response without replacing the message or its attachments. */
    fun checkpointAssistantResponse(
        messageId: String,
        assistantText: String,
        tokenCount: Int,
        speedTps: Double,
        updatedAt: Long = System.currentTimeMillis()
    ) {
        require(messageId.isNotBlank()) { "Message ID must not be blank" }
        val db = database.writableDatabase
        db.beginTransaction()
        try {
            val values = ContentValues().apply {
                put("assistant_text", assistantText)
                put("token_count", tokenCount)
                put("speed_tps", speedTps)
            }
            check(db.update("messages", values, "id = ?", arrayOf(messageId)) == 1) {
                "Cannot checkpoint response: message '$messageId' does not exist"
            }
            db.execSQL(
                "UPDATE conversations SET updated_at = ? WHERE id = " +
                    "(SELECT conversation_id FROM messages WHERE id = ?)",
                arrayOf(updatedAt, messageId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun loadConversation(id: String): StoredConversation? {
        val db = database.writableDatabase
        // Export/restore callers may already own a read/write snapshot. Reuse it;
        // otherwise create one so the header, messages and attachments cannot be
        // assembled from different streaming checkpoints.
        val ownsTransaction = !db.inTransaction()
        if (ownsTransaction) db.beginTransactionNonExclusive()
        try {
            val header = db.rawQuery(
                """
                SELECT id, title, created_at, updated_at, system_prompt, prompt_preset_id
                FROM conversations
                WHERE id = ?
                """.trimIndent(),
                arrayOf(id)
            ).use { cursor ->
                if (!cursor.moveToFirst()) return null
                StoredConversationHeader(
                    id = cursor.getString(0),
                    title = cursor.getString(1),
                    createdAt = cursor.getLong(2),
                    updatedAt = cursor.getLong(3),
                    systemPrompt = cursor.getString(4),
                    promptPresetId = cursor.getString(5)
                )
            }

            val turns = mutableListOf<StoredTurn>()
            db.rawQuery(
                """
                SELECT id, user_text, assistant_text, token_count, speed_tps, created_at
                FROM messages
                WHERE conversation_id = ?
                ORDER BY position ASC
                """.trimIndent(),
                arrayOf(id)
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val messageId = cursor.getString(0)
                    val images = mutableListOf<String>()
                    val imageReferences = mutableListOf<StoredAttachmentReference>()
                    var audio: String? = null
                    var audioReference: StoredAttachmentReference? = null
                    db.rawQuery(
                        """
                        SELECT attachment_type, relative_path, legacy_data, mime_type, sha256, byte_size
                        FROM attachments
                        WHERE message_id = ?
                        ORDER BY position ASC
                        """.trimIndent(),
                        arrayOf(messageId)
                    ).use { attachmentCursor ->
                        while (attachmentCursor.moveToNext()) {
                            val type = attachmentCursor.getString(0)
                            val relativePath = attachmentCursor.getString(1)
                            if (relativePath != null) {
                                val reference = StoredAttachmentReference(
                                    relativePath = relativePath,
                                    mimeType = attachmentCursor.getString(3),
                                    sha256 = attachmentCursor.getString(4),
                                    byteSize = attachmentCursor.getLong(5)
                                )
                                when (type) {
                                    "image" -> imageReferences.add(reference)
                                    "audio" -> audioReference = reference
                                }
                            } else {
                                val data = attachmentCursor.getString(2)
                                    ?: throw IllegalStateException("Attachment has no readable storage payload")
                                when (type) {
                                    "image" -> images.add(data)
                                    "audio" -> audio = data
                                }
                            }
                        }
                    }
                    turns.add(
                        StoredTurn(
                            user = cursor.getString(1),
                            answer = cursor.getString(2),
                            tokenCount = cursor.getInt(3),
                            speedTps = cursor.getDouble(4),
                            images = images,
                            audio = audio,
                            createdAt = cursor.getLong(5),
                            id = messageId,
                            imageReferences = imageReferences,
                            audioReference = audioReference
                        )
                    )
                }
            }

            val result = StoredConversation(
                id = header.id,
                title = header.title,
                createdAt = header.createdAt,
                updatedAt = header.updatedAt,
                systemPrompt = header.systemPrompt,
                promptPresetId = header.promptPresetId,
                turns = turns
            )
            if (ownsTransaction) db.setTransactionSuccessful()
            return result
        } finally {
            if (ownsTransaction) db.endTransaction()
        }
    }

    /**
     * Build a consistent text-only history snapshot while SQLite writers are excluded.
     * Attachment payloads are intentionally omitted from this settings backup format.
     */
    fun exportTextHistory(): Pair<JSONObject, JSONObject> {
        val db = database.writableDatabase
        val history = JSONObject()
        val historyTimes = JSONObject()
        db.beginTransaction()
        try {
            listConversations().forEach { summary ->
                val conversation = loadConversation(summary.id)
                    ?: error("Conversation '${summary.title}' disappeared during backup export")
                val turns = JSONArray()
                conversation.turns.forEach { turn ->
                    val hasImages = turn.images.isNotEmpty() || turn.imageReferences.isNotEmpty()
                    val hasAudio = turn.audio != null || turn.audioReference != null
                    val userLabel = buildString {
                        append(turn.user)
                        if (hasImages) append(" [Photo attached]")
                        if (hasAudio) append(" [Audio attached]")
                    }
                    turns.put(
                        JSONObject()
                            .put("user", userLabel)
                            .put("answer", turn.answer)
                            .put("tokens", turn.tokenCount)
                            .put("speed", turn.speedTps)
                    )
                }
                val backupKey = db.rawQuery(
                    "SELECT legacy_key FROM conversations WHERE id = ?",
                    arrayOf(conversation.id)
                ).use { cursor ->
                    if (cursor.moveToFirst()) cursor.getString(0) ?: conversation.id
                    else conversation.id
                }
                history.put(
                    backupKey,
                    JSONObject()
                        .put("title", conversation.title)
                        .put("turns", turns)
                )
                historyTimes.put(backupKey, conversation.updatedAt)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return history to historyTimes
    }

    /**
     * Merge conversation history from a settings backup into the canonical SQLite store.
     * A stable backup key makes repeated restores update the same imported conversation.
     * Existing conversations not present in the backup are left untouched.
     */
    fun restoreBackupHistory(history: JSONObject, historyTimes: JSONObject): Int {
        val db = database.writableDatabase
        val createdAttachmentPaths = mutableListOf<String>()
        var restored = 0
        db.beginTransaction()
        try {
            val keys = history.keys()
            while (keys.hasNext()) {
                val backupKey = keys.next()
                require(backupKey.isNotBlank() && backupKey.length <= 512) {
                    "Backup conversation key is invalid"
                }
                val entry = history.opt(backupKey)
                val turns = when (entry) {
                    is JSONArray -> entry
                    is JSONObject -> entry.optJSONArray("turns")
                        ?: throw IllegalArgumentException("Backup conversation '$backupKey' has no turns array")
                    else -> throw IllegalArgumentException("Backup conversation '$backupKey' has an invalid format")
                }
                val title = if (entry is JSONObject) entry.optString("title", backupKey) else backupKey
                require(title.isNotBlank() && title.length <= 512) {
                    "Backup conversation title is invalid"
                }

                val updatedAt = (historyTimes.opt(backupKey) as? Number)
                    ?.toLong()
                    ?.takeIf { it > 0L }
                    ?: System.currentTimeMillis()
                val legacyKey = when {
                    backupKey.startsWith("backup_history:") || backupKey.startsWith("history:") -> backupKey
                    else -> "backup_history:$backupKey"
                }
                val legacyFallbackKey = when {
                    backupKey.startsWith("backup_history:") ->
                        "history:${backupKey.removePrefix("backup_history:")}"
                    backupKey.startsWith("history:") -> backupKey
                    else -> "history:$backupKey"
                }
                val existing = db.rawQuery(
                    "SELECT id, created_at, system_prompt, prompt_preset_id FROM conversations " +
                        "WHERE legacy_key = ? OR legacy_key = ? LIMIT 1",
                    arrayOf(legacyKey, legacyFallbackKey)
                ).use { cursor ->
                    if (cursor.moveToFirst()) {
                        arrayOf(
                            cursor.getString(0),
                            cursor.getLong(1).toString(),
                            cursor.getString(2),
                            cursor.getString(3)
                        )
                    } else null
                }
                val conversationId = existing?.get(0) ?: UUID.randomUUID().toString()
                val createdAt = existing?.get(1)?.toLongOrNull() ?: updatedAt
                val header = ContentValues().apply {
                    put("id", conversationId)
                    put("title", title)
                    put("created_at", createdAt)
                    put("updated_at", updatedAt)
                    put("system_prompt", existing?.get(2) ?: "")
                    val preset = existing?.get(3)
                    if (preset == null) putNull("prompt_preset_id") else put("prompt_preset_id", preset)
                    put("legacy_key", legacyKey)
                }
                if (existing == null) {
                    db.insertOrThrow("conversations", null, header)
                } else {
                    check(db.update("conversations", header, "id = ?", arrayOf(conversationId)) == 1) {
                        "Could not update restored conversation '$title'"
                    }
                    db.delete("messages", "conversation_id = ?", arrayOf(conversationId))
                }

                for (position in 0 until turns.length()) {
                    val turn = turns.optJSONObject(position)
                        ?: throw IllegalArgumentException("Backup conversation '$title' contains an invalid turn")
                    val tokens = (turn.opt("tokens") as? Number)?.toInt() ?: 0
                    val speed = (turn.opt("speed") as? Number)?.toDouble() ?: 0.0
                    require(tokens >= 0 && speed.isFinite() && speed >= 0.0) {
                        "Backup conversation '$title' contains invalid response statistics"
                    }
                    val messageId = UUID.randomUUID().toString()
                    val message = ContentValues().apply {
                        put("id", messageId)
                        put("conversation_id", conversationId)
                        put("position", position)
                        put("user_text", turn.optString("user", ""))
                        put("assistant_text", turn.optString("answer", ""))
                        put("token_count", tokens)
                        put("speed_tps", speed)
                        put("created_at", updatedAt)
                    }
                    db.insertOrThrow("messages", null, message)

                    val images = when (val value = turn.opt("images")) {
                        null, JSONObject.NULL -> when (val legacyImage = turn.opt("image")) {
                            null, JSONObject.NULL -> emptyList()
                            is String -> if (legacyImage.isBlank() || legacyImage == "null") emptyList() else listOf(legacyImage)
                            else -> throw IllegalArgumentException("Backup image data is invalid")
                        }
                        is JSONArray -> (0 until value.length()).map { imageIndex ->
                            val image = value.opt(imageIndex)
                            require(image is String && image.isNotBlank() && image != "null") {
                                "Backup image attachment $imageIndex is invalid"
                            }
                            image
                        }
                        else -> throw IllegalArgumentException("Backup image data must be an array")
                    }
                    images.forEachIndexed { imageIndex, image ->
                        insertAttachment(
                            db = db,
                            messageId = messageId,
                            type = "image",
                            data = image,
                            mimeType = "image/jpeg",
                            position = imageIndex,
                            createdPaths = createdAttachmentPaths
                        )
                    }
                }
                restored++
            }
            db.setTransactionSuccessful()
        } catch (error: Exception) {
            createdAttachmentPaths.forEach { path ->
                runCatching { attachmentStore.delete(path) }
            }
            throw error
        } finally {
            db.endTransaction()
        }
        if (restored > 0) {
            runCatching { cleanupUnreferencedAttachments() }
                .onFailure {
                    Log.e("LanternStorage", "Could not clean up replaced backup attachment files", it)
                }
        }
        return restored
    }

    fun listConversations(): List<StoredConversationSummary> {
        val result = mutableListOf<StoredConversationSummary>()
        database.readableDatabase.rawQuery(
            """
            SELECT c.id, c.title, c.created_at, c.updated_at, COUNT(m.id)
            FROM conversations c
            LEFT JOIN messages m ON m.conversation_id = c.id
            GROUP BY c.id
            ORDER BY c.updated_at DESC, c.created_at DESC, c.id ASC
            """.trimIndent(),
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    StoredConversationSummary(
                        id = cursor.getString(0),
                        title = cursor.getString(1),
                        createdAt = cursor.getLong(2),
                        updatedAt = cursor.getLong(3),
                        turnCount = cursor.getInt(4)
                    )
                )
            }
        }
        return result
    }

    fun deleteConversation(id: String): Boolean {
        val db = database.writableDatabase
        var deleted = false
        db.beginTransaction()
        try {
            deleted = db.delete("conversations", "id = ?", arrayOf(id)) > 0
            if (deleted) {
                // Clear only a pointer to this conversation; never disturb a newer selection.
                db.delete(
                    "app_state",
                    "key = ? AND value = ?",
                    arrayOf("active_conversation_id", id)
                )
                db.setTransactionSuccessful()
            }
        } finally {
            db.endTransaction()
        }

        // Reconcile against every remaining attachment row before deleting files.
        // A payload path may be shared by another conversation, so deleting the
        // paths formerly owned by this conversation directly could break that one.
        if (deleted) {
            runCatching { cleanupUnreferencedAttachments() }
                .onFailure {
                    Log.e("LanternStorage", "Could not clean up attachments after conversation deletion", it)
                }
        }
        return deleted
    }

    /**
     * An idempotent retry must match the complete original user turn, not only its text.
     * Otherwise a retry with changed/missing attachments could silently reuse a different
     * durable message and send content that no longer matches the stored conversation.
     */
    private fun verifyExistingAttachments(
        db: SQLiteDatabase,
        messageId: String,
        images: List<String>,
        audio: String?
    ) {
        // Keep only the encoded strings in this list. Decode one attachment at a
        // time below so a retry with several photos does not retain every decoded
        // payload in memory while also reading the stored copies.
        val expected = buildList {
            images.forEach { encoded -> add("image" to encoded) }
            audio?.let { encoded -> add("audio" to encoded) }
        }

        db.rawQuery(
            """
            SELECT attachment_type, position, relative_path, legacy_data,
                   mime_type, byte_size, sha256
            FROM attachments
            WHERE message_id = ?
            ORDER BY position ASC
            """.trimIndent(),
            arrayOf(messageId)
        ).use { cursor ->
            var index = 0
            while (cursor.moveToNext()) {
                check(index < expected.size) {
                    "Checkpoint retry contains unexpected stored attachments"
                }
                val (expectedType, expectedEncoded) = expected[index]
                val expectedBytes = try {
                    android.util.Base64.decode(expectedEncoded, android.util.Base64.DEFAULT)
                } catch (error: IllegalArgumentException) {
                    throw IllegalArgumentException(
                        "Checkpoint retry contains invalid attachment Base64 data",
                        error
                    )
                }
                val storedType = cursor.getString(0)
                val storedPosition = cursor.getInt(1)
                val relativePath = cursor.getString(2)
                val legacyData = cursor.getString(3)
                val storedMimeType = cursor.getString(4)
                val storedByteSize = cursor.getLong(5)
                val storedSha256 = cursor.getString(6)

                val expectedPosition = index
                val expectedMimeType = if (expectedType == "image") "image/jpeg" else "audio/wav"
                check(
                    storedType == expectedType &&
                        storedPosition == expectedPosition &&
                        storedMimeType == expectedMimeType &&
                        storedByteSize == expectedBytes.size.toLong()
                ) { "Checkpoint retry attachment metadata does not match the original message" }

                val storedBytes = when {
                    relativePath != null -> attachmentStore.readBytes(relativePath, storedSha256, storedByteSize)
                    legacyData != null -> android.util.Base64.decode(legacyData, android.util.Base64.DEFAULT)
                    else -> error("Stored attachment has no readable payload")
                }
                check(storedBytes.contentEquals(expectedBytes)) {
                    "Checkpoint retry attachment content does not match the original message"
                }
                index++
            }
            check(index == expected.size) {
                "Checkpoint retry is missing one or more original attachments"
            }
        }
    }

    private fun insertAttachmentReference(
        db: SQLiteDatabase,
        messageId: String,
        type: String,
        reference: StoredAttachmentReference,
        position: Int
    ) {
        require(type == "image" || type == "audio") { "Unsupported attachment type" }
        require(reference.relativePath.isNotBlank()) { "Attachment reference path must not be blank" }
        val values = ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("message_id", messageId)
            put("attachment_type", type)
            put("position", position)
            put("relative_path", reference.relativePath)
            putNull("legacy_data")
            put("mime_type", reference.mimeType)
            put("byte_size", reference.byteSize)
            if (reference.sha256 == null) putNull("sha256") else put("sha256", reference.sha256)
        }
        check(db.insertOrThrow("attachments", null, values) != -1L)
    }

    private fun insertAttachment(
        db: SQLiteDatabase,
        messageId: String,
        type: String,
        data: String,
        mimeType: String,
        position: Int = 0,
        createdPaths: MutableList<String>
    ) {
        val stored = attachmentStore.storeBase64(type, data, mimeType)
        createdPaths += stored.relativePath
        val values = ContentValues().apply {
            put("id", UUID.randomUUID().toString())
            put("message_id", messageId)
            put("attachment_type", type)
            put("position", position)
            put("relative_path", stored.relativePath)
            putNull("legacy_data")
            put("mime_type", stored.mimeType)
            put("byte_size", stored.byteSize)
            put("sha256", stored.sha256)
        }
        check(db.insertOrThrow("attachments", null, values) != -1L)
    }

    private data class StoredConversationHeader(
        val id: String,
        val title: String,
        val createdAt: Long,
        val updatedAt: Long,
        val systemPrompt: String,
        val promptPresetId: String?
    )
}

internal data class StoredConversation(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val systemPrompt: String = "",
    val promptPresetId: String? = null,
    val turns: List<StoredTurn>
)

internal data class StoredTurn(
    val user: String,
    val answer: String = "",
    val tokenCount: Int = 0,
    val speedTps: Double = 0.0,
    val images: List<String> = emptyList(),
    val audio: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val id: String = UUID.randomUUID().toString(),
    val imageReferences: List<StoredAttachmentReference> = emptyList(),
    val audioReference: StoredAttachmentReference? = null
)

internal data class StoredConversationSummary(
    val id: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val turnCount: Int
)

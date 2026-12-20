package com.localchat.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LegacyConversationMigrationTest {
    private lateinit var context: Context
    private lateinit var database: LanternDatabase
    private lateinit var attachmentStore: AttachmentStore

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(LanternDatabase.DATABASE_NAME)
        File(context.filesDir, "attachments").deleteRecursively()
        database = LanternDatabase(context)
        attachmentStore = AttachmentStore(context)
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase(LanternDatabase.DATABASE_NAME)
        File(context.filesDir, "attachments").deleteRecursively()
    }

    @Test
    fun migrationImportsHistoryAttachmentsAndActivePointerOnlyOnce() {
        val turns = JSONArray().put(
            JSONObject()
                .put("user", "Legacy question")
                .put("answer", "Legacy answer")
                .put("tokens", 7)
                .put("speed", 2.5)
                .put("images", JSONArray().put("AQID"))
        )
        val preferences = mapOf(
            "history" to JSONObject().put(
                "Legacy chat",
                JSONObject().put("turns", turns)
            ).toString(),
            "history_times" to JSONObject().put("Legacy chat", 1234L).toString(),
            "current_chat" to turns.toString(),
            "system_prompt" to "Legacy system prompt"
        )
        val originalHistory = preferences.getValue("history")

        val result = LegacyConversationMigration.migrate(database, preferences, attachmentStore)

        assertFalse(result.alreadyMigrated)
        assertEquals(1, result.conversationsImported)
        assertEquals(1, result.messagesImported)
        assertEquals(1, result.attachmentsPreserved)
        assertEquals(originalHistory, preferences["history"])

        val conversation = database.readableDatabase.rawQuery(
            "SELECT id, title, created_at, system_prompt, legacy_key FROM conversations",
            null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            listOf(
                cursor.getString(0),
                cursor.getString(1),
                cursor.getLong(2).toString(),
                cursor.getString(3),
                cursor.getString(4)
            )
        }
        assertEquals("Legacy chat", conversation[1])
        assertEquals("1234", conversation[2])
        assertEquals("Legacy system prompt", conversation[3])
        assertEquals("history:Legacy chat", conversation[4])
        assertEquals(conversation[0], appState("active_conversation_id"))

        val attachment = database.readableDatabase.rawQuery(
            "SELECT relative_path, byte_size, sha256 FROM attachments",
            null
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            Triple(cursor.getString(0), cursor.getLong(1), cursor.getString(2))
        }
        assertEquals(3L, attachment.second)
        assertArrayEquals(byteArrayOf(1, 2, 3), attachmentStore.readBytes(
            attachment.first,
            attachment.third,
            attachment.second
        ))

        val repeated = LegacyConversationMigration.migrate(database, preferences, attachmentStore)
        assertTrue(repeated.alreadyMigrated)
        assertEquals(0, repeated.conversationsImported)
        assertEquals(0, repeated.messagesImported)
        assertEquals(1, countRows("conversations"))
        assertEquals(1, countRows("messages"))
        assertEquals(1, countRows("attachments"))
    }

    @Test
    fun failedAttachmentImportRollsBackRowsAndFilesAndCanBeRetried() {
        val turns = JSONArray()
            .put(
                JSONObject()
                    .put("user", "First turn")
                    .put("answer", "Saved before failure")
                    .put("images", JSONArray().put("AQID"))
            )
            .put(
                JSONObject()
                    .put("user", "Second turn")
                    .put("answer", "Triggers failure")
                    .put("images", JSONArray().put("===="))
            )
        val preferences = mutableMapOf<String, Any>(
            "history" to JSONObject().put(
                "Recoverable chat",
                JSONObject().put("turns", turns)
            ).toString(),
            "history_times" to JSONObject().put("Recoverable chat", 5678L).toString(),
            "current_chat" to "[]",
            "system_prompt" to "Keep this prompt"
        )
        val originalHistory = preferences.getValue("history")

        val failure = runCatching {
            LegacyConversationMigration.migrate(database, preferences, attachmentStore)
        }.exceptionOrNull()

        assertNotNull(failure)
        assertEquals(originalHistory, preferences["history"])
        assertEquals(0, countRows("conversations"))
        assertEquals(0, countRows("messages"))
        assertEquals(0, countRows("attachments"))
        assertNull(appState("legacy_conversations_v1"))
        assertNull(appState("active_conversation_id"))
        assertTrue(
            File(context.filesDir, "attachments").listFiles().orEmpty().isEmpty()
        )

        turns.getJSONObject(1).put("images", JSONArray().put("BAUG"))
        preferences["history"] = JSONObject().put(
            "Recoverable chat",
            JSONObject().put("turns", turns)
        ).toString()

        val retry = LegacyConversationMigration.migrate(database, preferences, attachmentStore)

        assertFalse(retry.alreadyMigrated)
        assertEquals(1, retry.conversationsImported)
        assertEquals(2, retry.messagesImported)
        assertEquals(2, retry.attachmentsPreserved)
        assertEquals(1, countRows("conversations"))
        assertEquals(2, countRows("messages"))
        assertEquals(2, countRows("attachments"))
        assertNotNull(appState("legacy_conversations_v1"))
        assertEquals("Keep this prompt", database.readableDatabase.rawQuery(
            "SELECT system_prompt FROM conversations",
            null
        ).use { cursor -> cursor.moveToFirst(); cursor.getString(0) })
    }

    private fun countRows(table: String): Int =
        database.readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null)
            .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }

    private fun appState(key: String): String? =
        database.readableDatabase.rawQuery(
            "SELECT value FROM app_state WHERE key = ?",
            arrayOf(key)
        ).use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }
}

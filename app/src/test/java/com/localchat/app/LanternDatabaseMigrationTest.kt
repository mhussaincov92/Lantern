package com.localchat.app

import android.content.ContentValues
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.content.Context
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class LanternDatabaseMigrationTest {
    private lateinit var context: Context
    private var database: LanternDatabase? = null

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        context.deleteDatabase(LanternDatabase.DATABASE_NAME)
    }

    @After
    fun tearDown() {
        database?.close()
        database = null
        context.deleteDatabase(LanternDatabase.DATABASE_NAME)
    }

    @Test
    fun enablesWriteAheadLoggingForConcurrentConversationReads() {
        database = LanternDatabase(context)
        assertTrue(database!!.writableDatabase.isWriteAheadLoggingEnabled)
    }

    @Test
    fun configuresDurableWalTransactionsAndBoundedBusyWait() {
        database = LanternDatabase(context)
        val db = database!!.writableDatabase

        val journalMode = db.rawQuery("PRAGMA journal_mode", null)
            .use { cursor -> cursor.moveToFirst(); cursor.getString(0).lowercase() }
        val synchronous = db.rawQuery("PRAGMA synchronous", null)
            .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
        val busyTimeout = db.rawQuery("PRAGMA busy_timeout", null)
            .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }

        assertEquals("wal", journalMode)
        assertEquals(2, synchronous) // SQLite FULL synchronous mode.
        assertEquals(5000, busyTimeout)
    }

    @Test
    fun versionOneUpgradePreservesRowsAndAssignsAttachmentPositionsInRowOrder() {
        createVersionOneDatabase()

        database = LanternDatabase(context)
        val db = database!!.writableDatabase

        assertEquals(LanternDatabase.DATABASE_VERSION, db.version)
        assertEquals(
            listOf("image-first", "image-second"),
            db.rawQuery(
                "SELECT id FROM attachments WHERE message_id = ? ORDER BY position",
                arrayOf("message-1")
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getString(0))
                }
            }
        )
        assertEquals(
            listOf(0, 1),
            db.rawQuery(
                "SELECT position FROM attachments WHERE message_id = ? ORDER BY position",
                arrayOf("message-1")
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(cursor.getInt(0))
                }
            }
        )
        assertEquals(
            1,
            db.rawQuery("SELECT COUNT(*) FROM conversations WHERE id = 'conversation-1'", null)
                .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
        )
        assertEquals(
            1,
            db.rawQuery("SELECT COUNT(*) FROM messages WHERE id = 'message-1'", null)
                .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
        )
        assertEquals(
            0,
            db.rawQuery("PRAGMA foreign_key_check", null).use { cursor -> cursor.count }
        )

        // Version 1 had no table CHECK constraint; the v1→v2 migration must
        // install triggers that preserve the exactly-one-storage-location rule.
        val invalidStorage = ContentValues().apply {
            put("id", "invalid-storage")
            put("message_id", "message-1")
            put("attachment_type", "image")
            put("position", 2)
            putNull("relative_path")
            putNull("legacy_data")
            put("mime_type", "image/jpeg")
            put("byte_size", 0)
        }
        assertNotNull(runCatching {
            db.insertOrThrow("attachments", null, invalidStorage)
        }.exceptionOrNull())

        db.delete("messages", "id = ?", arrayOf("message-1"))
        assertEquals(
            0,
            db.rawQuery("SELECT COUNT(*) FROM attachments", null)
                .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
        )
    }

    @Test
    fun foreignKeysRejectOrphanAttachmentsAndCascadeConversationDeletion() {
        database = LanternDatabase(context)
        val db = database!!.writableDatabase

        val orphan = ContentValues().apply {
            put("id", "orphan-attachment")
            put("message_id", "missing-message")
            put("attachment_type", "image")
            put("position", 0)
            put("relative_path", "attachments/00000000-0000-0000-0000-000000000001.jpg")
            putNull("legacy_data")
            put("mime_type", "image/jpeg")
            put("byte_size", 3)
            put("sha256", "abc")
        }
        val failure = runCatching { db.insertOrThrow("attachments", null, orphan) }.exceptionOrNull()
        assertNotNull(failure)
        assertTrue(failure is SQLiteConstraintException || failure is SQLiteException)

        val conversation = ContentValues().apply {
            put("id", "conversation-1")
            put("title", "Cascade test")
            put("created_at", 1L)
            put("updated_at", 2L)
            put("system_prompt", "")
        }
        db.insertOrThrow("conversations", null, conversation)

        val message = ContentValues().apply {
            put("id", "message-1")
            put("conversation_id", "conversation-1")
            put("position", 0)
            put("user_text", "Question")
            put("assistant_text", "Answer")
            put("token_count", 0)
            put("speed_tps", 0.0)
            put("created_at", 3L)
        }
        db.insertOrThrow("messages", null, message)

        val attachment = orphan.apply { put("message_id", "message-1"); put("id", "valid-attachment") }
        db.insertOrThrow("attachments", null, attachment)
        assertEquals(
            0,
            db.rawQuery("PRAGMA foreign_key_check", null).use { cursor -> cursor.count }
        )

        db.delete("conversations", "id = ?", arrayOf("conversation-1"))
        assertEquals(
            0,
            db.rawQuery("SELECT COUNT(*) FROM messages", null)
                .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
        )
        assertEquals(
            0,
            db.rawQuery("SELECT COUNT(*) FROM attachments", null)
                .use { cursor -> cursor.moveToFirst(); cursor.getInt(0) }
        )
        assertFalse(db.rawQuery("PRAGMA foreign_key_check", null).use { it.moveToFirst() })
    }

    private fun createVersionOneDatabase() {
        val file = context.getDatabasePath(LanternDatabase.DATABASE_NAME)
        file.parentFile?.let { parent ->
            if (!parent.exists()) assertTrue(parent.mkdirs())
        }
        val db = SQLiteDatabase.openOrCreateDatabase(file, null)
        try {
            db.execSQL("PRAGMA foreign_keys = ON")
            db.execSQL(
                """
                CREATE TABLE conversations (
                    id TEXT PRIMARY KEY NOT NULL,
                    title TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    system_prompt TEXT NOT NULL DEFAULT '',
                    prompt_preset_id TEXT,
                    legacy_key TEXT UNIQUE
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE messages (
                    id TEXT PRIMARY KEY NOT NULL,
                    conversation_id TEXT NOT NULL,
                    position INTEGER NOT NULL,
                    user_text TEXT NOT NULL,
                    assistant_text TEXT NOT NULL DEFAULT '',
                    token_count INTEGER NOT NULL DEFAULT 0,
                    speed_tps REAL NOT NULL DEFAULT 0,
                    created_at INTEGER NOT NULL,
                    FOREIGN KEY (conversation_id) REFERENCES conversations(id) ON DELETE CASCADE,
                    UNIQUE (conversation_id, position)
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE attachments (
                    id TEXT PRIMARY KEY NOT NULL,
                    message_id TEXT NOT NULL,
                    attachment_type TEXT NOT NULL CHECK (attachment_type IN ('image', 'audio')),
                    relative_path TEXT,
                    legacy_data TEXT,
                    mime_type TEXT NOT NULL,
                    byte_size INTEGER NOT NULL DEFAULT 0,
                    sha256 TEXT,
                    FOREIGN KEY (message_id) REFERENCES messages(id) ON DELETE CASCADE
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE app_state (
                    key TEXT PRIMARY KEY NOT NULL,
                    value TEXT NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX index_messages_conversation_position ON messages(conversation_id, position)")
            db.execSQL("CREATE INDEX index_conversations_updated_at ON conversations(updated_at DESC)")
            db.execSQL("CREATE INDEX index_attachments_message ON attachments(message_id)")

            db.execSQL(
                """
                INSERT INTO conversations(id, title, created_at, updated_at)
                VALUES ('conversation-1', 'Legacy', 1, 2)
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO messages(id, conversation_id, position, user_text, assistant_text, created_at)
                VALUES ('message-1', 'conversation-1', 0, 'Question', 'Answer', 3)
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO attachments(id, message_id, attachment_type, legacy_data, mime_type, byte_size, sha256)
                VALUES ('image-first', 'message-1', 'image', 'AQID', 'image/jpeg', 3, 'first')
                """.trimIndent()
            )
            db.execSQL(
                """
                INSERT INTO attachments(id, message_id, attachment_type, legacy_data, mime_type, byte_size, sha256)
                VALUES ('image-second', 'message-1', 'image', 'BAUG', 'image/jpeg', 3, 'second')
                """.trimIndent()
            )
            db.version = 1
        } finally {
            db.close()
        }
    }
}

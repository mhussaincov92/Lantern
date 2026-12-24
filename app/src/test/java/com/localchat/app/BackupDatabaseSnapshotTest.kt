package com.localchat.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackupDatabaseSnapshotTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun copiesCommittedRowsSchemaIndexesAndTriggersWithoutChangingLiveDatabase() {
        val helper = LanternDatabase(context)
        val source = helper.writableDatabase
        source.execSQL(
            "INSERT INTO conversations(id, title, created_at, updated_at) VALUES(?, ?, ?, ?)",
            arrayOf("conversation-1", "Saved chat", 10L, 20L)
        )
        source.execSQL(
            """
            INSERT INTO messages(
                id, conversation_id, position, user_text, assistant_text,
                token_count, speed_tps, created_at
            ) VALUES(?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf("message-1", "conversation-1", 0, "Hello", "Hi", 2, 1.5, 30L)
        )
        source.execSQL(
            """
            INSERT INTO attachments(
                id, message_id, attachment_type, position, relative_path,
                legacy_data, mime_type, byte_size, sha256
            ) VALUES(?, ?, ?, ?, ?, NULL, ?, ?, ?)
            """.trimIndent(),
            arrayOf(
                "attachment-1", "message-1", "image", 0,
                "attachments/00000000-0000-0000-0000-000000000001.jpg",
                "image/jpeg", 4L, "abcd"
            )
        )
        source.execSQL(
            "INSERT INTO app_state(key, value) VALUES(?, ?)",
            arrayOf("active_conversation_id", "conversation-1")
        )
        source.execSQL(
            """
            CREATE TRIGGER snapshot_test_trigger
            BEFORE INSERT ON app_state
            WHEN NEW.key = 'blocked'
            BEGIN
                SELECT RAISE(ABORT, 'blocked by snapshot test trigger');
            END
            """.trimIndent()
        )

        val snapshot = File(context.cacheDir, "snapshot-${System.nanoTime()}.db")
        try {
            BackupDatabaseSnapshot.create(source, snapshot)
            assertTrue(snapshot.isFile)

            SQLiteDatabase.openDatabase(
                snapshot.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { database ->
                assertEquals(LanternDatabase.DATABASE_VERSION, database.version)
                database.rawQuery(
                    "SELECT title FROM conversations WHERE id = ?",
                    arrayOf("conversation-1")
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals("Saved chat", cursor.getString(0))
                }
                database.rawQuery(
                    "SELECT relative_path, byte_size FROM attachments WHERE id = ?",
                    arrayOf("attachment-1")
                ).use { cursor ->
                    assertTrue(cursor.moveToFirst())
                    assertEquals(
                        "attachments/00000000-0000-0000-0000-000000000001.jpg",
                        cursor.getString(0)
                    )
                    assertEquals(4L, cursor.getLong(1))
                }
                database.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'index' AND name = ?",
                    arrayOf("index_messages_conversation_position")
                ).use { assertTrue(it.moveToFirst()) }
                database.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type = 'trigger' AND name = ?",
                    arrayOf("snapshot_test_trigger")
                ).use { assertTrue(it.moveToFirst()) }
            }

            // Exercise the copied trigger through a separate writable handle.
            // The read-only handle above remains dedicated to snapshot verification.
            SQLiteDatabase.openDatabase(
                snapshot.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE
            ).use { writableSnapshot ->
                try {
                    writableSnapshot.execSQL(
                        "INSERT INTO app_state(key, value) VALUES('blocked', 'no')"
                    )
                    throw AssertionError("Expected the copied trigger to reject the insert")
                } catch (_: android.database.sqlite.SQLiteConstraintException) {
                    // The copied trigger, rather than read-only mode, rejected the write.
                }
            }

            SQLiteDatabase.openDatabase(
                snapshot.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { database ->
                database.rawQuery("PRAGMA integrity_check", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("ok", it.getString(0))
                }
                database.rawQuery("PRAGMA foreign_key_check", null).use {
                    assertFalse(it.moveToFirst())
                }
            }
                database.rawQuery("PRAGMA integrity_check", null).use {
                    assertTrue(it.moveToFirst())
                    assertEquals("ok", it.getString(0))
                }
                database.rawQuery("PRAGMA foreign_key_check", null).use {
                    assertFalse(it.moveToFirst())
                }
            }

            source.rawQuery(
                "SELECT COUNT(*) FROM messages WHERE id = ?",
                arrayOf("message-1")
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(1, it.getInt(0))
            }
        } finally {
            snapshot.delete()
            helper.close()
        }
    }

    @Test
    fun rejectsAnExistingDestinationWithoutOverwritingIt() {
        val helper = LanternDatabase(context)
        val destination = File(context.cacheDir, "occupied-${System.nanoTime()}.db")
        destination.writeText("keep me")
        try {
            try {
                BackupDatabaseSnapshot.create(helper.writableDatabase, destination)
                throw AssertionError("Expected an existing destination to be rejected")
            } catch (_: IllegalArgumentException) {
                assertEquals("keep me", destination.readText())
            }
        } finally {
            destination.delete()
            helper.close()
        }
    }
}

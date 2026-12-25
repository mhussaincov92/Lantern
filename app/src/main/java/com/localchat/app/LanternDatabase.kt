package com.localchat.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.os.Build

/**
 * Durable storage for Lantern conversations and their attachment metadata.
 *
 * The legacy import runs during startup. The repository owns live conversation
 * persistence; SharedPreferences remains the source for application settings.
 */
internal class LanternDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    init {
        // Conversation checkpoints are written while history and accessibility
        // surfaces may be reading. WAL lets readers keep a stable snapshot
        // without waiting for each short response-checkpoint transaction.
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        // These are per-connection PRAGMAs. Use the platform API that applies
        // them to every pooled connection on Android 11+, and consume the query
        // result on older Android releases (execSQL rejects row-returning PRAGMAs).
        applyPerConnectionPragma(db, "PRAGMA busy_timeout = 5000")
        // Prefer durable committed messages across sudden power loss. WAL still
        // allows history readers to keep a stable snapshot during checkpoints.
        applyPerConnectionPragma(db, "PRAGMA synchronous = FULL")
    }

    private fun applyPerConnectionPragma(db: SQLiteDatabase, statement: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            db.execPerConnectionSQL(statement, null)
        } else {
            db.rawQuery(statement, null).use { cursor -> cursor.moveToFirst() }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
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
                FOREIGN KEY (conversation_id) REFERENCES conversations(id)
                    ON DELETE CASCADE,
                UNIQUE (conversation_id, position)
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE attachments (
                id TEXT PRIMARY KEY NOT NULL,
                message_id TEXT NOT NULL,
                attachment_type TEXT NOT NULL
                    CHECK (attachment_type IN ('image', 'audio')),
                position INTEGER NOT NULL DEFAULT 0,
                relative_path TEXT,
                legacy_data TEXT,
                mime_type TEXT NOT NULL,
                byte_size INTEGER NOT NULL DEFAULT 0,
                sha256 TEXT,
                CHECK ((relative_path IS NOT NULL AND legacy_data IS NULL) OR
                       (relative_path IS NULL AND legacy_data IS NOT NULL)),
                FOREIGN KEY (message_id) REFERENCES messages(id)
                    ON DELETE CASCADE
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

        db.execSQL(
            "CREATE INDEX index_messages_conversation_position " +
                "ON messages(conversation_id, position)"
        )
        db.execSQL(
            "CREATE INDEX index_conversations_updated_at " +
                "ON conversations(updated_at DESC)"
        )
        db.execSQL(
            "CREATE INDEX index_attachments_message " +
                "ON attachments(message_id)"
        )
        db.execSQL(
            "CREATE UNIQUE INDEX index_attachments_message_position " +
                "ON attachments(message_id, position)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        var version = oldVersion
        if (version < 2) {
            db.execSQL("ALTER TABLE attachments ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            db.execSQL(
                """
                UPDATE attachments
                SET position = (
                    SELECT COUNT(*)
                    FROM attachments AS earlier
                    WHERE earlier.message_id = attachments.message_id
                      AND earlier.rowid < attachments.rowid
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE UNIQUE INDEX index_attachments_message_position " +
                    "ON attachments(message_id, position)"
            )
            db.execSQL(
                """
                CREATE TRIGGER attachments_storage_insert
                BEFORE INSERT ON attachments
                WHEN (NEW.relative_path IS NULL) = (NEW.legacy_data IS NULL)
                BEGIN
                    SELECT RAISE(ABORT, 'Attachment must have exactly one storage location');
                END
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TRIGGER attachments_storage_update
                BEFORE UPDATE OF relative_path, legacy_data ON attachments
                WHEN (NEW.relative_path IS NULL) = (NEW.legacy_data IS NULL)
                BEGIN
                    SELECT RAISE(ABORT, 'Attachment must have exactly one storage location');
                END
                """.trimIndent()
            )
            version = 2
        }
        if (version != newVersion) {
            throw IllegalStateException(
                "No Lantern database migration is defined from version $version to $newVersion"
            )
        }
    }

    companion object {
        const val DATABASE_NAME = "lantern.db"
        const val DATABASE_VERSION = 2
    }
}

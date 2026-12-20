package com.localchat.app

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Durable storage for Lantern conversations and their attachment metadata.
 *
 * This database is introduced separately from the legacy SharedPreferences store.
 * It is not wired into the UI yet; migration and read/write integration follow in
 * separate, verifiable changes.
 */
internal class LanternDatabase(context: Context) : SQLiteOpenHelper(
    context.applicationContext,
    DATABASE_NAME,
    null,
    DATABASE_VERSION
) {
    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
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
                relative_path TEXT,
                legacy_data TEXT,
                mime_type TEXT NOT NULL,
                byte_size INTEGER NOT NULL DEFAULT 0,
                sha256 TEXT,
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
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException(
            "No Lantern database migration is defined from version $oldVersion to $newVersion"
        )
    }

    companion object {
        const val DATABASE_NAME = "lantern.db"
        const val DATABASE_VERSION = 1
    }
}

package com.localchat.app

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.io.IOException

/**
 * Creates an independent, transactionally consistent SQLite snapshot.
 *
 * Android's bundled SQLite version varies across API 26+ devices, so this
 * avoids VACUUM INTO and the native sqlite3 backup API. The current Lantern
 * schema is copied from sqlite_master, then rows are copied with their SQLite
 * storage types preserved. Indexes and triggers are recreated after rows.
 *
 * The source transaction is exclusive for the duration of the copy, preventing
 * writes from slipping between table reads. The live database is never changed.
 * The destination must be a new file in an existing private staging directory.
 */
internal object BackupDatabaseSnapshot {
    @Throws(Exception::class)
    fun create(source: SQLiteDatabase, destination: File): File {
        require(destination.isAbsolute) { "Snapshot destination must be an absolute path" }
        val parent = destination.parentFile
            ?: throw IllegalArgumentException("Snapshot destination has no parent directory")
        require(parent.isDirectory) { "Snapshot staging directory does not exist" }
        require(!destination.exists()) { "Snapshot destination already exists" }

        val target = try {
            SQLiteDatabase.openDatabase(
                destination.absolutePath,
                null,
                SQLiteDatabase.OPEN_READWRITE or SQLiteDatabase.CREATE_IF_NECESSARY
            )
        } catch (error: Exception) {
            destination.delete()
            throw error
        }

        var sourceTransaction = false
        var targetTransaction = false
        var completed = false
        try {
            // Check foreign keys after all rows are copied; schema name order
            // does not guarantee parent tables precede child tables.
            target.setForeignKeyConstraintsEnabled(false)
            target.beginTransaction()
            targetTransaction = true

            source.beginTransaction()
            sourceTransaction = true

            val schema = readSchema(source)
            val tables = schema.filter { it.type == "table" }
            val otherObjects = schema.filter { it.type != "table" }

            tables.forEach { target.execSQL(it.sql) }
            tables.forEach { table -> copyRows(source, target, table.name) }
            otherObjects.forEach { target.execSQL(it.sql) }

            target.version = source.version
            target.setTransactionSuccessful()
            target.endTransaction()
            targetTransaction = false

            target.setForeignKeyConstraintsEnabled(true)
            verifyIntegrity(target)

            source.setTransactionSuccessful()
            source.endTransaction()
            sourceTransaction = false
            completed = true
            return destination
        } finally {
            if (targetTransaction) runCatching { target.endTransaction() }
            if (sourceTransaction) runCatching { source.endTransaction() }
            target.close()
            if (!completed && destination.exists() && !destination.delete()) {
                throw IOException("Could not discard incomplete SQLite snapshot")
            }
        }
    }

    private data class SchemaObject(val type: String, val name: String, val sql: String)

    private fun readSchema(source: SQLiteDatabase): List<SchemaObject> =
        source.rawQuery(
            """
            SELECT type, name, sql
            FROM sqlite_master
            WHERE sql IS NOT NULL
              AND name NOT LIKE 'sqlite_%'
              AND name != 'android_metadata'
              AND type IN ('table', 'index', 'trigger', 'view')
            ORDER BY CASE type
                WHEN 'table' THEN 0
                WHEN 'view' THEN 1
                WHEN 'index' THEN 2
                WHEN 'trigger' THEN 3
                ELSE 4
            END, name
            """.trimIndent(),
            null
        ).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(SchemaObject(cursor.getString(0), cursor.getString(1), cursor.getString(2)))
                }
            }
        }

    private fun copyRows(source: SQLiteDatabase, target: SQLiteDatabase, tableName: String) {
        val quotedName = "\"" + tableName.replace("\"", "\"\"") + "\""
        source.rawQuery("SELECT * FROM $quotedName", null).use { cursor ->
            val columns = cursor.columnNames
            while (cursor.moveToNext()) {
                val values = ContentValues(columns.size)
                columns.forEachIndexed { index, column ->
                    when (cursor.getType(index)) {
                        Cursor.FIELD_TYPE_NULL -> values.putNull(column)
                        Cursor.FIELD_TYPE_INTEGER -> values.put(column, cursor.getLong(index))
                        Cursor.FIELD_TYPE_FLOAT -> values.put(column, cursor.getDouble(index))
                        Cursor.FIELD_TYPE_BLOB -> values.put(column, cursor.getBlob(index))
                        Cursor.FIELD_TYPE_STRING -> values.put(column, cursor.getString(index))
                        else -> throw IOException("Unsupported SQLite value type in table $tableName")
                    }
                }
                target.insertOrThrow(tableName, null, values)
            }
        }
    }

    private fun verifyIntegrity(database: SQLiteDatabase) {
        database.rawQuery("PRAGMA integrity_check", null).use { cursor ->
            if (!cursor.moveToFirst() || cursor.getString(0) != "ok" || cursor.moveToNext()) {
                throw IOException("SQLite snapshot failed its integrity check")
            }
        }
        database.rawQuery("PRAGMA foreign_key_check", null).use { cursor ->
            if (cursor.moveToFirst()) throw IOException("SQLite snapshot contains a foreign-key violation")
        }
    }
}

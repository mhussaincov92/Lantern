package com.localchat.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupArchiveTest {
    private val database = "SQLite database snapshot".toByteArray()
    private val settings = """{"url":"http://localhost:11434","model":"example"}""".toByteArray()

    @Test
    fun writesManifestAndPayloadsWithoutBufferingWholeSources() {
        val output = ByteArrayOutputStream()
        val manifest = BackupArchive.write(
            sources = listOf(
                source(BackupArchive.SETTINGS_ENTRY, settings),
                source(BackupArchive.DATABASE_ENTRY, database)
            ),
            output = output,
            appVersion = "1.4.0",
            databaseSchemaVersion = 2,
            createdAtEpochMs = 1_800_000_000_000
        )

        assertEquals(2, manifest.entries.size)
        assertEquals(
            listOf(BackupArchive.DATABASE_ENTRY, BackupArchive.SETTINGS_ENTRY),
            manifest.entries.map { it.name }
        )

        val zipEntries = mutableMapOf<String, ByteArray>()
        ZipInputStream(ByteArrayInputStream(output.toByteArray())).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                zipEntries[entry.name] = zip.readBytes()
                zip.closeEntry()
            }
        }

        assertEquals(
            setOf(
                BackupArchive.MANIFEST_ENTRY,
                BackupArchive.DATABASE_ENTRY,
                BackupArchive.SETTINGS_ENTRY
            ),
            zipEntries.keys
        )
        assertArrayEquals(database, zipEntries.getValue(BackupArchive.DATABASE_ENTRY))
        assertArrayEquals(settings, zipEntries.getValue(BackupArchive.SETTINGS_ENTRY))

        val json = JSONObject(zipEntries.getValue(BackupArchive.MANIFEST_ENTRY).toString(Charsets.UTF_8))
        assertEquals(BackupArchive.FORMAT_VERSION, json.getInt("format_version"))
        assertEquals("1.4.0", json.getString("app_version"))
        assertEquals(2, json.getInt("database_schema_version"))
        assertEquals(1_800_000_000_000, json.getLong("created_at_epoch_ms"))
        assertEquals(2, json.getJSONArray("entries").length())
        assertTrue(manifest.entries.all { it.sha256.matches(Regex("^[0-9a-f]{64}$")) })
    }

    @Test
    fun includesOnlyManagedAttachmentNames() {
        val attachment = ByteArray(4096) { (it % 251).toByte() }
        val output = ByteArrayOutputStream()
        val manifest = BackupArchive.write(
            sources = listOf(
                source(BackupArchive.DATABASE_ENTRY, database),
                source(BackupArchive.SETTINGS_ENTRY, settings),
                source("attachments/123e4567-e89b-12d3-a456-426614174000.jpg", attachment)
            ),
            output = output,
            appVersion = "1.4.0",
            databaseSchemaVersion = 2,
            createdAtEpochMs = 100
        )

        assertEquals(3, manifest.entries.size)
        assertEquals(attachment.size.toLong(), manifest.entries.single { it.name.startsWith("attachments/") }.byteSize)
    }

    @Test
    fun rejectsDuplicateMissingAndUnapprovedEntries() {
        val duplicate = runCatching {
            BackupArchive.write(
                listOf(
                    source(BackupArchive.DATABASE_ENTRY, database),
                    source(BackupArchive.DATABASE_ENTRY, database),
                    source(BackupArchive.SETTINGS_ENTRY, settings)
                ),
                ByteArrayOutputStream(),
                "1.4.0",
                2,
                100
            )
        }.exceptionOrNull()
        assertTrue(duplicate is IllegalArgumentException)

        val missingDatabase = runCatching {
            BackupArchive.write(
                listOf(source(BackupArchive.SETTINGS_ENTRY, settings)),
                ByteArrayOutputStream(),
                "1.4.0",
                2,
                100
            )
        }.exceptionOrNull()
        assertTrue(missingDatabase is IllegalArgumentException)

        val traversal = runCatching {
            BackupArchive.write(
                listOf(
                    source(BackupArchive.DATABASE_ENTRY, database),
                    source(BackupArchive.SETTINGS_ENTRY, settings),
                    source("attachments/../private.txt", byteArrayOf(1))
                ),
                ByteArrayOutputStream(),
                "1.4.0",
                2,
                100
            )
        }.exceptionOrNull()
        assertTrue(traversal is IllegalArgumentException)
    }

    @Test
    fun failsIfSourceChangesBetweenManifestAndZipPasses() {
        var opens = 0
        val changing = BackupArchive.Source(BackupArchive.DATABASE_ENTRY) {
            opens++
            ByteArrayInputStream(if (opens == 1) database else "changed database".toByteArray())
        }

        val failure = runCatching {
            BackupArchive.write(
                sources = listOf(changing, source(BackupArchive.SETTINGS_ENTRY, settings)),
                output = ByteArrayOutputStream(),
                appVersion = "1.4.0",
                databaseSchemaVersion = 2,
                createdAtEpochMs = 100
            )
        }.exceptionOrNull()

        assertTrue(failure is IllegalStateException)
        assertEquals(2, opens)
    }

    @Test
    fun doesNotCloseCallerOwnedOutputStream() {
        var closed = false
        val output = object : ByteArrayOutputStream() {
            override fun close() {
                closed = true
                super.close()
            }
        }

        BackupArchive.write(
            sources = listOf(
                source(BackupArchive.DATABASE_ENTRY, database),
                source(BackupArchive.SETTINGS_ENTRY, settings)
            ),
            output = output,
            appVersion = "1.4.0",
            databaseSchemaVersion = 2,
            createdAtEpochMs = 100
        )

        assertFalse(closed)
        assertTrue(output.size() > 0)
    }

    private fun source(name: String, bytes: ByteArray) =
        BackupArchive.Source(name) { ByteArrayInputStream(bytes) }
}

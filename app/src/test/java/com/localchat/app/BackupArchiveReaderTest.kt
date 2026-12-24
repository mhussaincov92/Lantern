package com.localchat.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class BackupArchiveReaderTest {
    private val context = RuntimeEnvironment.getApplication()
    private val database = "snapshot bytes".toByteArray()
    private val settings = """{"model":"example"}""".toByteArray()
    private val attachmentName = "attachments/123e4567-e89b-12d3-a456-426614174000.jpg"
    private val attachment = byteArrayOf(1, 2, 3, 4, 5)

    @Test
    fun extractsAllPayloadsAndReturnsValidatedManifest() {
        val directory = stagingDirectory()
        try {
            val manifest = BackupArchiveReader.extract(ByteArrayInputStream(validArchive()), directory)
            assertEquals(3, manifest.entries.size)
            assertArrayEquals(database, File(directory, BackupArchive.DATABASE_ENTRY).readBytes())
            assertArrayEquals(settings, File(directory, BackupArchive.SETTINGS_ENTRY).readBytes())
            assertArrayEquals(attachment, File(directory, attachmentName).readBytes())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsDuplicateManifestPaths() {
        val manifest = manifestJson(
            listOf(
                digest(BackupArchive.DATABASE_ENTRY, database),
                digest(BackupArchive.SETTINGS_ENTRY, settings),
                digest(BackupArchive.DATABASE_ENTRY, database)
            )
        )
        val directory = stagingDirectory()
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(ByteArrayInputStream(zipOf(manifest, emptyMap())), directory)
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsUnknownZipEntriesAndRemovesPreviouslyExtractedFiles() {
        val directory = stagingDirectory()
        val manifest = manifestJson(
            listOf(
                digest(BackupArchive.DATABASE_ENTRY, database),
                digest(BackupArchive.SETTINGS_ENTRY, settings)
            )
        )
        val archive = zipOf(
            manifest,
            mapOf(
                BackupArchive.DATABASE_ENTRY to database,
                BackupArchive.SETTINGS_ENTRY to settings,
                "unexpected.txt" to byteArrayOf(9)
            )
        )
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(ByteArrayInputStream(archive), directory)
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertFalse(File(directory, BackupArchive.DATABASE_ENTRY).exists())
            assertFalse(File(directory, BackupArchive.SETTINGS_ENTRY).exists())
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsPayloadChecksumMismatchAndCleansStagedFiles() {
        val directory = stagingDirectory()
        val manifest = manifestJson(
            listOf(
                digest(BackupArchive.DATABASE_ENTRY, database),
                digest(BackupArchive.SETTINGS_ENTRY, settings)
            )
        )
        val archive = zipOf(
            manifest,
            mapOf(
                BackupArchive.DATABASE_ENTRY to "tampered".toByteArray(),
                BackupArchive.SETTINGS_ENTRY to settings
            )
        )
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(ByteArrayInputStream(archive), directory)
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsTraversalInManifestBeforeCreatingFiles() {
        val manifest = manifestJson(
            listOf(
                digest(BackupArchive.DATABASE_ENTRY, database),
                digest(BackupArchive.SETTINGS_ENTRY, settings),
                digest("attachments/../escape.jpg", attachment)
            )
        )
        val directory = stagingDirectory()
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(ByteArrayInputStream(zipOf(manifest, emptyMap())), directory)
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsUnknownManifestFields() {
        val entries = JSONArray()
            .put(JSONObject()
                .put("name", BackupArchive.DATABASE_ENTRY)
                .put("byte_size", database.size)
                .put("sha256", digest(BackupArchive.DATABASE_ENTRY, database).sha256))
            .put(JSONObject()
                .put("name", BackupArchive.SETTINGS_ENTRY)
                .put("byte_size", settings.size)
                .put("sha256", digest(BackupArchive.SETTINGS_ENTRY, settings).sha256))
        val manifest = JSONObject()
            .put("format_version", BackupArchive.FORMAT_VERSION)
            .put("app_version", "1.0")
            .put("database_schema_version", 2)
            .put("created_at_epoch_ms", 100)
            .put("entries", entries)
            .put("unexpected", true)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val directory = stagingDirectory()
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(ByteArrayInputStream(zipOf(manifest, emptyMap())), directory)
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsMissingPayloadAndLeavesStagingEmpty() {
        val manifest = manifestJson(
            listOf(
                digest(BackupArchive.DATABASE_ENTRY, database),
                digest(BackupArchive.SETTINGS_ENTRY, settings)
            )
        )
        val directory = stagingDirectory()
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(
                    ByteArrayInputStream(zipOf(manifest, mapOf(BackupArchive.DATABASE_ENTRY to database))),
                    directory
                )
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsNonEmptyStagingDirectoryWithoutChangingItsContents() {
        val directory = stagingDirectory()
        val sentinel = File(directory, "keep.txt").apply { writeText("keep") }
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(ByteArrayInputStream(validArchive()), directory)
            }.exceptionOrNull()
            assertTrue(failure is IllegalArgumentException)
            assertEquals("keep", sentinel.readText())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun rejectsManifestThatIsNotTheFirstZipEntry() {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(BackupArchive.DATABASE_ENTRY))
            zip.write(database)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(BackupArchive.MANIFEST_ENTRY))
            zip.write(
                manifestJson(
                    listOf(
                        digest(BackupArchive.DATABASE_ENTRY, database),
                        digest(BackupArchive.SETTINGS_ENTRY, settings)
                    )
                )
            )
            zip.closeEntry()
        }
        val directory = stagingDirectory()
        try {
            val failure = runCatching {
                BackupArchiveReader.extract(ByteArrayInputStream(output.toByteArray()), directory)
            }.exceptionOrNull()
            assertTrue(failure is java.io.IOException)
            assertTrue(directory.listFiles().orEmpty().isEmpty())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun doesNotCloseCallerOwnedInputStream() {
        val source = object : ByteArrayInputStream(validArchive()) {
            var wasClosed = false
            override fun close() {
                wasClosed = true
                super.close()
            }
        }
        val directory = stagingDirectory()
        try {
            BackupArchiveReader.extract(source, directory)
            assertFalse(source.wasClosed)
        } finally {
            directory.deleteRecursively()
        }
    }

    private fun validArchive(): ByteArray {
        val output = ByteArrayOutputStream()
        BackupArchive.write(
            sources = listOf(
                BackupArchive.Source(BackupArchive.DATABASE_ENTRY) { ByteArrayInputStream(database) },
                BackupArchive.Source(BackupArchive.SETTINGS_ENTRY) { ByteArrayInputStream(settings) },
                BackupArchive.Source(attachmentName) { ByteArrayInputStream(attachment) }
            ),
            output = output,
            appVersion = "1.0",
            databaseSchemaVersion = 2,
            createdAtEpochMs = 100
        )
        return output.toByteArray()
    }

    private fun manifestJson(entries: List<BackupArchive.EntryDigest>): ByteArray {
        val array = JSONArray()
        entries.forEach {
            array.put(
                JSONObject()
                    .put("name", it.name)
                    .put("byte_size", it.byteSize)
                    .put("sha256", it.sha256)
            )
        }
        return JSONObject()
            .put("format_version", BackupArchive.FORMAT_VERSION)
            .put("app_version", "1.0")
            .put("database_schema_version", 2)
            .put("created_at_epoch_ms", 100)
            .put("entries", array)
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    private fun digest(name: String, bytes: ByteArray) =
        BackupArchive.EntryDigest(
            name,
            bytes.size.toLong(),
            java.security.MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { byte -> "%02x".format(byte) }
        )

    private fun zipOf(manifest: ByteArray, entries: Map<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry(BackupArchive.MANIFEST_ENTRY))
            zip.write(manifest)
            zip.closeEntry()
            entries.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private fun stagingDirectory(): File =
        File(context.cacheDir, "backup-reader-${System.nanoTime()}").apply {
            check(mkdirs())
        }
}

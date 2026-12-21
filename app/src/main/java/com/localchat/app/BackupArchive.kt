package com.localchat.app

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject

/**
 * Streaming version-1 ZIP payload builder for encrypted full backups.
 *
 * Sources are read twice: first to build the manifest, then to write the ZIP.
 * The second pass is hashed again so a source that changes between passes
 * causes the export to fail rather than producing a self-inconsistent archive.
 *
 * The caller owns [output]. This method finishes and flushes the ZIP central
 * directory but deliberately does not close the caller's stream.
 */
internal object BackupArchive {
    const val MANIFEST_ENTRY = "manifest.json"
    const val DATABASE_ENTRY = "database/lantern.db"
    const val SETTINGS_ENTRY = "settings/settings.json"
    const val FORMAT_VERSION = 1

    private const val BUFFER_BYTES = 32 * 1024
    internal const val MAX_ATTACHMENT_ENTRIES = 1024
    internal const val MAX_ENTRY_BYTES = 2L * 1024L * 1024L * 1024L
    internal const val MAX_TOTAL_BYTES = 4L * 1024L * 1024L * 1024L
    internal const val MAX_MANIFEST_BYTES = 1024L * 1024L
    private val attachmentName = Regex(
        "^attachments/[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.(jpg|png|webp|wav|mp3|m4a|img|audio)$"
    )

    internal fun isAllowedPayloadName(name: String): Boolean =
        name == DATABASE_ENTRY || name == SETTINGS_ENTRY || attachmentName.matches(name)

    data class Source(
        val entryName: String,
        val openStream: () -> InputStream
    )

    data class EntryDigest(
        val name: String,
        val byteSize: Long,
        val sha256: String
    )

    data class Manifest(
        val appVersion: String,
        val databaseSchemaVersion: Int,
        val createdAtEpochMs: Long,
        val entries: List<EntryDigest>
    ) {
        fun toJson(): ByteArray {
            val entriesJson = JSONArray()
            entries.forEach { entry ->
                entriesJson.put(
                    JSONObject()
                        .put("name", entry.name)
                        .put("byte_size", entry.byteSize)
                        .put("sha256", entry.sha256)
                )
            }
            return JSONObject()
                .put("format_version", FORMAT_VERSION)
                .put("app_version", appVersion)
                .put("database_schema_version", databaseSchemaVersion)
                .put("created_at_epoch_ms", createdAtEpochMs)
                .put("entries", entriesJson)
                .toString()
                .toByteArray(Charsets.UTF_8)
        }
    }

    /**
     * Writes a manifest-first ZIP containing only the fixed Lantern payload
     * paths. Database and settings entries are mandatory; attachments are
     * optional and must use the managed UUID filename convention.
     */
    @Throws(Exception::class)
    fun write(
        sources: List<Source>,
        output: OutputStream,
        appVersion: String,
        databaseSchemaVersion: Int,
        createdAtEpochMs: Long
    ): Manifest {
        require(appVersion.isNotBlank()) { "App version must not be blank" }
        require(databaseSchemaVersion > 0) { "Database schema version must be positive" }
        require(createdAtEpochMs >= 0) { "Backup timestamp must not be negative" }

        val sortedSources = validateSources(sources)
        var totalBytes = 0L
        val digests = sortedSources.map { source ->
            val digest = digestSource(source)
            totalBytes = checkedAdd(
                totalBytes,
                digest.byteSize,
                "Backup payload exceeds the supported total size limit"
            )
            require(totalBytes <= MAX_TOTAL_BYTES) {
                "Backup payload exceeds the supported total size limit"
            }
            digest
        }

        val manifest = Manifest(
            appVersion = appVersion,
            databaseSchemaVersion = databaseSchemaVersion,
            createdAtEpochMs = createdAtEpochMs,
            entries = digests
        )
        val manifestBytes = manifest.toJson()
        require(manifestBytes.size.toLong() <= MAX_MANIFEST_BYTES) {
            "Backup manifest exceeds the supported size limit"
        }

        val zip = ZipOutputStream(output, Charsets.UTF_8)
        zip.putNextEntry(ZipEntry(MANIFEST_ENTRY).apply { time = createdAtEpochMs })
        zip.write(manifestBytes)
        zip.closeEntry()

        sortedSources.zip(digests).forEach { (source, expected) ->
            zip.putNextEntry(ZipEntry(source.entryName).apply { time = createdAtEpochMs })
            val actual = copyAndDigest(source, zip)
            zip.closeEntry()
            check(actual == expected) {
                "Backup source changed while being archived: ${source.entryName}"
            }
        }

        zip.finish()
        zip.flush()
        return manifest
    }

    private fun validateSources(sources: List<Source>): List<Source> {
        require(sources.isNotEmpty()) { "Backup has no payload sources" }
        require(sources.size <= MAX_ATTACHMENT_ENTRIES + 2) {
            "Backup contains too many payload entries"
        }
        val names = sources.map { it.entryName }
        require(names.size == names.toSet().size) { "Backup contains duplicate entry names" }
        require(DATABASE_ENTRY in names) { "Backup database entry is missing" }
        require(SETTINGS_ENTRY in names) { "Backup settings entry is missing" }

        sources.forEach { source ->
            require(source.entryName != MANIFEST_ENTRY) {
                "The manifest is generated by the backup writer"
            }
            require(isAllowedPayloadName(source.entryName)) {
                "Backup entry is outside the Lantern allow-list: ${source.entryName}"
            }
        }
        require(sources.count { it.entryName.startsWith("attachments/") } <= MAX_ATTACHMENT_ENTRIES) {
            "Backup contains too many attachment entries"
        }
        return sources.sortedBy { it.entryName }
    }

    private fun digestSource(source: Source): EntryDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        var byteSize = 0L
        source.openStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) {
                    val single = input.read()
                    if (single < 0) break
                    digest.update(single.toByte())
                    byteSize = checkedAdd(byteSize, 1, "Backup entry exceeds the supported size limit")
                } else {
                    digest.update(buffer, 0, count)
                    byteSize = checkedAdd(byteSize, count.toLong(), "Backup entry exceeds the supported size limit")
                }
                require(byteSize <= MAX_ENTRY_BYTES) {
                    "Backup entry exceeds the supported size limit: ${source.entryName}"
                }
            }
        }
        return EntryDigest(source.entryName, byteSize, digest.digest().toHex())
    }

    private fun copyAndDigest(source: Source, output: OutputStream): EntryDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        var byteSize = 0L
        source.openStream().use { input ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) {
                    val single = input.read()
                    if (single < 0) break
                    output.write(single)
                    digest.update(single.toByte())
                    byteSize = checkedAdd(byteSize, 1, "Backup entry exceeds the supported size limit")
                } else {
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    byteSize = checkedAdd(byteSize, count.toLong(), "Backup entry exceeds the supported size limit")
                }
                require(byteSize <= MAX_ENTRY_BYTES) {
                    "Backup entry exceeds the supported size limit: ${source.entryName}"
                }
            }
        }
        return EntryDigest(source.entryName, byteSize, digest.digest().toHex())
    }

    private fun checkedAdd(current: Long, increment: Long, message: String): Long {
        if (increment > Long.MAX_VALUE - current) throw IOException(message)
        return current + increment
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { byte -> "%02x".format(byte) }
}

package com.localchat.app

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.math.BigDecimal
import java.security.MessageDigest
import java.util.zip.ZipInputStream
import org.json.JSONObject

/**
 * Strict, bounded extractor for the plaintext ZIP inside an authenticated backup.
 * Call only after BackupCrypto.decrypt() has returned successfully. GCM may write
 * provisional plaintext before authentication; that plaintext must never reach here.
 *
 * Extraction is limited to a new, private, empty staging directory. This class does
 * not validate or install the SQLite database, apply settings, or touch live data.
 */
internal object BackupArchiveReader {
    private const val BUFFER_BYTES = 32 * 1024
    private const val MAX_COMPRESSED_BYTES =
        BackupArchive.MAX_TOTAL_BYTES + 16L * 1024L * 1024L
    private const val MAX_PAYLOAD_ENTRIES = BackupArchive.MAX_ATTACHMENT_ENTRIES + 2

    fun extract(input: InputStream, stagingDirectory: File): BackupArchive.Manifest {
        require(stagingDirectory.isAbsolute) { "Backup staging directory must be an absolute path" }
        require(stagingDirectory.isDirectory) { "Backup staging directory does not exist" }
        require(stagingDirectory.list()?.isEmpty() == true) {
            "Backup staging directory must be empty"
        }

        val root = stagingDirectory.canonicalFile
        val createdFiles = mutableListOf<File>()
        val createdDirectories = mutableListOf<File>()
        val boundedInput = CompressedLimitInputStream(input, MAX_COMPRESSED_BYTES)
        val bufferedInput = BufferedInputStream(boundedInput)
        val zip = ZipInputStream(bufferedInput, Charsets.UTF_8)
        try {
            val first = zip.nextEntry ?: throw IOException("Backup ZIP is empty")
            if (first.name != BackupArchive.MANIFEST_ENTRY || first.isDirectory) {
                throw IOException("Backup manifest must be the first ZIP entry")
            }
            val manifest = parseManifest(readManifestBytes(zip))
            zip.closeEntry()
            val expected = manifest.entries.associateBy { it.name }
            val seen = mutableSetOf<String>()

            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory) throw IOException("Backup contains an unexpected directory entry")
                val digest = expected[entry.name]
                    ?: throw IOException("Backup contains an unlisted entry: ${entry.name}")
                if (!seen.add(entry.name)) {
                    throw IOException("Backup contains a duplicate entry: ${entry.name}")
                }
                if (entry.size >= 0 && entry.size != digest.byteSize) {
                    throw IOException("Backup entry size does not match its manifest: ${entry.name}")
                }

                val destination = resolveEntry(root, entry.name)
                val parent = destination.parentFile
                    ?: throw IOException("Backup entry has no parent directory")
                ensureParentDirectory(root, parent, createdDirectories)
                if (!destination.createNewFile()) {
                    throw IOException("Backup staging destination already exists: ${entry.name}")
                }
                createdFiles += destination

                val actual = writeAndDigest(zip, destination, digest)
                zip.closeEntry()
                if (actual.byteSize != digest.byteSize || actual.sha256 != digest.sha256) {
                    throw IOException("Backup entry failed size or checksum validation: ${entry.name}")
                }
            }

            if (seen != expected.keys) {
                val missing = expected.keys - seen
                throw IOException("Backup is missing manifest entries: ${missing.joinToString()}")
            }
            // ZipInputStream stops at the central directory. Drain the remainder so
            // the compressed-input ceiling also covers trailing bytes and ZIP metadata.
            drainRemaining(bufferedInput)
            return manifest
        } catch (error: Exception) {
            createdFiles.asReversed().forEach { runCatching { it.delete() } }
            createdDirectories.asReversed().forEach { runCatching { it.delete() } }
            throw error
        } finally {
            // CompressedLimitInputStream deliberately leaves the caller's stream open.
            runCatching { zip.close() }
        }
    }

    private fun drainRemaining(input: InputStream) {
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            if (count == 0 && input.read() < 0) return
        }
    }

    private fun readManifestBytes(zip: ZipInputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_BYTES)
        var total = 0L
        while (true) {
            val count = zip.read(buffer)
            if (count < 0) break
            if (count == 0) {
                val single = zip.read()
                if (single < 0) break
                output.write(single)
                total++
            } else {
                output.write(buffer, 0, count)
                total += count.toLong()
            }
            if (total > BackupArchive.MAX_MANIFEST_BYTES) {
                throw IOException("Backup manifest exceeds the supported size limit")
            }
        }
        return output.toByteArray()
    }

    private fun parseManifest(bytes: ByteArray): BackupArchive.Manifest {
        val json = try {
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (error: Exception) {
            throw IOException("Backup manifest is not valid JSON", error)
        }
        requireKeys(
            json,
            setOf("format_version", "app_version", "database_schema_version", "created_at_epoch_ms", "entries"),
            "manifest"
        )
        if (requiredLong(json, "format_version") != BackupArchive.FORMAT_VERSION.toLong()) {
            throw IOException("Unsupported Lantern backup format version")
        }
        val appVersion = requiredString(json, "app_version")
        if (appVersion.isBlank()) throw IOException("Backup manifest app version is blank")
        val schemaVersion = requiredLong(json, "database_schema_version")
        if (schemaVersion !in 1..Int.MAX_VALUE.toLong()) {
            throw IOException("Backup manifest database schema version is invalid")
        }
        val createdAt = requiredLong(json, "created_at_epoch_ms")
        if (createdAt < 0) throw IOException("Backup manifest timestamp is invalid")

        val array = json.optJSONArray("entries")
            ?: throw IOException("Backup manifest entries must be an array")
        if (array.length() !in 2..MAX_PAYLOAD_ENTRIES) {
            throw IOException("Backup manifest has an unsupported number of entries")
        }
        val entries = mutableListOf<BackupArchive.EntryDigest>()
        val names = mutableSetOf<String>()
        var totalBytes = 0L
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index)
                ?: throw IOException("Backup manifest contains an invalid entry record")
            requireKeys(item, setOf("name", "byte_size", "sha256"), "entry")
            val name = requiredString(item, "name")
            if (!isAllowedPayloadName(name)) {
                throw IOException("Backup manifest contains an unapproved path: $name")
            }
            if (!names.add(name)) throw IOException("Backup manifest contains duplicate paths")
            val size = requiredLong(item, "byte_size")
            if (size < 0 || size > BackupArchive.MAX_ENTRY_BYTES) {
                throw IOException("Backup manifest entry size is outside supported limits")
            }
            if (size > Long.MAX_VALUE - totalBytes) {
                throw IOException("Backup manifest total size overflow")
            }
            totalBytes += size
            if (totalBytes > BackupArchive.MAX_TOTAL_BYTES) {
                throw IOException("Backup manifest total size exceeds supported limits")
            }
            val checksum = requiredString(item, "sha256")
            if (!checksum.matches(Regex("^[0-9a-f]{64}$"))) {
                throw IOException("Backup manifest contains an invalid SHA-256 digest")
            }
            entries += BackupArchive.EntryDigest(name, size, checksum)
        }
        if (BackupArchive.DATABASE_ENTRY !in names || BackupArchive.SETTINGS_ENTRY !in names) {
            throw IOException("Backup manifest is missing a required payload")
        }
        if (names.count { it.startsWith("attachments/") } > BackupArchive.MAX_ATTACHMENT_ENTRIES) {
            throw IOException("Backup contains too many attachments")
        }
        return BackupArchive.Manifest(appVersion, schemaVersion.toInt(), createdAt, entries)
    }

    private fun writeAndDigest(
        input: InputStream,
        destination: File,
        expected: BackupArchive.EntryDigest
    ): BackupArchive.EntryDigest {
        val digest = MessageDigest.getInstance("SHA-256")
        var byteSize = 0L
        FileOutputStream(destination, false).use { output ->
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) {
                    val single = input.read()
                    if (single < 0) break
                    if (byteSize >= BackupArchive.MAX_ENTRY_BYTES || byteSize >= expected.byteSize) {
                        throw IOException("Backup entry is larger than its manifest declaration")
                    }
                    output.write(single)
                    digest.update(single.toByte())
                    byteSize++
                } else {
                    if (count.toLong() > BackupArchive.MAX_ENTRY_BYTES - byteSize ||
                        count.toLong() > expected.byteSize - byteSize
                    ) {
                        throw IOException("Backup entry is larger than its manifest declaration")
                    }
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    byteSize += count.toLong()
                }
            }
            output.fd.sync()
        }
        return BackupArchive.EntryDigest(expected.name, byteSize, digest.digest().toHex())
    }

    private fun ensureParentDirectory(
        root: File,
        parent: File,
        createdDirectories: MutableList<File>
    ) {
        if (parent.exists()) {
            if (!parent.isDirectory) throw IOException("Backup staging parent is not a directory")
            return
        }

        val missing = mutableListOf<File>()
        var current: File? = parent
        while (current != null && current != root && !current.exists()) {
            missing += current
            current = current.parentFile
        }
        if (current != root) {
            throw IOException("Backup staging parent escapes the staging directory")
        }

        missing.asReversed().forEach { directory ->
            if (!directory.mkdir()) {
                if (!directory.isDirectory) throw IOException("Could not create backup staging directory")
            } else {
                createdDirectories += directory
            }
        }
    }

    private fun resolveEntry(root: File, name: String): File {
        if (!isAllowedPayloadName(name)) throw IOException("Backup entry path is not allowed")
        val destination = File(root, name).canonicalFile
        if (!destination.path.startsWith(root.path + File.separator)) {
            throw IOException("Backup entry escapes the staging directory")
        }
        return destination
    }

    private fun isAllowedPayloadName(name: String): Boolean =
        BackupArchive.isAllowedPayloadName(name)

    private fun requireKeys(json: JSONObject, expected: Set<String>, label: String) {
        if (json.keys().asSequence().toSet() != expected) {
            throw IOException("Backup $label contains missing or unknown fields")
        }
    }

    private fun requiredString(json: JSONObject, key: String): String =
        json.opt(key) as? String
            ?: throw IOException("Backup manifest field $key must be text")

    private fun requiredLong(json: JSONObject, key: String): Long {
        val number = json.opt(key) as? Number
            ?: throw IOException("Backup manifest field $key must be an integer")
        return try {
            BigDecimal(number.toString()).longValueExact()
        } catch (error: Exception) {
            throw IOException("Backup manifest field $key must be an integer", error)
        }
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { byte -> "%02x".format(byte) }

    /** Counts compressed bytes and rejects oversized input even if ZIP metadata lies. */
    private class CompressedLimitInputStream(
        input: InputStream,
        private val limit: Long
    ) : FilterInputStream(input) {
        private var count = 0L

        override fun read(): Int {
            val value = super.read()
            if (value >= 0) addCount(1)
            return value
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            val read = super.read(buffer, offset, length)
            if (read > 0) addCount(read.toLong())
            return read
        }

        private fun addCount(amount: Long) {
            if (amount > limit - count) throw IOException("Backup ZIP exceeds the supported compressed size limit")
            count += amount
        }

        override fun close() {
            // The caller owns the original stream.
        }
    }
}

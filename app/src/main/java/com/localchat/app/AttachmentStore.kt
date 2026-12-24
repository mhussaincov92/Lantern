package com.localchat.app

import android.content.Context
import android.util.Base64
import android.util.Base64InputStream
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal data class StoredAttachmentReference(
    val relativePath: String,
    val mimeType: String,
    val byteSize: Long,
    val sha256: String?
)

internal data class StoredAttachmentFile(
    val relativePath: String,
    val mimeType: String,
    val byteSize: Long,
    val sha256: String
)

/**
 * Owns attachment payloads in app-private storage.
 *
 * Database rows should store only the returned relative path and metadata.
 * The caller is responsible for coordinating file creation/deletion with its
 * SQLite transaction and cleaning up files if that transaction fails.
 */
internal class AttachmentStore(context: Context) {
    private val root = File(context.applicationContext.filesDir, ATTACHMENT_DIRECTORY)

    fun storeBase64(type: String, encoded: String, mimeType: String): StoredAttachmentFile {
        require(type == "image" || type == "audio") { "Unsupported attachment type" }
        require(mimeType.isNotBlank()) { "Attachment MIME type must not be blank" }
        val extension = when (mimeType.lowercase()) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            "audio/wav", "audio/x-wav" -> "wav"
            "audio/mpeg" -> "mp3"
            "audio/mp4" -> "m4a"
            else -> if (type == "image") "img" else "audio"
        }
        require(encoded.length.toLong() <= AttachmentFileWriter.MAX_ENCODED_INPUT_CHARS) {
            "Encoded attachment exceeds the supported size limit"
        }
        val name = "${UUID.randomUUID()}.$extension"
        val encodedBytes = encoded.toByteArray(Charsets.US_ASCII)
        val metadata = try {
            AttachmentFileWriter(root).write(
                name,
                Base64InputStream(ByteArrayInputStream(encodedBytes), Base64.DEFAULT)
            )
        } catch (error: IllegalArgumentException) {
            throw IllegalArgumentException("Attachment contains invalid or empty Base64 data", error)
        }

        return StoredAttachmentFile(
            relativePath = "$ATTACHMENT_DIRECTORY/$name",
            mimeType = mimeType,
            byteSize = metadata.byteSize,
            sha256 = metadata.sha256
        )
    }

    fun readBytes(
        relativePath: String,
        expectedSha256: String? = null,
        expectedByteSize: Long? = null
    ): ByteArray {
        val file = resolve(relativePath)
        if (!file.isFile) throw IllegalStateException("Attachment file is missing: $relativePath")
        check(file.length() <= AttachmentFileWriter.MAX_ATTACHMENT_BYTES) {
            "Attachment exceeds the supported size limit: $relativePath"
        }
        expectedByteSize?.let { expected ->
            require(expected in 0..AttachmentFileWriter.MAX_ATTACHMENT_BYTES) {
                "Expected attachment size is outside the supported range"
            }
            check(file.length() == expected) {
                "Attachment size verification failed: $relativePath"
            }
        }
        val bytes = file.readBytes()
        expectedByteSize?.let { expected ->
            check(bytes.size.toLong() == expected) {
                "Attachment size changed while being read: $relativePath"
            }
        }
        if (!expectedSha256.isNullOrBlank()) {
            val actual = sha256(bytes)
            check(actual.equals(expectedSha256, ignoreCase = true)) {
                "Attachment checksum verification failed: $relativePath"
            }
        }
        return bytes
    }

    fun readBase64(
        relativePath: String,
        expectedSha256: String? = null,
        expectedByteSize: Long? = null
    ): String {
        val file = resolve(relativePath)
        if (!file.isFile) throw IllegalStateException("Attachment file is missing: $relativePath")
        check(file.length() <= AttachmentFileWriter.MAX_ATTACHMENT_BYTES) {
            "Attachment exceeds the supported size limit: $relativePath"
        }
        expectedByteSize?.let { expected ->
            require(expected in 0..AttachmentFileWriter.MAX_ATTACHMENT_BYTES) {
                "Expected attachment size is outside the supported range"
            }
            check(file.length() == expected) {
                "Attachment size verification failed: $relativePath"
            }
        }
        return AttachmentBase64Reader.encode(
            input = file.inputStream(),
            expectedSha256 = expectedSha256,
            expectedByteSize = expectedByteSize
        )
    }

    fun delete(relativePath: String): Boolean {
        val file = resolve(relativePath)
        return !file.exists() || file.delete()
    }

    /**
     * Remove only files created by this store that are not referenced by committed
     * attachment rows. Call while holding a SQLite write transaction so an in-flight
     * attachment write cannot be mistaken for an orphan.
     */
    fun cleanupUnreferencedFiles(referencedPaths: Set<String>): Int {
        if (!root.exists()) return 0
        val files = root.listFiles()
            ?: throw IllegalStateException("Could not list the private attachment directory")
        val canonicalRoot = root.canonicalFile
        var deleted = 0
        for (file in files) {
            if (!file.isFile || file.canonicalFile.parentFile != canonicalRoot) continue
            val isTemporary = file.name.endsWith(".tmp")
            val storedName = if (isTemporary) file.name.removeSuffix(".tmp") else file.name
            val extension = storedName.substringAfterLast('.', "")
            if (extension !in setOf("jpg", "png", "webp", "wav", "mp3", "m4a", "img", "audio")) continue
            val id = storedName.substringBeforeLast('.', "")
            if (runCatching { UUID.fromString(id) }.isFailure) continue

            val relativePath = "$ATTACHMENT_DIRECTORY/${file.name}"
            if (isTemporary || relativePath !in referencedPaths) {
                check(file.delete()) {
                    "Could not remove orphaned attachment file: ${file.name}"
                }
                deleted++
            }
        }
        return deleted
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte) }

    private fun resolve(relativePath: String): File {
        require(relativePath.startsWith("$ATTACHMENT_DIRECTORY/")) {
            "Attachment path is outside the managed attachment directory"
        }
        val candidate = File(contextRoot(), relativePath.removePrefix("$ATTACHMENT_DIRECTORY/"))
        val canonicalRoot = root.canonicalFile
        val canonicalCandidate = candidate.canonicalFile
        require(canonicalCandidate.path.startsWith(canonicalRoot.path + File.separator)) {
            "Attachment path escapes the managed attachment directory"
        }
        return canonicalCandidate
    }

    private fun contextRoot(): File = root

    companion object {
        private const val ATTACHMENT_DIRECTORY = "attachments"
    }
}

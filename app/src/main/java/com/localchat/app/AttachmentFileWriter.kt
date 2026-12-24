package com.localchat.app

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.security.MessageDigest

internal data class AttachmentWriteMetadata(
    val byteSize: Long,
    val sha256: String
)

/**
 * Small filesystem boundary for attachment writes. Keeping it separate from Android
 * Context lets local JVM tests inject write, rename, and cleanup failures.
 */
internal interface AttachmentFileOperations {
    fun writeSynced(file: File, input: InputStream): AttachmentWriteMetadata
    fun rename(source: File, destination: File): Boolean
    fun delete(file: File): Boolean
}

private object DefaultAttachmentFileOperations : AttachmentFileOperations {
    override fun writeSynced(file: File, input: InputStream): AttachmentWriteMetadata {
        val digest = MessageDigest.getInstance("SHA-256")
        var byteSize = 0L
        val buffer = ByteArray(8 * 1024)
        FileOutputStream(file).use { output ->
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                check(count.toLong() <= AttachmentFileWriter.MAX_ATTACHMENT_BYTES - byteSize) {
                    "Attachment exceeds the supported ${AttachmentFileWriter.MAX_ATTACHMENT_BYTES}-byte limit"
                }
                output.write(buffer, 0, count)
                digest.update(buffer, 0, count)
                byteSize += count
            }
            output.fd.sync()
        }
        val checksum = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
        return AttachmentWriteMetadata(byteSize, checksum)
    }

    override fun rename(source: File, destination: File): Boolean =
        source.renameTo(destination)

    override fun delete(file: File): Boolean =
        !file.exists() || file.delete()
}

/**
 * Writes a UUID-named payload via a same-directory temporary file, fsync, then rename.
 *
 * The source is copied in bounded chunks; decoded attachment bytes are never collected
 * into one additional full-size array. A failed write/finalisation only attempts to
 * remove the temporary file. The final path is never blindly deleted: if rename reports
 * an ambiguous failure after moving, startup orphan reconciliation can safely determine
 * whether the final file is used.
 */
internal class AttachmentFileWriter(
    private val root: File,
    private val operations: AttachmentFileOperations = DefaultAttachmentFileOperations,
    private val maxBytes: Long = MAX_ATTACHMENT_BYTES
) {
    companion object {
        const val MAX_ATTACHMENT_BYTES = 16L * 1024L * 1024L
        const val MAX_ENCODED_INPUT_CHARS = 24L * 1024L * 1024L
    }

    init {
        require(maxBytes > 0L && maxBytes <= MAX_ATTACHMENT_BYTES) {
            "Attachment write limit must be between 1 byte and the global safety limit"
        }
    }
    fun write(name: String, input: InputStream): AttachmentWriteMetadata {
        require(name.isNotBlank() && File(name).name == name && name != "." && name != "..") {
            "Attachment filename must be a simple filename"
        }
        if (!root.exists() && !root.mkdirs()) {
            throw IllegalStateException("Could not create the private attachment directory")
        }

        val destination = File(root, name)
        val temporary = File(root, "$name.tmp")
        try {
            val metadata = input.use { operations.writeSynced(temporary, it) }
            require(metadata.byteSize > 0L) { "Attachment payload must not be empty" }
            require(metadata.byteSize <= maxBytes) {
                "Attachment exceeds the supported $maxBytes-byte limit"
            }
            if (!operations.rename(temporary, destination)) {
                throw IllegalStateException("Could not finalise the attachment file")
            }
            return metadata
        } catch (error: Exception) {
            // A failed cleanup is intentionally left for the conservative startup sweep.
            runCatching { operations.delete(temporary) }
            throw error
        }
    }
}

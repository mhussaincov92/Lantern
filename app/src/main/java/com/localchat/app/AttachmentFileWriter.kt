package com.localchat.app

import java.io.File
import java.io.FileOutputStream

/**
 * Small filesystem boundary for attachment writes. Keeping it separate from Android
 * Context lets local JVM tests inject write, rename, and cleanup failures.
 */
internal interface AttachmentFileOperations {
    fun writeSynced(file: File, bytes: ByteArray)
    fun rename(source: File, destination: File): Boolean
    fun delete(file: File): Boolean
}

private object DefaultAttachmentFileOperations : AttachmentFileOperations {
    override fun writeSynced(file: File, bytes: ByteArray) {
        FileOutputStream(file).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
    }

    override fun rename(source: File, destination: File): Boolean =
        source.renameTo(destination)

    override fun delete(file: File): Boolean =
        !file.exists() || file.delete()
}

/**
 * Writes a UUID-named payload via a same-directory temporary file, fsync, then rename.
 *
 * A failed write/finalisation only attempts to remove the temporary file. The final
 * path is never blindly deleted: if rename reports an ambiguous failure after moving,
 * startup orphan reconciliation can safely determine whether the final file is used.
 */
internal class AttachmentFileWriter(
    private val root: File,
    private val operations: AttachmentFileOperations = DefaultAttachmentFileOperations
) {
    fun write(name: String, bytes: ByteArray) {
        require(name.isNotBlank() && File(name).name == name && name != "." && name != "..") {
            "Attachment filename must be a simple filename"
        }
        require(bytes.isNotEmpty()) { "Attachment payload must not be empty" }
        if (!root.exists() && !root.mkdirs()) {
            throw IllegalStateException("Could not create the private attachment directory")
        }

        val destination = File(root, name)
        val temporary = File(root, "$name.tmp")
        try {
            operations.writeSynced(temporary, bytes)
            if (!operations.rename(temporary, destination)) {
                throw IllegalStateException("Could not finalise the attachment file")
            }
        } catch (error: Exception) {
            // A failed cleanup is intentionally left for the conservative startup sweep.
            runCatching { operations.delete(temporary) }
            throw error
        }
    }
}

package com.localchat.app

import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class AttachmentFileWriterTest {
    private lateinit var root: File

    @Before
    fun setUp() {
        root = Files.createTempDirectory("lantern-attachment-test").toFile()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun writesStreamInChunksAndReturnsSizeAndChecksum() {
        val bytes = ByteArray(24 * 1024 + 7) { (it % 251).toByte() }
        val metadata = AttachmentFileWriter(root).write(
            "payload.jpg",
            ByteArrayInputStream(bytes)
        )

        assertArrayEquals(bytes, File(root, "payload.jpg").readBytes())
        assertEquals(bytes.size.toLong(), metadata.byteSize)
        assertEquals(sha256(bytes), metadata.sha256)
        assertFalse(File(root, "payload.jpg.tmp").exists())
    }

    @Test
    fun rejectsEmptyStreamAndRemovesTemporaryFile() {
        val error = runCatching {
            AttachmentFileWriter(root).write("empty.jpg", ByteArrayInputStream(byteArrayOf()))
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertFalse(File(root, "empty.jpg.tmp").exists())
        assertFalse(File(root, "empty.jpg").exists())
    }

    @Test
    fun rejectsMetadataAboveInjectedSizeLimitAndRemovesTemporaryFile() {
        val operations = TestOperations()
        val error = runCatching {
            AttachmentFileWriter(
                root = root,
                operations = operations,
                maxBytes = 2
            ).write("payload.jpg", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
        assertFalse(File(root, "payload.jpg.tmp").exists())
        assertFalse(File(root, "payload.jpg").exists())
    }

    @Test
    fun removesTemporaryFileWhenWriteFailsAfterCreatingIt() {
        val operations = TestOperations(failAfterWrite = true)

        val error = runCatching {
            AttachmentFileWriter(root, operations).write("payload.jpg", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertFalse(File(root, "payload.jpg.tmp").exists())
        assertFalse(File(root, "payload.jpg").exists())
    }

    @Test
    fun removesTemporaryFileWhenRenameFails() {
        val operations = TestOperations(failRename = true)

        val error = runCatching {
            AttachmentFileWriter(root, operations).write("payload.jpg", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertFalse(File(root, "payload.jpg.tmp").exists())
        assertFalse(File(root, "payload.jpg").exists())
    }

    @Test
    fun leavesTemporaryFileForStartupRecoveryWhenCleanupAlsoFails() {
        val operations = TestOperations(failAfterWrite = true, failDelete = true)

        val error = runCatching {
            AttachmentFileWriter(root, operations).write("payload.jpg", ByteArrayInputStream(byteArrayOf(1, 2, 3)))
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertTrue(File(root, "payload.jpg.tmp").isFile)
        assertFalse(File(root, "payload.jpg").exists())
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte) }

    private class TestOperations(
        private val failAfterWrite: Boolean = false,
        private val failRename: Boolean = false,
        private val failDelete: Boolean = false
    ) : AttachmentFileOperations {
        override fun writeSynced(file: File, input: java.io.InputStream): AttachmentWriteMetadata {
            val digest = MessageDigest.getInstance("SHA-256")
            var size = 0L
            FileOutputStream(file).use { output ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue
                    output.write(buffer, 0, count)
                    digest.update(buffer, 0, count)
                    size += count
                }
                output.fd.sync()
            }
            if (failAfterWrite) throw IOException("Injected write failure after file creation")
            return AttachmentWriteMetadata(
                size,
                digest.digest().joinToString("") { byte -> "%02x".format(byte) }
            )
        }

        override fun rename(source: File, destination: File): Boolean =
            if (failRename) false else source.renameTo(destination)

        override fun delete(file: File): Boolean =
            if (failDelete) false else !file.exists() || file.delete()
    }
}

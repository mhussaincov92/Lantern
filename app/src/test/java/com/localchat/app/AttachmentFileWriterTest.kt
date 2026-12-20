package com.localchat.app

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
    fun writesSyncedTemporaryFileAndRenamesItToFinalName() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        AttachmentFileWriter(root).write("payload.jpg", bytes)

        assertArrayEquals(bytes, File(root, "payload.jpg").readBytes())
        assertFalse(File(root, "payload.jpg.tmp").exists())
    }

    @Test
    fun removesTemporaryFileWhenWriteFailsAfterCreatingIt() {
        val operations = TestOperations(failAfterWrite = true)

        val error = runCatching {
            AttachmentFileWriter(root, operations).write("payload.jpg", byteArrayOf(1, 2, 3))
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertFalse(File(root, "payload.jpg.tmp").exists())
        assertFalse(File(root, "payload.jpg").exists())
    }

    @Test
    fun removesTemporaryFileWhenRenameFails() {
        val operations = TestOperations(failRename = true)

        val error = runCatching {
            AttachmentFileWriter(root, operations).write("payload.jpg", byteArrayOf(1, 2, 3))
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
        assertFalse(File(root, "payload.jpg.tmp").exists())
        assertFalse(File(root, "payload.jpg").exists())
    }

    @Test
    fun leavesTemporaryFileForStartupRecoveryWhenCleanupAlsoFails() {
        val operations = TestOperations(failAfterWrite = true, failDelete = true)

        val error = runCatching {
            AttachmentFileWriter(root, operations).write("payload.jpg", byteArrayOf(1, 2, 3))
        }.exceptionOrNull()

        assertTrue(error is IOException)
        assertTrue(File(root, "payload.jpg.tmp").isFile)
        assertFalse(File(root, "payload.jpg").exists())
    }

    private class TestOperations(
        private val failAfterWrite: Boolean = false,
        private val failRename: Boolean = false,
        private val failDelete: Boolean = false
    ) : AttachmentFileOperations {
        override fun writeSynced(file: File, bytes: ByteArray) {
            FileOutputStream(file).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (failAfterWrite) throw IOException("Injected write failure after file creation")
        }

        override fun rename(source: File, destination: File): Boolean =
            if (failRename) false else source.renameTo(destination)

        override fun delete(file: File): Boolean =
            if (failDelete) false else !file.exists() || file.delete()
    }
}

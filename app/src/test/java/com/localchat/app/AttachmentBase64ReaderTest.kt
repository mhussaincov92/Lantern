package com.localchat.app

import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentBase64ReaderTest {
    @Test
    fun streamsMultiChunkPayloadToUnwrappedBase64() {
        val bytes = ByteArray(48 * 1024 + 5) { (it % 239).toByte() }

        val encoded = AttachmentBase64Reader.encode(
            ByteArrayInputStream(bytes),
            expectedSha256 = sha256(bytes),
            expectedByteSize = bytes.size.toLong()
        )

        assertEquals(Base64.getEncoder().encodeToString(bytes), encoded)
        assertTrue(!encoded.contains("\n"))
    }

    @Test
    fun rejectsPayloadLargerThanRecordedSizeDuringRead() {
        val bytes = byteArrayOf(1, 2, 3, 4)

        val error = runCatching {
            AttachmentBase64Reader.encode(
                ByteArrayInputStream(bytes),
                expectedByteSize = 3
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
    }

    @Test
    fun rejectsPayloadSmallerThanRecordedSizeAfterRead() {
        val bytes = byteArrayOf(1, 2, 3)

        val error = runCatching {
            AttachmentBase64Reader.encode(
                ByteArrayInputStream(bytes),
                expectedByteSize = 4
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
    }

    @Test
    fun enforcesHardReadLimitEvenWithoutRecordedMetadata() {
        val error = runCatching {
            AttachmentBase64Reader.encode(
                ByteArrayInputStream(byteArrayOf(1, 2, 3, 4)),
                maxBytes = 3
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
    }

    @Test
    fun rejectsRecordedSizeAboveGlobalAttachmentLimitBeforeReading() {
        val error = runCatching {
            AttachmentBase64Reader.encode(
                ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                expectedByteSize = AttachmentFileWriter.MAX_ATTACHMENT_BYTES + 1
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun rejectsChecksumMismatch() {
        val bytes = byteArrayOf(1, 2, 3)

        val error = runCatching {
            AttachmentBase64Reader.encode(
                ByteArrayInputStream(bytes),
                expectedSha256 = "not-the-real-checksum",
                expectedByteSize = bytes.size.toLong()
            )
        }.exceptionOrNull()

        assertTrue(error is IllegalStateException)
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256")
            .digest(bytes)
            .joinToString("") { byte -> "%02x".format(byte) }
}

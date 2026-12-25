package com.localchat.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class JpegCompressionPolicyTest {
    @Test
    fun returnsEncodedBytesWhenCompressionSucceeds() {
        val bytes = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())

        assertArrayEquals(bytes, requireEncodedJpeg(compressed = true, bytes = bytes))
    }

    @Test
    fun rejectsCompressionFailureEvenWhenPartialBytesExist() {
        assertThrows(IllegalStateException::class.java) {
            requireEncodedJpeg(
                compressed = false,
                bytes = byteArrayOf(0xff.toByte(), 0xd8.toByte())
            )
        }
    }

    @Test
    fun rejectsEmptyOutputEvenWhenEncoderReportsSuccess() {
        assertThrows(IllegalStateException::class.java) {
            requireEncodedJpeg(compressed = true, bytes = byteArrayOf())
        }
    }
}

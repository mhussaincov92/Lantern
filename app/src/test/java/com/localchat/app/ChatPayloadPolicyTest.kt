package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ChatPayloadPolicyTest {
    @Test
    fun estimatesBase64SizeWithCorrectPadding() {
        assertEquals(0L, ChatPayloadPolicy.encodedBase64Chars(0))
        assertEquals(4L, ChatPayloadPolicy.encodedBase64Chars(1))
        assertEquals(4L, ChatPayloadPolicy.encodedBase64Chars(2))
        assertEquals(4L, ChatPayloadPolicy.encodedBase64Chars(3))
        assertEquals(8L, ChatPayloadPolicy.encodedBase64Chars(4))
    }

    @Test
    fun rejectsNegativeAndOverflowingRawSizes() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatPayloadPolicy.encodedBase64Chars(-1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatPayloadPolicy.encodedBase64Chars(Long.MAX_VALUE)
        }
    }

    @Test
    fun acceptsContextWithinImageAttachmentAndTextBudgets() {
        ChatPayloadPolicy.requireWithinLimits(
            imageCount = 8,
            attachmentBase64Chars = ChatPayloadPolicy.MAX_ATTACHMENT_BASE64_CHARS,
            textChars = ChatPayloadPolicy.MAX_TEXT_CHARS
        )
    }

    @Test
    fun rejectsTooManyImages() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatPayloadPolicy.requireWithinLimits(
                imageCount = ChatPayloadPolicy.MAX_IMAGE_ATTACHMENTS + 1,
                attachmentBase64Chars = 0,
                textChars = 0
            )
        }
    }

    @Test
    fun rejectsOversizedMultimodalAndTextContext() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatPayloadPolicy.requireWithinLimits(
                imageCount = 1,
                attachmentBase64Chars = ChatPayloadPolicy.MAX_ATTACHMENT_BASE64_CHARS + 1,
                textChars = 0
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            ChatPayloadPolicy.requireWithinLimits(
                imageCount = 0,
                attachmentBase64Chars = 0,
                textChars = ChatPayloadPolicy.MAX_TEXT_CHARS + 1
            )
        }
    }

    @Test
    fun acceptsFinalRequestAtUtf8ByteLimit() {
        ChatPayloadPolicy.requireFinalRequestWithinLimit(
            ChatPayloadPolicy.MAX_FINAL_REQUEST_UTF8_BYTES
        )
    }

    @Test
    fun rejectsFinalRequestAboveUtf8ByteLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatPayloadPolicy.requireFinalRequestWithinLimit(
                ChatPayloadPolicy.MAX_FINAL_REQUEST_UTF8_BYTES + 1L
            )
        }
    }

    @Test
    fun rejectsNegativeFinalRequestByteCount() {
        assertThrows(IllegalArgumentException::class.java) {
            ChatPayloadPolicy.requireFinalRequestWithinLimit(-1L)
        }
    }
}

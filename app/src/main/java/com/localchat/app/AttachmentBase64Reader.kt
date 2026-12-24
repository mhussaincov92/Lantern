package com.localchat.app

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64

/**
 * Converts an attachment stream to the Base64 string required by Lantern's
 * existing chat/UI model without first allocating a second full raw-payload
 * byte array.
 *
 * This still materialises the final Base64 representation because current
 * callers and server request builders consume Strings.
 */
internal object AttachmentBase64Reader {
    fun encode(
        input: InputStream,
        expectedSha256: String? = null,
        expectedByteSize: Long? = null,
        maxBytes: Long = AttachmentFileWriter.MAX_ATTACHMENT_BYTES
    ): String {
        require(maxBytes in 1..AttachmentFileWriter.MAX_ATTACHMENT_BYTES) {
            "Attachment read limit must be between 1 byte and the global safety limit"
        }
        expectedByteSize?.let {
            require(it in 0..maxBytes) {
                "Expected attachment size is outside the supported range"
            }
        }

        val digest = MessageDigest.getInstance("SHA-256")
        val encodedOutput = ByteArrayOutputStream()
        var byteCount = 0L

        input.use { source ->
            Base64.getEncoder().wrap(encodedOutput).use { encoder ->
                val buffer = ByteArray(BUFFER_SIZE)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    if (count == 0) continue

                    check(count.toLong() <= maxBytes - byteCount) {
                        "Attachment exceeds the supported $maxBytes-byte limit"
                    }
                    byteCount += count.toLong()
                    expectedByteSize?.let { expected ->
                        check(byteCount <= expected) {
                            "Attachment size verification failed while reading"
                        }
                    }
                    digest.update(buffer, 0, count)
                    encoder.write(buffer, 0, count)
                }
            }
        }

        expectedByteSize?.let { expected ->
            check(byteCount == expected) {
                "Attachment size verification failed after reading"
            }
        }
        if (!expectedSha256.isNullOrBlank()) {
            val actual = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
            check(actual.equals(expectedSha256, ignoreCase = true)) {
                "Attachment checksum verification failed"
            }
        }

        return encodedOutput.toString(Charsets.US_ASCII.name())
    }

    private const val BUFFER_SIZE = 8192
}

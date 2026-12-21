package com.localchat.app

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets

/**
 * Reads user-selected text documents without allowing an unbounded readText()
 * allocation. The limit applies to actual bytes read, not provider metadata.
 */
internal object BoundedTextImport {
    fun read(input: InputStream, maxBytes: Long): String {
        require(maxBytes > 0L) { "Import size limit must be positive" }
        input.use { stream ->
            val output = ByteArrayOutputStream(minOf(maxBytes, 8192L).toInt())
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val remainingIncludingOverflowByte = maxBytes - total + 1L
                val requested = minOf(buffer.size.toLong(), remainingIncludingOverflowByte).toInt()
                val count = stream.read(buffer, 0, requested)
                if (count < 0) break
                total += count
                require(total <= maxBytes) {
                    "Selected file exceeds the " + maxBytes + "-byte import limit"
                }
                output.write(buffer, 0, count)
            }
            return String(output.toByteArray(), StandardCharsets.UTF_8)
        }
    }
}

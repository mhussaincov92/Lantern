package com.localchat.app

/**
 * Bounds the multimodal request assembled from current and historical turns.
 * The limit is applied before file-backed attachments are decoded into Base64
 * strings, preventing a long chat history from causing an avoidable OOM.
 */
internal object ChatPayloadPolicy {
    const val MAX_IMAGE_ATTACHMENTS = 8
    const val MAX_ATTACHMENT_BASE64_CHARS = 12L * 1024L * 1024L
    const val MAX_TEXT_CHARS = 4L * 1024L * 1024L
    const val MAX_FINAL_REQUEST_UTF8_BYTES = 20L * 1024L * 1024L

    fun requireFinalRequestWithinLimit(utf8Bytes: Long) {
        require(utf8Bytes in 0L..MAX_FINAL_REQUEST_UTF8_BYTES) {
            "The complete chat request is too large to send safely. Start a new chat or remove older attachments."
        }
    }

    fun encodedBase64Chars(rawByteSize: Long): Long {
        require(rawByteSize >= 0L) { "Attachment size cannot be negative" }
        require(rawByteSize <= Long.MAX_VALUE - 2L) { "Attachment size is too large" }
        val groups = (rawByteSize + 2L) / 3L
        require(groups <= Long.MAX_VALUE / 4L) { "Attachment size is too large" }
        return groups * 4L
    }

    fun requireWithinLimits(
        imageCount: Int,
        attachmentBase64Chars: Long,
        textChars: Long
    ) {
        require(imageCount in 0..MAX_IMAGE_ATTACHMENTS) {
            "This chat context contains $imageCount photos. Lantern can send at most $MAX_IMAGE_ATTACHMENTS photos in one request. Start a new chat or remove older photo turns."
        }
        require(attachmentBase64Chars in 0..MAX_ATTACHMENT_BASE64_CHARS) {
            "The photos and audio in this chat are too large to send together. Start a new chat or remove older attachments."
        }
        require(textChars in 0..MAX_TEXT_CHARS) {
            "The text in this chat history is too large to send in one request. Start a new chat or shorten the earlier conversation."
        }
    }
}

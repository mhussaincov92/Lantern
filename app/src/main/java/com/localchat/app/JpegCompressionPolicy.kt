package com.localchat.app

/** Rejects a failed or empty JPEG encode instead of creating an empty attachment. */
internal fun requireEncodedJpeg(compressed: Boolean, bytes: ByteArray): ByteArray {
    check(compressed) { "Could not encode the selected image as JPEG." }
    check(bytes.isNotEmpty()) { "Image encoder produced no JPEG data." }
    return bytes
}

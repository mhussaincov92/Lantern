package com.localchat.app

/**
 * Guarantees that CameraX releases each ImageProxy even when frame analysis fails.
 * The analyzer must not retain the frame after this call returns.
 */
internal inline fun withImageFrameClosed(
    analyze: () -> Unit,
    closeFrame: () -> Unit
) {
    try {
        analyze()
    } finally {
        closeFrame()
    }
}

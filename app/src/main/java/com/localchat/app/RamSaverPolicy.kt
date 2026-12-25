package com.localchat.app

/**
 * Pure settings and request-selection rules for the RAM Saver screen.
 *
 * Image limits affect only newly attached photos. Conversation context is
 * counted in turns (one user message plus its assistant reply), not tokens.
 */
internal object RamSaverPolicy {
    val IMAGE_MAX_DIMENSIONS = listOf(256, 384, 512, 768, 1024)
    val JPEG_QUALITY_OPTIONS = listOf(45, 60, 75, 80, 90)
    val MAX_IMAGES_OPTIONS = listOf(1, 2, 3, 4)
    val CONTEXT_TURN_OPTIONS = listOf(1, 2, 4, 6, 10, 20, 50, 0)

    const val DEFAULT_IMAGE_MAX_DIMENSION = 1024
    const val DEFAULT_JPEG_QUALITY = 80
    const val DEFAULT_MAX_IMAGES = 4
    const val DEFAULT_CONTEXT_TURNS = 10
    const val MAX_CONTEXT_TURNS = 50
    const val PREVIEW_MAX_DIMENSION = 256

    fun normalizeImageDimension(value: Int): Int =
        IMAGE_MAX_DIMENSIONS.minBy { kotlin.math.abs(it.toLong() - value.toLong()) }

    fun isSupportedImageDimension(value: Int): Boolean =
        value in IMAGE_MAX_DIMENSIONS

    fun normalizeJpegQuality(value: Int): Int =
        JPEG_QUALITY_OPTIONS.minBy { kotlin.math.abs(it.toLong() - value.toLong()) }

    fun isSupportedJpegQuality(value: Int): Boolean =
        value in JPEG_QUALITY_OPTIONS

    fun normalizeMaxImages(value: Int): Int =
        value.coerceIn(1, DEFAULT_MAX_IMAGES)

    fun normalizeContextTurnLimit(value: Int): Int {
        if (value == 0) return 0
        if (value < 0) return DEFAULT_CONTEXT_TURNS
        return CONTEXT_TURN_OPTIONS
            .filter { it > 0 }
            .minBy { kotlin.math.abs(it.toLong() - value.toLong()) }
    }

    fun isSupportedContextTurnLimit(value: Int): Boolean =
        value in CONTEXT_TURN_OPTIONS

    fun <T> context(history: List<T>, maxTurns: Int): List<T> {
        val limit = normalizeContextTurnLimit(maxTurns)
        return if (limit == 0) history else history.takeLast(limit)
    }
}

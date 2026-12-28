package com.localchat.app

/**
 * Collects final recognition segments without duplicating words when a provider
 * repeats the tail of the previous segment or returns a full-session final result.
 */
internal class VoiceTranscriptAccumulator {
    private val text = StringBuilder()

    val value: String
        get() = text.toString().trim()

    fun clear() {
        text.setLength(0)
    }

    fun appendSegment(raw: String?) {
        append(raw, replaceWithFinal = false)
    }

    fun appendFinal(raw: String?) {
        append(raw, replaceWithFinal = true)
    }

    /**
     * Returns the committed transcript plus the current replaceable interim
     * result, without changing the committed transcript.
     */
    fun preview(raw: String?): String =
        merge(current = value, raw = raw, replaceWithFinal = true)

    private fun append(raw: String?, replaceWithFinal: Boolean) {
        val merged = merge(
            current = value,
            raw = raw,
            replaceWithFinal = replaceWithFinal
        )
        text.setLength(0)
        text.append(merged)
    }

    private fun merge(
        current: String,
        raw: String?,
        replaceWithFinal: Boolean
    ): String {
        val next = raw?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        if (next.isBlank()) return current
        if (current.isBlank()) return next

        if (replaceWithFinal) {
            when {
                next.startsWith(current, ignoreCase = true) -> return next
                current.startsWith(next, ignoreCase = true) -> return current
            }
        }

        if (current.equals(next, ignoreCase = true) ||
            current.endsWith(next, ignoreCase = true)
        ) return current

        val currentWords = current.split(' ')
        val nextWords = next.split(' ')
        val maximumOverlap = minOf(currentWords.size, nextWords.size)
        var overlap = maximumOverlap
        while (overlap > 0) {
            val left = currentWords.takeLast(overlap).joinToString(" ")
            val right = nextWords.take(overlap).joinToString(" ")
            if (left.equals(right, ignoreCase = true)) break
            overlap--
        }

        val suffix = nextWords.drop(overlap).joinToString(" ")
        return if (suffix.isBlank()) current else "$current $suffix"
    }
}

/**
 * Builds the visible composer value from the draft that existed when voice
 * capture began and the recognizer's latest cumulative transcript.
 *
 * Callers must pass the same original draft for every interim update: Android
 * recognizers revise partial hypotheses, so appending each update to the
 * previous preview would duplicate or retain words that were later corrected.
 */
internal object VoiceTranscriptDraft {
    fun append(originalDraft: String, transcript: String): String {
        val recognised = transcript.trim().replace(Regex("\\s+"), " ")
        if (recognised.isBlank()) return originalDraft
        if (originalDraft.isBlank()) return recognised
        val separator = if (originalDraft.last().isWhitespace()) "" else " "
        return originalDraft + separator + recognised
    }
}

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

    private fun append(raw: String?, replaceWithFinal: Boolean) {
        val next = raw?.trim()?.replace(Regex("\\s+"), " ").orEmpty()
        if (next.isBlank()) return
        val current = text.toString().trim()
        if (current.isBlank()) {
            text.append(next)
            return
        }

        if (replaceWithFinal) {
            when {
                next.startsWith(current, ignoreCase = true) -> {
                    text.setLength(0)
                    text.append(next)
                    return
                }
                current.startsWith(next, ignoreCase = true) -> return
            }
        }

        if (current.equals(next, ignoreCase = true) ||
            current.endsWith(next, ignoreCase = true)
        ) return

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
        if (suffix.isNotBlank()) {
            if (text.isNotEmpty()) text.append(' ')
            text.append(suffix)
        }
    }
}

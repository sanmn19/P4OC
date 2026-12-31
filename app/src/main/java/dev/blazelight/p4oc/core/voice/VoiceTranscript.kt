package dev.blazelight.p4oc.core.voice

/** Shared transcript accumulation for streaming voice controllers. */
internal object VoiceTranscript {
    data class Finalized(val utterance: String, val transcript: String)

    /** Joins a committed dictation transcript with the current partial utterance. */
    fun join(committed: String, partial: String): String =
        listOf(committed.trim(), partial.trim())
            .filter(String::isNotEmpty)
            .joinToString(" ")

    /**
     * Closes the current utterance: [Finalized.utterance] is what continuous voice mode acts on,
     * while [Finalized.transcript] is the accumulated composer text across pauses.
     */
    fun finalize(committed: String, partial: String): Finalized {
        val utterance = partial.trim()
        return Finalized(utterance = utterance, transcript = join(committed, utterance))
    }
}

/**
 * Accumulates streamed transcript lines for dictation. Completed lines stay in order; updates to the
 * active line replace that line's text instead of appending a duplicate, and late updates to a line
 * already finalized by silence replace the original entry by line id.
 */
internal class StreamingLineTranscript {
    private val lines = linkedMapOf<Long, String>()
    private var activeId: Long? = null
    private var activeText: String = ""

    fun onPartial(lineId: Long, text: String): String {
        val previous = activeId
        if (previous != null && previous != lineId && activeText.isNotEmpty()) {
            lines[previous] = activeText
        }
        activeId = lineId
        activeText = text.trim()
        return text()
    }

    fun onComplete(lineId: Long, text: String): String {
        lines[lineId] = text.trim()
        if (activeId == lineId) {
            activeId = null
            activeText = ""
        }
        return text()
    }

    fun commitActive(text: String = activeText): String {
        val id = activeId
        if (id != null) {
            lines[id] = text.trim()
            activeId = null
            activeText = ""
        }
        return text()
    }

    fun text(): String {
        val merged = LinkedHashMap(lines)
        val id = activeId
        if (id != null && activeText.isNotEmpty()) merged[id] = activeText
        return merged.values.filter(String::isNotBlank).joinToString(" ")
    }

    fun clear() {
        lines.clear()
        activeId = null
        activeText = ""
    }
}

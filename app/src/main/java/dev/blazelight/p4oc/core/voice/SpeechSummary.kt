package dev.blazelight.p4oc.core.voice

/**
 * Turns an agent reply into something worth hearing in a car: no markdown, no code, no URLs, and
 * only the opening of the answer rather than the whole thing.
 */
object SpeechSummary {

    private const val MAX_CHARS = 320
    private const val MAX_SENTENCES = 3

    private val FENCE = Regex("```[\\s\\S]*?```")
    private val INLINE_CODE = Regex("`[^`]*`")
    private val IMAGE = Regex("!\\[[^]]*]\\([^)]*\\)")
    private val LINK = Regex("\\[([^]]*)]\\([^)]*\\)")
    private val BARE_URL = Regex("https?://\\S+")
    private val BULLET = Regex("^\\s*(?:[-*+]|\\d+[.)])\\s+", RegexOption.MULTILINE)
    private val HEADING = Regex("^\\s*#{1,6}\\s*", RegexOption.MULTILINE)
    private val EMPHASIS = Regex("(\\*\\*|__|\\*|_)")
    private val SPACES = Regex("\\s+")
    private val SENTENCE_END = Regex("(?<=[.!?])\\s+")

    @Suppress("ReturnCount")
    fun summarize(text: String?): String {
        if (text.isNullOrBlank()) return ""
        val plain = strip(text)
        if (plain.isBlank()) return ""
        val sentences = plain.split(SENTENCE_END).filter { it.isNotBlank() }
        val head = sentences.take(MAX_SENTENCES).joinToString(" ").ifBlank { plain }
        return if (head.length <= MAX_CHARS) head else head.take(MAX_CHARS - 1).trimEnd() + "…"
    }

    /** Removes formatting and non-spoken content while keeping the prose. */
    fun strip(text: String): String = text
        .replace(FENCE, " code omitted. ")
        .replace(IMAGE, "")
        .replace(LINK, "$1")
        .replace(INLINE_CODE, " ")
        .replace(BARE_URL, " ")
        .replace(HEADING, "")
        .replace(BULLET, "")
        .replace(EMPHASIS, "")
        .replace(SPACES, " ")
        .trim()
}

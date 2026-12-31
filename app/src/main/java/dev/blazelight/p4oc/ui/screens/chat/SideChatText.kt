package dev.blazelight.p4oc.ui.screens.chat

/** Maximum number of characters kept from a selected quote before it enters the composer. */
internal const val MAX_QUOTE_CHARS = 4000

/**
 * Trims outer whitespace from a raw selection and bounds it so a long selection cannot bloat the
 * persisted composer state or the outgoing prompt.
 */
internal fun normalizeQuoteSelection(text: String): String =
    text.trim().take(MAX_QUOTE_CHARS)

/** True when trimming and bounding [text] would discard part of the selection. */
internal fun isQuoteTruncated(text: String): Boolean =
    text.trim().length > MAX_QUOTE_CHARS

/**
 * Builds the prompt payload for a composer quote:
 * - a blank quote leaves the typed text untouched,
 * - a blank text sends just the quoted block,
 * - otherwise the quote block and text are separated by a blank line.
 */
internal fun formatQuotedPrompt(quote: String, text: String): String {
    val normalizedQuote = normalizeQuoteSelection(quote)
    if (normalizedQuote.isEmpty()) return text
    val quoted = normalizedQuote.lineSequence().joinToString("\n") { line -> "> $line" }
    return if (text.isBlank()) quoted else "$quoted\n\n$text"
}

/** Content check shared by the composer and send path so a staged quote is sendable on its own. */
internal fun composerHasContent(text: String, attachedCount: Int, quoteText: String): Boolean =
    text.isNotBlank() || attachedCount > 0 || quoteText.isNotBlank()

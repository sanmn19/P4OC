package dev.blazelight.p4oc.ui.components.chat

import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.domain.model.agentMessage

/** A resolved quote range inside one selectable block of the chat timeline. */
internal data class QuoteHighlightRange(
    val anchorKey: String,
    val start: Int,
    val end: Int,
)

/** One rendered text block and the anchor key [SelectableQuoteText] is attached to. */
internal data class AnchorTextBlock(
    val anchorKey: String,
    val text: String,
)

/**
 * Builds display-text blocks with the same anchor keys [StreamingMarkdown] passes to
 * [SelectableQuoteText], in timeline order, for resolving server-stored quote marks.
 */
internal fun anchorTextBlocks(messages: List<MessageWithParts>): List<AnchorTextBlock> = buildList {
    messages.forEach { messageWithParts ->
        val message = messageWithParts.message
        val agent = messageWithParts.agentMessage()
        if (agent != null) {
            addAll(markdownAnchorBlocks(agent.text, "msg:${message.id}:agent"))
            return@forEach
        }
        when (message) {
            is Message.User -> {
                val text = messageWithParts.parts
                    .filterIsInstance<Part.Text>()
                    .filter { !it.synthetic && !it.ignored && it.text.isNotBlank() }
                    .joinToString("\n") { it.text }
                if (text.isNotBlank()) addAll(markdownAnchorBlocks(text, "msg:${message.id}:user"))
            }
            is Message.Assistant -> {
                messageWithParts.parts.forEach { part ->
                    if (part is Part.Text) {
                        addAll(markdownAnchorBlocks(part.text, "msg:${part.messageID}:part:${part.id}"))
                    }
                }
            }
        }
    }
}

private fun markdownAnchorBlocks(text: String, prefix: String): List<AnchorTextBlock> = buildList {
    parseMarkdownBlocks(text).forEach { block ->
        val base = "$prefix:${block.key}"
        when (block) {
            is MarkdownBlock.Paragraph -> add(
                AnchorTextBlock("$base:p", inlineMarkdownDisplayText(block.lines.joinToString("\n").trim())),
            )
            is MarkdownBlock.Heading -> add(
                AnchorTextBlock("$base:h", inlineMarkdownDisplayText(block.text)),
            )
            is MarkdownBlock.ListBlock -> block.items.forEachIndexed { index, item ->
                add(AnchorTextBlock("$base:i$index", inlineMarkdownDisplayText(item.text)))
            }
            is MarkdownBlock.Quote -> add(
                AnchorTextBlock("$base:q", inlineMarkdownDisplayText(block.lines.joinToString("\n"))),
            )
            is MarkdownBlock.CodeFence -> add(AnchorTextBlock("$base:c", block.code))
            is MarkdownBlock.Table -> block.rows.forEachIndexed { rowIndex, row ->
                row.forEachIndexed { columnIndex, cell ->
                    add(
                        AnchorTextBlock(
                            "$base:r${rowIndex}c$columnIndex",
                            inlineMarkdownDisplayText(cell),
                        ),
                    )
                }
            }
            is MarkdownBlock.Rule -> Unit
        }
    }
}

/**
 * Matches desktop quote marks (in document order) to rendered blocks, returning display offsets.
 * Marks from desktop carry renderer-only bidi marks/space variants and markdown syntax may still
 * appear in bold-wrapped cells, so matching ignores those characters while preserving indices.
 */
internal fun resolveMiniAgentHighlights(
    blocks: List<AnchorTextBlock>,
    marks: List<String>,
): List<QuoteHighlightRange> {
    if (blocks.isEmpty() || marks.isEmpty()) return emptyList()
    val normalized = blocks.map { block -> block to normalizeForQuoteMatch(block.text) }
    val resolved = mutableListOf<QuoteHighlightRange>()
    var blockCursor = 0
    for (mark in marks) {
        val needle = normalizeForQuoteMatch(mark).text
        if (needle.isEmpty()) continue
        val matchIndex = (blockCursor until normalized.size).firstOrNull { index ->
            normalized[index].second.text.contains(needle)
        }
        if (matchIndex != null) {
            val (block, haystack) = normalized[matchIndex]
            val at = haystack.text.indexOf(needle)
            val start = haystack.starts[at]
            val end = haystack.ends[at + needle.length - 1]
            if (end > start && end <= block.text.length) {
                resolved += QuoteHighlightRange(block.anchorKey, start, end)
                blockCursor = matchIndex
            }
        }
    }
    return resolved.distinct()
}

private class NormalizedMatch(
    val text: String,
    val starts: IntArray,
    val ends: IntArray,
)

private fun normalizeForQuoteMatch(raw: String): NormalizedMatch {
    val text = StringBuilder(raw.length)
    val starts = ArrayList<Int>(raw.length)
    val ends = ArrayList<Int>(raw.length)
    raw.forEachIndexed { index, char ->
        if (char in QUOTE_MATCH_IGNORED_CHARS || char.isQuoteMatchSpace()) return@forEachIndexed
        text.append(char)
        starts.add(index)
        ends.add(index + 1)
    }
    return NormalizedMatch(text.toString(), starts.toIntArray(), ends.toIntArray())
}

private fun Char.isQuoteMatchSpace(): Boolean =
    isWhitespace() || this == '\u202f' || this == '\u00a0'

private val QUOTE_MATCH_IGNORED_CHARS = setOf(
    '`',
    '*',
    '\u200e',
    '\u200f',
    '\u202a',
    '\u202b',
    '\u202c',
    '\u202d',
    '\u202e',
    '\u2066',
    '\u2067',
    '\u2068',
    '\u2069',
)

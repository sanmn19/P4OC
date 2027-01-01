@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE", "MatchingDeclarationName")

package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.Selection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme

/** A selected passage, with the exact anchor/range needed to re-highlight it in its message. */
data class QuoteSelection(
    val text: String,
    val anchorKey: String? = null,
    val start: Int = 0,
    val end: Int = 0,
)

/** Chat-level quote/ask actions offered when message text is selected. */
data class QuoteSelectionActions(
    val onQuote: (String) -> Unit,
    val onQuoteInSideChat: (String) -> Unit,
    val onAsk: (QuoteSelection) -> Unit = {},
)

/** A quoted passage still highlighted in chat; tapping it reopens its mini-agent thread. */
data class MiniAgentHighlight(
    val threadId: Long,
    val anchorKey: String,
    val start: Int,
    val end: Int,
    val isOpen: Boolean = false,
)

data class MiniAgentHighlightActions(
    val highlights: List<MiniAgentHighlight> = emptyList(),
    val onOpen: (Long) -> Unit = {},
)

/** Null outside chat surfaces so other markdown usages keep plain, non-quote text. */
val LocalQuoteSelectionActions: ProvidableCompositionLocal<QuoteSelectionActions?> =
    compositionLocalOf { null }

val LocalMiniAgentHighlights: ProvidableCompositionLocal<MiniAgentHighlightActions> =
    compositionLocalOf { MiniAgentHighlightActions() }

/**
 * Extracts the selected substring from a single text block. Compose reports anchors with their
 * offsets and selectable ids; cross-block selections cannot be mapped to one [AnnotatedString]
 * and intentionally return empty rather than guessing.
 */
internal fun selectedQuoteText(selection: Selection?, text: AnnotatedString): String {
    val current = selection ?: return ""
    val start = current.start
    val end = current.end
    val length = text.length
    val from = minOf(start.offset, end.offset).coerceIn(0, length)
    val to = maxOf(start.offset, end.offset).coerceIn(0, length)
    return if (start.selectableId == end.selectableId && from < to) {
        text.text.substring(from, to)
    } else {
        ""
    }
}

/**
 * Resolves a selection to trimmed display-text offsets plus its block anchor. Returns null for
 * cross-block or whitespace-only selections.
 */
internal fun selectedQuoteSelection(
    selection: Selection?,
    text: AnnotatedString,
    anchorKey: String?,
): QuoteSelection? {
    val current = selection?.takeIf { selectedQuoteText(it, text).isNotEmpty() } ?: return null
    val length = text.length
    var start = minOf(current.start.offset, current.end.offset).coerceIn(0, length)
    var end = maxOf(current.start.offset, current.end.offset).coerceIn(0, length)
    while (start < end && text.text[start].isWhitespace()) start++
    while (end > start && text.text[end - 1].isWhitespace()) end--
    return if (start >= end) {
        null
    } else {
        QuoteSelection(
            text = text.text.substring(start, end),
            anchorKey = anchorKey,
            start = start,
            end = end,
        )
    }
}

/**
 * Solid accent fill for a quoted mini-agent passage, with the higher-contrast of black/white text
 * (black vs white crossover at luminance 0.179). A low-alpha tint is too easy to miss on chat text.
 */
internal fun miniAgentHighlightStyle(accent: Color): SpanStyle = SpanStyle(
    background = accent,
    color = if (accent.luminance() > 0.179f) Color.Black else Color.White,
)

/**
 * Adds background + clickable link annotations over this block's saved mini-agent quotes. The
 * rendered text itself is unchanged, so selection offsets stay valid.
 */
internal fun applyMiniAgentHighlights(
    text: AnnotatedString,
    anchorKey: String?,
    highlights: List<MiniAgentHighlight>,
    style: SpanStyle,
    onOpen: (Long) -> Unit,
): AnnotatedString {
    val matching = if (anchorKey == null) {
        emptyList()
    } else {
        highlights.filter { highlight ->
            highlight.anchorKey == anchorKey &&
                highlight.start >= 0 &&
                highlight.end <= text.length &&
                highlight.start < highlight.end
        }
    }
    if (matching.isEmpty()) return text
    val builder = AnnotatedString.Builder(text)
    matching.forEach { highlight ->
        builder.addLink(
            LinkAnnotation.Clickable(
                tag = "mini-agent-${highlight.threadId}",
                styles = TextLinkStyles(style = style),
                linkInteractionListener = { onOpen(highlight.threadId) },
            ),
            highlight.start,
            highlight.end,
        )
    }
    return builder.toAnnotatedString()
}

/**
 * Selectable chat text with Quote / Quote in side chat context-menu actions. The controlled
 * `SelectionContainer` overload is internal in foundation 1.10.2; it is used here (file-level
 * suppression) because it is the only way to read the selected range for custom menu actions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("FunctionNaming", "LongParameterList", "LongMethod")
@Composable
fun SelectableQuoteText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    anchorKey: String? = null,
) {
    val actions = LocalQuoteSelectionActions.current
    if (actions == null) {
        Text(
            text = text,
            style = style,
            color = color,
            modifier = modifier,
            maxLines = maxLines,
            overflow = overflow,
            softWrap = softWrap,
        )
        return
    }
    var selection by remember(text) { mutableStateOf<Selection?>(null) }
    val currentSelection = rememberUpdatedState(selection)
    val currentOnQuote = rememberUpdatedState(actions.onQuote)
    val currentOnQuoteInSideChat = rememberUpdatedState(actions.onQuoteInSideChat)
    val currentOnAsk = rememberUpdatedState(actions.onAsk)
    val highlightActions = LocalMiniAgentHighlights.current
    val currentOnOpenHighlight = rememberUpdatedState(highlightActions.onOpen)
    val accent = LocalOpenCodeTheme.current.accent
    val highlightStyle = remember(accent) { miniAgentHighlightStyle(accent) }
    val displayText = remember(
        text,
        anchorKey,
        highlightActions.highlights,
        highlightStyle,
    ) {
        applyMiniAgentHighlights(
            text = text,
            anchorKey = anchorKey,
            highlights = highlightActions.highlights,
            style = highlightStyle,
            onOpen = { threadId -> currentOnOpenHighlight.value(threadId) },
        )
    }
    val quoteLabel = stringResource(R.string.quote_action)
    val quoteInSideChatLabel = stringResource(R.string.quote_in_side_chat_action)
    val askLabel = stringResource(R.string.quote_ask_action)
    SelectionContainer(
        modifier = modifier.appendTextContextMenuComponents {
            item(key = "quote", label = quoteLabel) {
                val selected = selectedQuoteText(currentSelection.value, displayText)
                if (selected.isNotBlank()) currentOnQuote.value(selected)
                close()
            }
            item(key = "quote_side_chat", label = quoteInSideChatLabel) {
                val selected = selectedQuoteText(currentSelection.value, displayText)
                if (selected.isNotBlank()) currentOnQuoteInSideChat.value(selected)
                close()
            }
            item(key = "ask", label = askLabel) {
                val selected = selectedQuoteSelection(currentSelection.value, displayText, anchorKey)
                if (selected != null) {
                    selection = null
                    currentOnAsk.value(selected)
                }
                close()
            }
        },
        selection = selection,
        onSelectionChange = { selection = it },
    ) {
        Text(
            text = displayText,
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = overflow,
            softWrap = softWrap,
        )
    }
}

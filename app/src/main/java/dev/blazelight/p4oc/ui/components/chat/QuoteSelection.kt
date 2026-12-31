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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import dev.blazelight.p4oc.R

/** Chat-level quote actions offered when message text is selected. */
data class QuoteSelectionActions(
    val onQuote: (String) -> Unit,
    val onQuoteInSideChat: (String) -> Unit,
)

/** Null outside chat surfaces so other markdown usages keep plain, non-quote text. */
val LocalQuoteSelectionActions: ProvidableCompositionLocal<QuoteSelectionActions?> =
    compositionLocalOf { null }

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
 * Selectable chat text with Quote / Quote in side chat context-menu actions. The controlled
 * `SelectionContainer` overload is internal in foundation 1.10.2; it is used here (file-level
 * suppression) because it is the only way to read the selected range for custom menu actions.
 */
@OptIn(ExperimentalFoundationApi::class)
@Suppress("FunctionNaming", "LongParameterList")
@Composable
fun SelectableQuoteText(
    text: AnnotatedString,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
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
    val quoteLabel = stringResource(R.string.quote_action)
    val quoteInSideChatLabel = stringResource(R.string.quote_in_side_chat_action)
    SelectionContainer(
        modifier = modifier.appendTextContextMenuComponents {
            item(key = "quote", label = quoteLabel) {
                val selected = selectedQuoteText(currentSelection.value, text)
                if (selected.isNotBlank()) currentOnQuote.value(selected)
                close()
            }
            item(key = "quote_side_chat", label = quoteInSideChatLabel) {
                val selected = selectedQuoteText(currentSelection.value, text)
                if (selected.isNotBlank()) currentOnQuoteInSideChat.value(selected)
                close()
            }
        },
        selection = selection,
        onSelectionChange = { selection = it },
    ) {
        Text(
            text = text,
            style = style,
            color = color,
            maxLines = maxLines,
            overflow = overflow,
            softWrap = softWrap,
        )
    }
}

package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing

/** Every side chat of the current main chat, including closed/hidden ones, newest updated first. */
internal fun pickerSideChats(sideChats: List<SideChatInfo>): List<SideChatInfo> =
    sideChats.sortedByDescending { it.updatedAt }

/**
 * Modal picker opened from the chat overflow's "Side chats" action. Selecting a row reopens the
 * side chat; closed rows remain listed so they can be explicitly reopened.
 */
@Composable
@Suppress("FunctionNaming", "LongMethod")
fun SideChatPicker(
    sideChats: List<SideChatInfo>,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    val sorted = remember(sideChats) { pickerSideChats(sideChats) }
    val title = stringResource(R.string.side_chats_menu)
    val closeDescription = stringResource(R.string.side_chat_picker_close_description)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.xl),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("side_chat_picker"),
                shape = RectangleShape,
                color = theme.backgroundPanel,
                border = BorderStroke(Sizing.strokeMd, theme.border),
            ) {
                Column(
                    modifier = Modifier.padding(Spacing.md),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleSmall,
                            color = theme.text,
                        )
                        Text(
                            text = "✕",
                            style = MaterialTheme.typography.bodyMedium,
                            color = theme.textMuted,
                            modifier = Modifier
                                .clickable(role = Role.Button, onClick = onDismiss)
                                .semantics { contentDescription = closeDescription }
                                .testTag("side_chat_picker_close")
                                .padding(Spacing.xs),
                        )
                    }
                    if (sorted.isEmpty()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("side_chat_picker_empty")
                                .padding(vertical = Spacing.md),
                            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                        ) {
                            Text(
                                text = stringResource(R.string.side_chats_empty),
                                style = MaterialTheme.typography.bodySmall,
                                color = theme.textMuted,
                            )
                            Text(
                                text = stringResource(R.string.side_chats_empty_hint),
                                style = MaterialTheme.typography.labelSmall,
                                color = theme.textMuted,
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = Sizing.embeddedScrollMaxHeight)
                                .verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
                        ) {
                            sorted.forEach { chat ->
                                SideChatPickerRow(
                                    chat = chat,
                                    onSelect = onSelect,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun SideChatPickerRow(
    chat: SideChatInfo,
    onSelect: (String) -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    val fallbackTitle = stringResource(R.string.side_chat_title)
    val stateLabel = stringResource(
        if (chat.isOpen) R.string.side_chat_open_label else R.string.side_chat_closed_label,
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button) { onSelect(chat.sessionId) }
            .testTag("side_chat_picker_row_${chat.sessionId}")
            .padding(vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stateLabel,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = if (chat.isOpen) theme.accent else theme.textMuted,
        )
        Text(
            text = chat.title.ifBlank { fallbackTitle },
            style = MaterialTheme.typography.bodySmall,
            color = if (chat.isOpen) theme.text else theme.textMuted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "›",
            style = MaterialTheme.typography.labelSmall,
            color = theme.textMuted,
        )
    }
}

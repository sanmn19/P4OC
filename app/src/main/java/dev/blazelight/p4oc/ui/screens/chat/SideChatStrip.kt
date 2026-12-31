package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.domain.model.SessionPresence
import dev.blazelight.p4oc.domain.model.SessionStatus
import dev.blazelight.p4oc.ui.components.status.SessionStatusDot
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing

internal const val MAX_PINNED_SIDE_CHATS = 3

/**
 * Splits the side chats shown in [ChatScreen]'s pinned strip into the rows that fit and the
 * overflow count hidden behind the "+N more side chats" picker affordance.
 *
 * Closed/hidden side chats never appear in the strip; open chats are ordered most recently
 * active first, then most recently updated, so the active conversation stays at the top.
 */
internal fun pinnedSideChats(sideChats: List<SideChatInfo>): Pair<List<SideChatInfo>, Int> {
    val open = sideChats
        .filter { it.isOpen }
        .sortedWith(
            compareByDescending<SideChatInfo> { it.isActive }.thenByDescending { it.updatedAt },
        )
    val pinned = open.take(MAX_PINNED_SIDE_CHATS)
    return pinned to (open.size - pinned.size)
}

/** Pinned side chats of the current main chat, capped at [MAX_PINNED_SIDE_CHATS]. */
@Composable
@Suppress("FunctionNaming")
fun SideChatStrip(
    sideChats: List<SideChatInfo>,
    onOpen: (String) -> Unit,
    onClose: (String) -> Unit,
    onMore: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val (pinned, overflow) = remember(sideChats) { pinnedSideChats(sideChats) }
    if (pinned.isEmpty()) return
    val theme = LocalOpenCodeTheme.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("side_chat_strip")
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        pinned.forEach { chat ->
            SideChatRow(
                chat = chat,
                onOpen = onOpen,
                onClose = onClose,
            )
        }
        if (overflow > 0) {
            val moreLabel = stringResource(R.string.side_chat_more, overflow)
            Text(
                text = moreLabel,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = theme.accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onMore)
                    .semantics { contentDescription = moreLabel }
                    .testTag("side_chat_more")
                    .padding(vertical = Spacing.xs),
            )
        }
    }
}

@Composable
@Suppress("FunctionNaming", "LongMethod")
private fun SideChatRow(
    chat: SideChatInfo,
    onOpen: (String) -> Unit,
    onClose: (String) -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    val label = stringResource(R.string.side_chat_label)
    val fallbackTitle = stringResource(R.string.side_chat_title)
    val closeDescription = stringResource(R.string.side_chat_close_description)
    val title = chat.title.ifBlank { fallbackTitle }
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clickable(role = Role.Button) { onOpen(chat.sessionId) }
                    .testTag("side_chat_row_${chat.sessionId}")
                    .padding(vertical = Spacing.xxs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SessionStatusDot(
                    presence = sideChatPresence(chat.status),
                    size = Sizing.indicatorDot,
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = theme.secondary,
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Text(
                text = "✕",
                style = MaterialTheme.typography.labelSmall,
                color = theme.textMuted,
                modifier = Modifier
                    .clickable(role = Role.Button) { onClose(chat.sessionId) }
                    .semantics { contentDescription = closeDescription }
                    .testTag("side_chat_close_${chat.sessionId}")
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
            )
        }
        chat.lastLine?.takeIf { it.isNotBlank() }?.let { line ->
            Text(
                text = line,
                style = MaterialTheme.typography.labelSmall,
                color = theme.textMuted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = Spacing.lg),
            )
        }
    }
}

/** Pinned Main chat row shown at the top of a side-chat tab's composer region. */
@Composable
@Suppress("FunctionNaming")
fun MainChatRow(
    mainChat: MainChatRef,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val label = stringResource(R.string.main_chat_row_label)
    val fallbackTitle = stringResource(R.string.main_chat_label)
    val title = mainChat.title.ifBlank { fallbackTitle }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onOpen)
            .testTag("main_chat_row")
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = theme.secondary,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = theme.text,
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

private fun sideChatPresence(status: SessionStatus?): SessionPresence = when (status) {
    is SessionStatus.Busy -> SessionPresence.BUSY
    is SessionStatus.Retry -> SessionPresence.RETRYING
    else -> SessionPresence.IDLE
}

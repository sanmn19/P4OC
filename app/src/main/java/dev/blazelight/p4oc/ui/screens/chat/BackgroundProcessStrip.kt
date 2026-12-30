package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Spacing
import kotlinx.coroutines.delay

/** Running background shells for this chat, pinned above the model picker. Only Stop is clickable. */
@Suppress("FunctionNaming")
@Composable
internal fun BackgroundProcessStrip(
    processes: List<ChatViewModel.BackgroundProcess>,
    onStop: (String) -> Unit,
) {
    if (processes.isEmpty()) return
    val theme = LocalOpenCodeTheme.current
    val now by produceState(System.currentTimeMillis(), processes) {
        while (true) {
            value = System.currentTimeMillis()
            delay(ELAPSED_TICK_MS)
        }
    }
    Surface(color = theme.backgroundPanel, shape = RectangleShape) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("background_process_strip")
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
        ) {
            processes.forEach { process ->
                BackgroundProcessRow(process = process, now = now, onStop = onStop)
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun BackgroundProcessRow(
    process: ChatViewModel.BackgroundProcess,
    now: Long,
    onStop: (String) -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    val commandLine = process.command
        .lineSequence()
        .firstOrNull { it.isNotBlank() }
        ?.trim()
        .orEmpty()
        .ifBlank { "shell" }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("background_process_${process.id}")
            .padding(vertical = Spacing.xxs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = if (process.stopping) "◌" else "●",
            style = MaterialTheme.typography.labelSmall,
            color = if (process.stopping) theme.textMuted else theme.primary,
        )
        Text(
            text = commandLine,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            color = if (process.stopping) theme.textMuted else theme.text,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        formatBackgroundProcessElapsed(process.startedAt, now)?.let { elapsed ->
            Text(
                text = elapsed,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = theme.textMuted,
                maxLines = 1,
            )
        }
        if (process.stopping) {
            Text(
                text = stringResource(R.string.chat_background_process_stopping),
                style = MaterialTheme.typography.labelSmall,
                color = theme.textMuted,
                modifier = Modifier.testTag("background_process_stopping_${process.id}"),
            )
        } else {
            Text(
                text = stringResource(R.string.chat_background_process_stop),
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                color = theme.accent,
                modifier = Modifier
                    .clickable(role = Role.Button) { onStop(process.id) }
                    .testTag("background_process_stop_${process.id}")
                    .padding(horizontal = Spacing.xs, vertical = Spacing.xxs),
            )
        }
    }
}

private const val ELAPSED_TICK_MS = 1_000L

@Suppress("MagicNumber")
internal fun formatBackgroundProcessElapsed(startedAt: Long?, now: Long): String? {
    if (startedAt == null) return null
    val elapsedSeconds = ((now - startedAt) / 1000L).coerceAtLeast(0L)
    return when {
        elapsedSeconds < 60 -> "${elapsedSeconds}s"
        elapsedSeconds < 3600 -> "${elapsedSeconds / 60}m"
        else -> "${elapsedSeconds / 3600}h ${(elapsedSeconds % 3600) / 60}m"
    }
}

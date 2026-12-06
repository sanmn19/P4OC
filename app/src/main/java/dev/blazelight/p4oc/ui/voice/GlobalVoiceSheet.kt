package dev.blazelight.p4oc.ui.voice

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import dev.blazelight.p4oc.core.voice.GlobalVoiceController
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Spacing

/**
 * App-wide voice mode on Home: listening state, what was heard, the confirmation question and any
 * chats found by the last search.
 */
@Suppress("FunctionNaming", "LongMethod")
@Composable
fun GlobalVoiceSheetContent(
    state: GlobalVoiceController.State,
    onPick: (GlobalVoiceController.ChatChoice) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val confirming = state.phase == GlobalVoiceController.Phase.Confirming
    val exitDescription = stringResource(R.string.global_voice_exit)
    val banner = if (confirming) theme.error else theme.success

    Column(modifier = modifier.fillMaxWidth().testTag("global_voice_sheet")) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(banner)
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.voice_mode),
                    style = MaterialTheme.typography.titleSmall,
                    color = theme.background,
                )
                Text(
                    text = when (state.phase) {
                        GlobalVoiceController.Phase.Listening -> stringResource(R.string.global_voice_listening)
                        GlobalVoiceController.Phase.Confirming -> stringResource(R.string.global_voice_confirming)
                        GlobalVoiceController.Phase.Working -> stringResource(R.string.global_voice_working)
                        GlobalVoiceController.Phase.Speaking -> stringResource(R.string.global_voice_speaking)
                        GlobalVoiceController.Phase.Off -> ""
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = theme.background.copy(alpha = 0.8f),
                )
                (state.question ?: state.heard)?.let { line ->
                    Text(
                        text = line,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = theme.background.copy(alpha = 0.7f),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Text(
                text = "✕",
                style = MaterialTheme.typography.bodyMedium,
                color = theme.background,
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onStop)
                    .semantics { contentDescription = exitDescription }
                    .testTag("global_voice_exit")
                    .padding(Spacing.xs),
            )
        }
        state.message?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = theme.error,
                modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.xs),
            )
        }
        state.choices.forEachIndexed { index, choice ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onPick(choice) }
                    .testTag("global_voice_choice_${index + 1}")
                    .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            ) {
                Text(
                    text = "${index + 1}. ${choice.title}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = theme.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = choice.project,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = stringResource(R.string.global_voice_hint),
            style = MaterialTheme.typography.bodySmall,
            color = theme.textMuted,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
        )
    }
}

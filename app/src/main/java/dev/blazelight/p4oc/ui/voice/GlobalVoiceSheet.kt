package dev.blazelight.p4oc.ui.voice

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.core.voice.GlobalVoiceController
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing
import kotlin.math.PI
import kotlin.math.sin

/**
 * App-wide voice mode on Home: listening state, what was heard, the confirmation question and any
 * chats found by the last search.
 */
@Suppress("FunctionNaming", "LongMethod", "MagicNumber")
@Composable
fun GlobalVoiceSheetContent(
    state: GlobalVoiceController.State,
    onPick: (GlobalVoiceController.ChatChoice) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val capturing = state.phase == GlobalVoiceController.Phase.Capturing
    val confirming = state.phase == GlobalVoiceController.Phase.Confirming
    val exitDescription = stringResource(R.string.global_voice_exit)
    val banner = if (capturing || confirming) theme.error else theme.success
    val wave = rememberInfiniteTransition(label = "global-voice-wave")
    val phase by wave.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )
    val amplitude = 6f + state.level.coerceIn(0f, 1f) * 22f

    Column(modifier = modifier.fillMaxWidth().testTag("global_voice_sheet")) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(44.dp)
                .background(banner)
                .testTag("global_voice_wave"),
        ) {
            val mid = size.height / 2f
            val waveColor = Color.White.copy(alpha = 0.55f)
            repeat(3) { index ->
                val path = Path()
                val shift = phase + index * 0.9f
                val amp = amplitude * (1f - index * 0.25f)
                var x = 0f
                while (x <= size.width) {
                    val y = mid + sin((x / size.width) * 4 * PI.toFloat() + shift) * amp
                    if (x == 0f) path.moveTo(x, y) else path.lineTo(x, y)
                    x += 8f
                }
                drawPath(path, waveColor, style = Stroke(width = Sizing.strokeThick.toPx()))
            }
        }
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
                        GlobalVoiceController.Phase.Capturing -> stringResource(R.string.voice_mode_recording)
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

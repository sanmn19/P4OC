package dev.blazelight.p4oc.ui.screens.chat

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
import dev.blazelight.p4oc.core.voice.VoiceModeController
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing
import kotlin.math.PI
import kotlin.math.sin

/**
 * Header shown while hands-free voice mode is on: a green band whose waves move with the incoming
 * audio, the current phase, and the last thing that was heard.
 */
@Suppress("FunctionNaming", "MagicNumber", "LongMethod")
@Composable
fun VoiceModeHeader(
    state: VoiceModeController.State,
    chatTitle: String,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val wave = rememberInfiniteTransition(label = "voice-wave")
    val phase by wave.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "phase",
    )
    // Green while waiting for the wake word, red from the wake word until the request is sent.
    val capturing = state.phase == VoiceModeController.Phase.Capturing
    val banner = if (capturing) theme.error else theme.success
    val amplitude = 6f + state.level.coerceIn(0f, 1f) * 22f
    val speaking = state.phase == VoiceModeController.Phase.Speaking

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(banner)
            .testTag("voice_mode_header"),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp),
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
                .padding(horizontal = Spacing.md, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = chatTitle,
                    style = MaterialTheme.typography.titleSmall,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = when (state.phase) {
                        VoiceModeController.Phase.Listening ->
                            stringResource(R.string.voice_mode_listening)
                        VoiceModeController.Phase.Capturing ->
                            stringResource(R.string.voice_mode_recording)
                        VoiceModeController.Phase.Thinking ->
                            stringResource(R.string.voice_mode_thinking)
                        VoiceModeController.Phase.Speaking ->
                            stringResource(R.string.voice_mode_speaking)
                        VoiceModeController.Phase.Off -> ""
                    },
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = Color.White.copy(alpha = 0.85f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val detail = state.message ?: state.lastHeard
                if (!detail.isNullOrBlank()) {
                    Text(
                        text = detail,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Color.White.copy(alpha = 0.7f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (speaking) {
                Text(
                    text = "◉",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White,
                )
            }
            Text(
                text = "✕",
                style = MaterialTheme.typography.bodyMedium,
                color = Color.White,
                modifier = Modifier
                    .clickable(role = Role.Button, onClick = onStop)
                    .semantics { contentDescription = "Exit voice mode" }
                    .testTag("voice_mode_exit")
                    .padding(Spacing.xs),
            )
        }
    }
}

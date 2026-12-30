package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.domain.model.AgentMessage
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing

/** Sender-styled transcript notice for an OpenCode agent-to-agent message. */
@Composable
@Suppress("FunctionNaming")
fun AgentMessageNotice(
    agentMessage: AgentMessage,
    messageId: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs)
            .testTag("agent_message_$messageId"),
    ) {
        AgentMessageHeader(agentMessage = agentMessage, messageId = messageId)
        AgentMessageBody(text = agentMessage.text)
    }
}

@Composable
@Suppress("FunctionNaming")
private fun AgentMessageHeader(
    agentMessage: AgentMessage,
    messageId: String,
) {
    val theme = LocalOpenCodeTheme.current
    val accent = if (agentMessage.urgent) theme.warning else theme.info
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.backgroundPanel)
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Text(
            text = "◆",
            color = accent,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
        )
        Text(
            text = stringResource(R.string.agent_message_title),
            color = accent,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
        )
        if (agentMessage.urgent) {
            Text(
                text = stringResource(R.string.agent_message_urgent),
                color = theme.warning,
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier.testTag("agent_message_urgent_$messageId"),
            )
        }
        Spacer(Modifier.weight(1f))
        Text(
            text = stringResource(R.string.agent_message_sender, agentMessage.senderAgent),
            color = theme.text,
            style = MaterialTheme.typography.labelMedium,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.testTag("agent_message_sender_$messageId"),
        )
    }
}

@Composable
@Suppress("FunctionNaming")
private fun AgentMessageBody(text: String) {
    val theme = LocalOpenCodeTheme.current
    val clipboardManager = LocalClipboardManager.current
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.background)
            .border(Sizing.strokeThin, theme.border, RectangleShape)
            .pointerInput(text) {
                detectTapGestures(
                    onLongPress = {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        clipboardManager.setText(AnnotatedString(text))
                    },
                )
            }
            .padding(horizontal = Spacing.md, vertical = Spacing.sm),
    ) {
        StreamingMarkdown(
            text = text,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

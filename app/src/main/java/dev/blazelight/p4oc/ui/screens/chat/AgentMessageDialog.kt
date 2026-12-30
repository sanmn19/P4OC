package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.ui.components.TuiAlertDialog
import dev.blazelight.p4oc.ui.components.TuiButton
import dev.blazelight.p4oc.ui.components.TuiLoadingIndicator
import dev.blazelight.p4oc.ui.components.TuiSwitch
import dev.blazelight.p4oc.ui.components.TuiTextButton
import dev.blazelight.p4oc.ui.components.TuiTextField
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.SemanticColors
import dev.blazelight.p4oc.ui.theme.Spacing
import dev.blazelight.p4oc.ui.theme.opencode.OpenCodeTheme

/** Two-step agent picker + message composer for the v2 A2A external-client route. */
@Composable
@Suppress("FunctionNaming", "LongMethod")
fun AgentMessageDialog(
    manager: AgentMessagingManager,
    onDismiss: () -> Unit,
) {
    val state by manager.state.collectAsStateWithLifecycle()
    val theme = LocalOpenCodeTheme.current
    var text by remember { mutableStateOf("") }
    var urgent by remember { mutableStateOf(false) }

    LaunchedEffect(state.sentTo) {
        if (state.sentTo != null) {
            manager.consumeSent()
            manager.dismiss()
            onDismiss()
        }
    }

    TuiAlertDialog(
        onDismissRequest = {
            if (!state.isSending) {
                manager.dismiss()
                onDismiss()
            }
        },
        title = stringResource(R.string.agent_message_dialog_title),
        modifier = Modifier.testTag("agent_message_dialog"),
        confirmButton = {
            if (state.selected == null) {
                TuiTextButton(
                    onClick = {
                        manager.dismiss()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.dismiss))
                }
            } else {
                TuiButton(
                    onClick = { manager.send(text, urgent) },
                    enabled = text.isNotBlank() && !state.isSending,
                    modifier = Modifier.testTag("agent_message_send"),
                ) {
                    Text(stringResource(R.string.agent_message_send))
                }
            }
        },
        dismissButton = {
            if (state.selected == null) {
                TuiTextButton(
                    onClick = {
                        manager.dismiss()
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.button_cancel))
                }
            } else {
                TuiTextButton(
                    onClick = { manager.select(null) },
                    enabled = !state.isSending,
                    modifier = Modifier.testTag("agent_message_back"),
                ) {
                    Text(stringResource(R.string.agent_message_back))
                }
            }
        },
    ) {
        val selected = state.selected
        if (selected == null) {
            AgentRecipientList(
                state = state,
                theme = theme,
                onSelect = manager::select,
                onRetry = manager::retry,
            )
        } else {
            AgentMessageComposer(
                state = state,
                selected = selected,
                text = text,
                urgent = urgent,
                theme = theme,
                onTextChange = { text = it },
                onUrgentChange = { urgent = it },
            )
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun AgentRecipientList(
    state: AgentMessagingUiState,
    theme: OpenCodeTheme,
    onSelect: (AgentRecipient) -> Unit,
    onRetry: () -> Unit,
) {
    when {
        state.isLoading -> TuiLoadingIndicator(
            text = stringResource(R.string.agent_message_loading),
            modifier = Modifier.testTag("agent_message_loading"),
        )
        state.loadFailed -> Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
            Text(
                text = stringResource(R.string.agent_message_load_failed),
                style = MaterialTheme.typography.bodySmall,
                color = theme.error,
                modifier = Modifier.testTag("agent_message_load_error"),
            )
            TuiButton(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
        state.recipients.isEmpty() -> Text(
            text = stringResource(R.string.agent_message_empty),
            style = MaterialTheme.typography.bodySmall,
            color = theme.textMuted,
            modifier = Modifier.testTag("agent_message_empty"),
        )
        else -> Column(
            modifier = Modifier.verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            state.recipients.forEach { recipient ->
                AgentRecipientRow(
                    recipient = recipient,
                    theme = theme,
                    onClick = { onSelect(recipient) },
                )
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun AgentRecipientRow(
    recipient: AgentRecipient,
    theme: OpenCodeTheme,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("agent_message_recipient_${recipient.sessionId}")
            .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Text(
            text = "◆",
            color = SemanticColors.Agent.forName(recipient.agent),
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "@${recipient.agent}",
                color = theme.text,
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            recipient.title?.let { title ->
                Text(
                    text = title,
                    color = theme.textMuted,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Text(
            text = stringResource(
                if (recipient.isBusy) R.string.agent_message_status_busy else R.string.agent_message_status_idle,
            ),
            color = if (recipient.isBusy) theme.warning else theme.textMuted,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
        )
    }
}

@Composable
@Suppress("FunctionNaming", "LongParameterList")
private fun AgentMessageComposer(
    state: AgentMessagingUiState,
    selected: AgentRecipient,
    text: String,
    urgent: Boolean,
    theme: OpenCodeTheme,
    onTextChange: (String) -> Unit,
    onUrgentChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.sm)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.agent_message_to, selected.agent),
                color = theme.text,
                style = MaterialTheme.typography.labelMedium,
                fontFamily = FontFamily.Monospace,
            )
            selected.title?.let { title ->
                Spacer(Modifier.width(Spacing.sm))
                Text(
                    text = title,
                    color = theme.textMuted,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        TuiTextField(
            value = text,
            onValueChange = onTextChange,
            enabled = !state.isSending,
            placeholder = stringResource(R.string.agent_message_placeholder),
            modifier = Modifier.testTag("agent_message_text"),
            singleLine = false,
            minLines = 3,
            maxLines = 8,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            TuiSwitch(
                checked = urgent,
                onCheckedChange = if (state.isSending) null else onUrgentChange,
                enabled = !state.isSending,
                modifier = Modifier.testTag("agent_message_urgent_switch"),
            )
            Text(
                text = stringResource(R.string.agent_message_urgent_toggle),
                color = theme.textMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (state.sendFailed) {
            Text(
                text = stringResource(R.string.agent_message_send_failed),
                color = theme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("agent_message_send_error"),
            )
        }
    }
}

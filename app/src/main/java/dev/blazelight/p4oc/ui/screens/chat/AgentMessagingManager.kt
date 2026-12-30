package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.core.network.ApiResult
import dev.blazelight.p4oc.core.network.safeApiCall
import dev.blazelight.p4oc.data.remote.dto.SendAgentMessageRequest
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AgentRecipient(
    val sessionId: String,
    val agent: String,
    val title: String?,
    val directory: String?,
    val status: String,
    val lastActive: Long,
) {
    val isBusy: Boolean get() = status == "busy"
}

data class AgentMessagingUiState(
    val recipients: List<AgentRecipient> = emptyList(),
    val isLoading: Boolean = false,
    val loadFailed: Boolean = false,
    val selected: AgentRecipient? = null,
    val isSending: Boolean = false,
    val sendFailed: Boolean = false,
    val sentTo: AgentRecipient? = null,
)

/** Loads live A2A recipients and sends external-client agent messages from the open chat. */
class AgentMessagingManager(
    private val workspaceClient: WorkspaceClient,
    private val scope: CoroutineScope,
    private val fromSessionId: String,
    private val senderAgent: () -> String,
) {
    private val _state = MutableStateFlow(AgentMessagingUiState())
    val state: StateFlow<AgentMessagingUiState> = _state.asStateFlow()

    val supportsAgentMessaging: Boolean get() = workspaceClient.supportsAgentMessaging

    fun open() {
        if (!supportsAgentMessaging) return
        _state.value = AgentMessagingUiState(isLoading = true)
        loadRecipients()
    }

    fun retry() {
        if (!supportsAgentMessaging) return
        _state.update { it.copy(isLoading = true, loadFailed = false) }
        loadRecipients()
    }

    private fun loadRecipients() {
        scope.launch {
            when (val result = safeApiCall { workspaceClient.listAgentSessions() }) {
                is ApiResult.Success -> {
                    val recipients = result.data
                        .filter { it.sessionID != fromSessionId && it.agent.isNotBlank() }
                        .sortedByDescending { it.lastActive }
                        .map { dto ->
                            AgentRecipient(
                                sessionId = dto.sessionID,
                                agent = dto.agent,
                                title = dto.title?.takeIf(String::isNotBlank),
                                directory = dto.directory,
                                status = dto.status,
                                lastActive = dto.lastActive,
                            )
                        }
                    _state.update { state ->
                        state.copy(
                            isLoading = false,
                            loadFailed = false,
                            recipients = recipients,
                            selected = state.selected?.takeIf { selected ->
                                recipients.any { it.sessionId == selected.sessionId }
                            },
                        )
                    }
                }
                is ApiResult.Error -> _state.update { it.copy(isLoading = false, loadFailed = true) }
            }
        }
    }

    fun select(recipient: AgentRecipient?) {
        _state.update { it.copy(selected = recipient, sendFailed = false) }
    }

    fun send(text: String, urgent: Boolean) {
        val target = _state.value.selected ?: return
        val body = text.trim()
        if (body.isEmpty()) {
            _state.update { it.copy(sendFailed = true) }
            return
        }
        _state.update { it.copy(isSending = true, sendFailed = false, sentTo = null) }
        scope.launch {
            val agent = senderAgent().trim().ifBlank { "agent" }
            val result = safeApiCall {
                workspaceClient.sendAgentMessage(
                    targetSessionId = target.sessionId,
                    request = SendAgentMessageRequest(
                        from = fromSessionId,
                        agent = agent,
                        text = body,
                        urgent = urgent.takeIf { it },
                    ),
                )
            }
            when (result) {
                is ApiResult.Success -> _state.update {
                    it.copy(isSending = false, sendFailed = false, selected = null, sentTo = target)
                }
                is ApiResult.Error -> _state.update { it.copy(isSending = false, sendFailed = true) }
            }
        }
    }

    fun consumeSent() {
        _state.update { it.copy(sentTo = null) }
    }

    fun dismiss() {
        _state.value = AgentMessagingUiState()
    }
}

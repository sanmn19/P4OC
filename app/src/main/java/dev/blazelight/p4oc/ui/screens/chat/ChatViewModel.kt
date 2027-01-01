package dev.blazelight.p4oc.ui.screens.chat

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.blazelight.p4oc.core.datastore.ChatSettings
import dev.blazelight.p4oc.core.datastore.NotificationSettings
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.haptic.HapticFeedback
import dev.blazelight.p4oc.core.log.AppLog
import dev.blazelight.p4oc.core.mime.FilenameMimeType
import dev.blazelight.p4oc.core.network.ApiResult
import dev.blazelight.p4oc.core.network.ConnectionState
import dev.blazelight.p4oc.core.network.ServerConnectionRegistry
import dev.blazelight.p4oc.core.network.V2FormInfo
import dev.blazelight.p4oc.core.network.safeApiCall
import dev.blazelight.p4oc.core.share.ShareInbox
import dev.blazelight.p4oc.data.media.ChatMediaLoader
import dev.blazelight.p4oc.data.media.WorkspaceChatMediaLoader
import dev.blazelight.p4oc.data.remote.dto.ExecuteCommandRequest
import dev.blazelight.p4oc.data.remote.dto.ForkSessionRequest
import dev.blazelight.p4oc.data.remote.dto.InitSessionRequest
import dev.blazelight.p4oc.data.remote.dto.ModelInput
import dev.blazelight.p4oc.data.remote.dto.PartInputDto
import dev.blazelight.p4oc.data.remote.dto.PermissionResponseRequest
import dev.blazelight.p4oc.data.remote.dto.QuestionReplyRequest
import dev.blazelight.p4oc.data.remote.dto.RevertSessionRequest
import dev.blazelight.p4oc.data.remote.dto.SendMessageRequest
import dev.blazelight.p4oc.data.remote.dto.reasoningEfforts
import dev.blazelight.p4oc.data.remote.mapper.CommandMapper
import dev.blazelight.p4oc.data.remote.mapper.SessionMapper
import dev.blazelight.p4oc.data.remote.mapper.TodoMapper
import dev.blazelight.p4oc.data.session.SessionRepositoryImpl
import dev.blazelight.p4oc.data.session.SessionUiState
import dev.blazelight.p4oc.data.session.presence
import dev.blazelight.p4oc.data.sidechat.SideChatState
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import dev.blazelight.p4oc.domain.model.*
import dev.blazelight.p4oc.domain.server.affectsCatalogIn
import dev.blazelight.p4oc.domain.session.SessionId
import dev.blazelight.p4oc.ui.components.chat.MiniAgentHighlight
import dev.blazelight.p4oc.ui.components.chat.QuoteSelection
import dev.blazelight.p4oc.ui.components.chat.SelectedFile
import dev.blazelight.p4oc.ui.components.chat.anchorTextBlocks
import dev.blazelight.p4oc.ui.components.chat.toOpenCodeFileUrl
import dev.blazelight.p4oc.ui.navigation.Screen
import dev.blazelight.p4oc.ui.screens.chat.miniagent.MiniAgentLayout
import dev.blazelight.p4oc.ui.screens.chat.miniagent.MiniAgentManager
import dev.blazelight.p4oc.ui.screens.chat.miniagent.MiniAgentScroll
import dev.blazelight.p4oc.ui.screens.chat.miniagent.MiniAgentSessionKey
import dev.blazelight.p4oc.ui.screens.chat.miniagent.MiniAgentSessionUi
import dev.blazelight.p4oc.ui.screens.chat.miniagent.miniAgentHighlightsFrom
import dev.blazelight.p4oc.ui.screens.chat.miniagent.parseServerMiniAgentThreads
import dev.blazelight.p4oc.ui.screens.chat.miniagent.resolveServerMiniAgentThreads
import dev.blazelight.p4oc.ui.screens.chat.miniagent.revision
import dev.blazelight.p4oc.ui.screens.files.upload.UploadCoordinator
import dev.blazelight.p4oc.ui.screens.files.upload.UploadSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Slim coordinator — delegates to sub-managers for message state,
 * dialogs, model/agent selection, and file picking. Retains session
 * lifecycle, message sending, command execution, and SSE event routing.
 */
@Suppress("LargeClass", "LongParameterList")
class ChatViewModel constructor(
    private val savedStateHandle: SavedStateHandle,
    private val workspaceClient: WorkspaceClient,
    private val sessionRepository: SessionRepositoryImpl,
    private val uploadCoordinator: UploadCoordinator,
    private val settingsDataStore: SettingsDataStore,
    private val hapticFeedback: HapticFeedback,
    private val sideChatState: SideChatState,
    private val modelSelectionCoordinator: ModelSelectionCoordinator = ModelSelectionCoordinator(),
    private val serverConnectionRegistry: ServerConnectionRegistry? = null,
    private val shareInbox: ShareInbox = ShareInbox(),
    private val uploadSource: UploadSource? = null,
    private val miniAgentManager: MiniAgentManager? = null,
) : ViewModel() {
    private val sessionId: String = savedStateHandle.get<String>(Screen.Chat.ARG_SESSION_ID)
        ?: throw IllegalArgumentException("sessionId is required for ChatViewModel")
    private val sessionLease = sessionRepository.acquireSession(SessionId(sessionId))

    // JSON serializer for SavedStateHandle persistence
    private val json = Json { ignoreUnknownKeys = true }

    // --- Sub-managers ---
    val dialogManager = DialogQueueManager(savedStateHandle, json, viewModelScope)
    val modelAgentManager = ModelAgentManager(
        workspaceClient,
        settingsDataStore,
        viewModelScope,
        sessionId,
        modelSelectionCoordinator,
        serverConnectionRegistry,
    )
    val filePickerManager = FilePickerManager(workspaceClient, viewModelScope, uploadCoordinator, settingsDataStore)
    val mediaLoader: ChatMediaLoader = WorkspaceChatMediaLoader(workspaceClient, serverConnectionRegistry)

    /** A shell command the agent is running right now. */
    data class RunningScript(
        val callId: String,
        val command: String,
        val lastLine: String?,
        val output: String,
        val startedAt: Long,
    )

    /** A background shell command still running for this chat. */
    data class BackgroundProcess(
        val id: String,
        val command: String,
        val startedAt: Long?,
        val stopping: Boolean,
    )

    data class SubagentStatus(
        val sessionId: String,
        val title: String,
        val status: SessionStatus?,
        val lastLine: String?,
    )

    /** Child sessions of this chat, with live status and their latest assistant line. */
    val subagents: StateFlow<List<SubagentStatus>> = sessionRepository.state
        .flatMapLatest { state ->
            val children = state.snapshot.sessions.values.filter {
                it.session.parentID == sessionId && it.session.isSubagent
            }
            if (children.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(children.map { child -> sessionRepository.messages(child.id) }) { lists ->
                    children.mapIndexed { index, child ->
                        val lastLine = lists[index]
                            .asReversed()
                            .firstOrNull { it.message is Message.Assistant }
                            ?.parts
                            ?.filterIsInstance<Part.Text>()
                            ?.joinToString(" ") { it.text }
                            ?.trim()
                            ?.takeIf(String::isNotBlank)
                        SubagentStatus(
                            sessionId = child.session.id,
                            title = child.session.title.ifBlank { "Subagent" },
                            status = state.snapshot.statuses[child.session.id],
                            lastLine = lastLine,
                        )
                    }
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(VOICE_MODEL_SUBSCRIPTION_MS), emptyList())

    private val loadedSubagentPreviews = mutableSetOf<String>()

    init {
        // Subagent rows show the child's latest line; load a small window once per child.
        viewModelScope.launch {
            subagents.collect { list ->
                list.filter { it.lastLine == null && loadedSubagentPreviews.add(it.sessionId) }
                    .forEach { sub ->
                        runCatching {
                            sessionRepository.loadMessages(SessionId(sub.sessionId), SUBAGENT_PREVIEW_MESSAGES)
                        }
                    }
            }
        }
    }

    // --- Voice mode (hands-free) ---

    private var voiceSideSessionId: String? = null

    /**
     * Creates the voice-mode side conversation as a **fork of this chat**, so it lives under this
     * conversation in the session tree instead of appearing as another top-level chat. The fork is
     * cut at the last completed assistant message, which keeps it free of half-streamed content.
     */
    suspend fun prepareVoiceSideChat(): Boolean = runCatching {
        if (voiceSideSessionId != null) return@runCatching true
        val forkPoint = messages.value
            .asReversed()
            .firstNotNullOfOrNull { messageWithParts ->
                (messageWithParts.message as? Message.Assistant)
                    ?.takeIf { it.completedAt != null }
                    ?.id
            }
        val fork = workspaceClient.forkSession(sessionId, ForkSessionRequest(messageID = forkPoint))
        voiceSideSessionId = fork.id
        dev.blazelight.p4oc.core.voice.VoiceForkRegistry.mark(
            workspaceClient.workspace.server.endpointKey,
            fork.id,
        )
        AppLog.d(TAG, "Voice side chat forked from ${sessionId.takeLast(VOICE_LOG_ID_SUFFIX)}")
        true
    }.getOrElse { error ->
        AppLog.w(TAG, "Could not fork the voice side chat: ${error.javaClass.simpleName}")
        false
    }

    /** Switches between the build and plan agents; returns what to say back. */
    suspend fun setVoicePlanMode(plan: Boolean): String {
        val agent = if (plan) PLAN_AGENT else BUILD_AGENT
        val available = modelAgentManager.availableAgents.value.any { it.name == agent }
        return when {
            !available -> "No $agent agent is available here."
            else -> {
                modelAgentManager.selectAgent(agent)
                if (plan) "Plan mode." else "Build mode."
            }
        }
    }

    /** Selects a model by spoken name across every provider of this server. */
    suspend fun setVoiceModel(query: String): String? {
        val normalized = query.lowercase().trim()
        val tokens = normalized.split(Regex("\\s+")).filter(String::isNotBlank)
        val match = tokens.takeIf(List<String>::isNotEmpty)?.let { words ->
            val candidates = modelAgentManager.availableModels.value.filter { (providerID, model) ->
                val haystack = "$providerID ${model.id} ${model.name}".lowercase()
                words.all(haystack::contains)
            }
            candidates.firstOrNull { (_, model) ->
                model.id.equals(normalized, ignoreCase = true) ||
                    model.name.equals(normalized, ignoreCase = true)
            } ?: candidates.minByOrNull { (_, model) -> model.name.length }
        } ?: return null
        modelAgentManager.selectModel(
            ModelInput(providerID = match.first, modelID = match.second.id),
        )
        return "Using ${match.second.name}."
    }

    /** Sets reasoning effort; null turns it off. */
    suspend fun setVoiceEffort(level: String?): String? {
        val selected = modelAgentManager.selectedModel.value
        val model = selected?.let { input ->
            modelAgentManager.availableModels.value
                .firstOrNull { (providerID, dto) ->
                    providerID == input.providerID && dto.id == input.modelID
                }
                ?.second
        }
        val supported = model?.reasoningEfforts().orEmpty()
        return if (level != null && level !in supported) {
            "This model has no $level effort."
        } else {
            modelAgentManager.selectReasoningEffort(level)
            if (level == null) "Reasoning effort off." else "Reasoning effort $level."
        }
    }

    suspend fun resetVoiceSideChat() {
        deleteVoiceSideChat()
        prepareVoiceSideChat()
    }

    /** Drops the fork so voice mode does not leave conversations behind. */
    suspend fun releaseVoiceSideChat() {
        deleteVoiceSideChat()
    }

    /** Same as [releaseVoiceSideChat] but bound to the ViewModel, so it survives screen disposal. */
    fun releaseVoiceSideChatAsync() {
        viewModelScope.launch { deleteVoiceSideChat() }
    }

    private suspend fun deleteVoiceSideChat() {
        val id = voiceSideSessionId ?: return
        voiceSideSessionId = null
        dev.blazelight.p4oc.core.voice.VoiceForkRegistry.unmark(
            workspaceClient.workspace.server.endpointKey,
            id,
        )
        runCatching { workspaceClient.deleteSession(id) }
            .onFailure { AppLog.w(TAG, "Could not delete the voice side chat: ${it.javaClass.simpleName}") }
    }

    /** Sends [prompt] to the side conversation and returns the assistant reply (not the open chat). */
    suspend fun askVoiceSideChat(prompt: String): String? {
        val sessionId = voiceSideSessionId ?: return null
        return sendAndAwaitReply(sessionId, prompt)
    }

    /**
     * Sends [prompt] to the open chat and returns the reply. Voice mode calls this only for the
     * explicit "main thread" request, so the chat context only grows when the user asked for it.
     */
    @Suppress("ReturnCount")
    suspend fun askVoiceMainChat(prompt: String): String? {
        updateInput(prompt)
        val before = messages.value.size
        if (!sendMessage()) return null
        awaitSessionIdle(sessionId)
        repeat(VOICE_REPLY_POLL_ATTEMPTS) {
            val reply = messages.value
                .drop(before)
                .asReversed()
                .firstNotNullOfOrNull { messageWithParts ->
                    (messageWithParts.message as? Message.Assistant)?.let { message ->
                        messageWithParts.parts.filterIsInstance<Part.Text>()
                            .joinToString(" ") { it.text }
                            .takeIf(String::isNotBlank)
                    }
                }
            if (reply != null) return reply
            delay(VOICE_REPLY_POLL_MS)
        }
        return null
    }

    private suspend fun sendAndAwaitReply(sessionId: String, prompt: String): String? {
        val request = SendMessageRequest(parts = listOf(PartInputDto(type = "text", text = prompt)))
        workspaceClient.sendMessageAsync(sessionId, request)
        awaitSessionIdle(sessionId)
        return workspaceClient.latestAssistantText(sessionId)
    }

    private suspend fun awaitSessionIdle(sessionId: String) {
        repeat(VOICE_IDLE_POLL_ATTEMPTS) {
            val status = runCatching {
                workspaceClient.getSessionStatuses(workspaceClient.workspace.directory)[sessionId]
            }.getOrNull()
            val busy = status?.type == "busy" || status?.type == "retry"
            if (!busy && it > 0) return
            delay(VOICE_IDLE_POLL_MS)
        }
    }

    /** Speech engine chosen in Settings -> Voice. */
    val voiceAssistant: StateFlow<dev.blazelight.p4oc.core.voice.VoiceAssistant> =
        settingsDataStore.voiceAssistantId
            .map { dev.blazelight.p4oc.core.voice.VoiceAssistant.fromId(it) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(VOICE_MODEL_SUBSCRIPTION_MS),
                dev.blazelight.p4oc.core.voice.VoiceAssistant.DEFAULT,
            )

    /** Whisper model chosen in Settings -> Voice. */
    val voiceModel: StateFlow<dev.blazelight.p4oc.core.voice.WhisperModel> =
        settingsDataStore.voiceModelId
            .map { dev.blazelight.p4oc.core.voice.WhisperModel.fromId(it) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(VOICE_MODEL_SUBSCRIPTION_MS),
                dev.blazelight.p4oc.core.voice.WhisperModel.DEFAULT,
            )

    // --- Core state ---
    private val _uiState = MutableStateFlow(
        ChatUiState(
            inputText = restoredInputText(),
            quoteText = restoredQuoteText(),
            quoteTruncated = restoredQuoteTruncated(),
        )
    )
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()
    private val _sessionMissing = MutableSharedFlow<Unit>(replay = 1)
    val sessionMissing: SharedFlow<Unit> = _sessionMissing.asSharedFlow()

    private val _pendingV2Forms = MutableStateFlow(PendingV2FormsUiState())
    val pendingV2Forms: StateFlow<PendingV2FormsUiState> = _pendingV2Forms.asStateFlow()
    private var pendingV2FormsRefreshJob: Job? = null
    private var pendingV2FormsRefreshRequested = false

    /** Convenience alias — ChatScreen reads this directly. */
    val messages: StateFlow<List<MessageWithParts>> = sessionRepository.messages(SessionId(sessionId))

    /** Shell tools currently running in this chat, newest last. */
    val runningScripts: StateFlow<List<RunningScript>> = messages
        .map { messageList ->
            messageList.flatMap { messageWithParts ->
                messageWithParts.parts.mapNotNull { part ->
                    val tool = part as? Part.Tool ?: return@mapNotNull null
                    if (tool.toolName !in SHELL_TOOL_NAMES) return@mapNotNull null
                    val state = tool.state as? ToolState.Running ?: return@mapNotNull null
                    val command = (state.input["command"] as? kotlinx.serialization.json.JsonPrimitive)
                        ?.content
                        ?.takeIf(String::isNotBlank)
                        ?: state.title?.takeIf(String::isNotBlank)
                        ?: tool.toolName
                    val output = (state.metadata?.get("output") as? kotlinx.serialization.json.JsonPrimitive)
                        ?.content
                        .orEmpty()
                    RunningScript(
                        callId = tool.callID,
                        command = command,
                        lastLine = command.lineSequence().lastOrNull { it.isNotBlank() }?.trim(),
                        output = output,
                        startedAt = state.startedAt,
                    )
                }
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(VOICE_MODEL_SUBSCRIPTION_MS), emptyList())

    private val backgroundProcessesManager = BackgroundProcessesManager(
        workspaceClient = workspaceClient,
        scope = viewModelScope,
        sessionId = sessionId,
    )

    /** Background shell commands still running for this chat, ready for the pinned composer strip. */
    val backgroundProcesses: StateFlow<List<BackgroundProcess>> = combine(
        backgroundProcessesManager.shells,
        backgroundProcessesManager.stoppingIds,
    ) { shells, stopping ->
        buildBackgroundProcesses(shells, stopping)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(VOICE_MODEL_SUBSCRIPTION_MS), emptyList())

    private val repositorySessionState: StateFlow<dev.blazelight.p4oc.data.session.SessionUiState> =
        sessionRepository.sessionUiState(SessionId(sessionId))

    val agentMessagingManager = AgentMessagingManager(
        workspaceClient = workspaceClient,
        scope = viewModelScope,
        fromSessionId = sessionId,
        senderAgent = { modelAgentManager.selectedAgent.value ?: "agent" },
    )
    val supportsAgentMessaging: Boolean get() = workspaceClient.supportsAgentMessaging

    private val sideChatManager = SideChatManager(
        workspaceClient = workspaceClient,
        sessionRepository = sessionRepository,
        settingsDataStore = settingsDataStore,
        sideChatState = sideChatState,
        scope = viewModelScope,
        sessionId = sessionId,
        currentSelection = {
            SideChatSelection(
                agent = modelAgentManager.selectedAgent.value,
                model = modelAgentManager.selectedModel.value,
                variant = modelAgentManager.currentReasoningEffort(),
            )
        },
    )
    val sideChats: StateFlow<List<SideChatInfo>> = sideChatManager.sideChats
    val mainChat: StateFlow<MainChatRef?> = sideChatManager.mainChat
    private val _openSideChatRequests = MutableSharedFlow<String>(extraBufferCapacity = OPEN_SIDE_CHAT_BUFFER)
    val openSideChatRequests: SharedFlow<String> = _openSideChatRequests.asSharedFlow()

    /** User-facing server name; follows renames in Settings without requiring a reconnect. */
    val serverName: StateFlow<String> = settingsDataStore.savedServers
        .map { servers ->
            val server = workspaceClient.workspace.server
            servers.firstOrNull { it.endpointKey == server.endpointKey }?.displayName
                ?: server.displayName
        }
        .distinctUntilChanged()
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SERVER_NAME_SUBSCRIPTION_MS),
            workspaceClient.workspace.server.displayName,
        )

    val connectionState: StateFlow<ConnectionState> = workspaceClient.connectionState
    val supportsSessionTodos: Boolean get() = workspaceClient.supportsSessionTodos

    private val _branchName = MutableStateFlow<String?>(null)
    val branchName: StateFlow<String?> = _branchName.asStateFlow()

    // Track whether this tab has unread responses (LLM finished but user hasn't viewed)
    private val _hasUnreadResponse = MutableStateFlow(false)
    val hasUnreadResponse: StateFlow<Boolean> = _hasUnreadResponse.asStateFlow()

    // Track unseen agent-to-agent messages delivered into this chat.
    private val _hasUnreadAgentMessage = MutableStateFlow(false)
    val hasUnreadAgentMessage: StateFlow<Boolean> = _hasUnreadAgentMessage.asStateFlow()
    private val hasUnreadResponseOrAgent: Flow<Boolean> =
        combine(_hasUnreadResponse, _hasUnreadAgentMessage) { response, agent -> response || agent }
    private val _isActiveTab = MutableStateFlow(false)

    // Repository emissions may be collected immediately from init, so every field read by
    // applyRepositorySessionState must be initialized before any collector can launch.
    private var lastResponseCompletedToken = 0L
    private var hasResponseTokenBaseline = false
    private var lastAgentMessageToken = 0L
    private var hasAgentMessageTokenBaseline = false
    private var responseReconciliationJob: Job? = null
    private var initOperationGeneration = 0L
    private var currentInitOperationGeneration: Long? = null
    private var currentInitCommandDispatchOwner: Long? = null
    private var initRequestJob: Job? = null
    private var initTerminalTokenBaseline: Long? = null
    private val commandDispatchGeneration = AtomicLong(NO_COMMAND_DISPATCH_OWNER)
    private val commandDispatchOwner = AtomicLong(NO_COMMAND_DISPATCH_OWNER)
    private var composerSubmissionGeneration = 0L
    private var pendingComposerSubmission: PendingComposerSubmission? = null
    private var lastRegisteredSessionKey: RegisteredSessionKey? = null

    private data class RegisteredSessionKey(
        val id: String,
        val isSidechat: Boolean,
        val parentId: String?,
    )

    private data class ComposerSubmission(
        val generation: Long,
        val draft: String,
    )

    private data class PendingComposerSubmission(
        val submission: ComposerSubmission,
        val clearAcknowledged: Boolean = false,
        val failed: Boolean = false,
    )

    // True from the moment a send clears the previous run's UI error until the run is confirmed
    // active (Busy/Retry) or reaches a genuine terminal boundary. While set, repository emissions
    // that still carry the previous run's error (todos, permissions, session updates arriving
    // before the synthetic Busy clears it) must not flicker that stale error back into the UI.
    private var suppressStaleRunErrors = false

    init {
        serverConnectionRegistry?.let { registry ->
            observeCommandCatalogEvents(registry)
            observeV2FormEvents(registry)
            observeShellEvents(registry)
        }
    }

    /** Attaches content handed over by Android's share sheet, then uploads it like a manual pick. */
    private fun observeSharedContent() {
        viewModelScope.launch {
            shareInbox.delivery.collect { delivery ->
                if (delivery?.sessionId != sessionId) return@collect
                val payload = shareInbox.consume(sessionId) ?: return@collect
                val source = uploadSource ?: run {
                    AppLog.w(TAG, "Shared content dropped: no upload source")
                    return@collect
                }
                AppLog.d(TAG, "Shared content for $sessionId: ${payload.uris.size} item(s)")
                payload.text?.takeIf(String::isNotBlank)?.let { sharedText ->
                    if (uiState.value.inputText.isBlank()) {
                        _uiState.update { it.copy(inputText = sharedText) }
                    }
                }
                filePickerManager.attachSharedFiles(source, payload.uris)
            }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeCommandCatalogEvents(registry: ServerConnectionRegistry) {
        viewModelScope.launch {
            registry.events(workspaceClient.workspace.server)
                .filter { scopedEvent ->
                    val event = scopedEvent.event
                    val refreshesCommands = event is OpenCodeEvent.ModelsRefreshed ||
                        event is OpenCodeEvent.CatalogUpdated ||
                        event is OpenCodeEvent.McpToolsChanged
                    scopedEvent.affectsCatalogIn(workspaceClient.workspace, workspaceClient.generation) &&
                        refreshesCommands
                }
                .debounce(COMMAND_CATALOG_REFRESH_DEBOUNCE_MS)
                .collect { refreshCommandsInBackground() }
        }
    }

    @OptIn(FlowPreview::class)
    private fun observeV2FormEvents(registry: ServerConnectionRegistry) {
        viewModelScope.launch {
            registry.events(workspaceClient.workspace.server)
                .filter { scopedEvent ->
                    scopedEvent.generation == workspaceClient.generation &&
                        scopedEvent.workspaceKey == workspaceClient.workspace.key &&
                        (scopedEvent.event as? OpenCodeEvent.FormRefreshRequested)?.sessionID == sessionId
                }
                .debounce(COMMAND_CATALOG_REFRESH_DEBOUNCE_MS)
                .collect { refreshPendingForms() }
        }
    }

    private fun observeShellEvents(registry: ServerConnectionRegistry) {
        viewModelScope.launch {
            registry.events(workspaceClient.workspace.server)
                .filter { scopedEvent ->
                    scopedEvent.event is OpenCodeEvent.ShellRefreshRequested &&
                        scopedEvent.affectsCatalogIn(workspaceClient.workspace, workspaceClient.generation)
                }
                .collect { refreshBackgroundProcesses() }
        }
    }

    /**
     * UI presence for tab indicators. Awaiting input is reserved for real
     * permission/question prompts; unread responses are a separate state.
     */
    val sessionConnectionState: StateFlow<SessionPresence> = combine(
        repositorySessionState,
        dialogManager.pendingQuestion,
        dialogManager.pendingPermissionsByCallId,
        hasUnreadResponseOrAgent,
        messages,
    ) { repositoryState: SessionUiState,
        pendingQuestion: QuestionRequest?,
        pendingPermissionsByCallId: Map<String, Permission>,
        hasUnread: Boolean,
        msgs: List<MessageWithParts>,
        ->
        val hasRunningTools = msgs.any { msg ->
            msg.parts.any { part -> part is Part.Tool && part.state is ToolState.Running }
        }
        val hasStreamingText = msgs.any { msg ->
            msg.parts.any { part -> part is Part.Text && part.isStreaming }
        }

        repositoryState.copy(
            pendingQuestion = pendingQuestion,
            pendingPermissionsByCallId = pendingPermissionsByCallId,
        ).presence(
            hasUnread = hasUnread,
            hasStreamingText = hasStreamingText,
            hasRunningTools = hasRunningTools,
        )
    }.combine(_pendingV2Forms) { presence, forms ->
        if (forms.forms.isNotEmpty() && presence != SessionPresence.ERROR && presence != SessionPresence.RETRYING) {
            SessionPresence.AWAITING_INPUT
        } else {
            presence
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SessionPresence.IDLE)

    val visualSettings = settingsDataStore.visualSettings
        .stateIn(viewModelScope, SharingStarted.Eagerly, dev.blazelight.p4oc.core.datastore.VisualSettings())

    val chatSettings = settingsDataStore.chatSettings
        .stateIn(viewModelScope, SharingStarted.Eagerly, ChatSettings())

    private val notificationSettings: StateFlow<NotificationSettings> =
        settingsDataStore.notificationSettings
            .stateIn(viewModelScope, SharingStarted.Eagerly, NotificationSettings())

    private fun beginLoadStep(step: String) {
        _uiState.update { it.copy(loadingSteps = it.loadingSteps + step) }
    }

    private fun endLoadStep(step: String) {
        _uiState.update { it.copy(loadingSteps = it.loadingSteps - step) }
    }

    private companion object {
        const val TAG = "ChatViewModel"
        private const val INITIAL_HISTORY_LIMIT = 100
        private const val HISTORY_PAGE_SIZE = 100

        /** Recent tail fetched on a cache-seeded re-entry instead of the full history window. */
        private const val INCREMENTAL_TAIL_WINDOW = 25

        /** Tail size for the post-send reconciliation poll; keeps each poll tick small. */
        private const val SEND_RECONCILE_TAIL_WINDOW = 25
        private const val FORCE_SEND_IDLE_ATTEMPTS = 6
        private const val FORCE_SEND_IDLE_DELAY_MS = 500L
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_NOT_FOUND = 404
        private const val HTTP_CONFLICT = 409
        private const val KEY_DRAFT_TEXT = "chat_draft_text"
        private const val KEY_QUOTE_TEXT = "chat_quote_text"
        private const val KEY_QUOTE_TRUNCATED = "chat_quote_truncated"
        private const val VOICE_MODEL_SUBSCRIPTION_MS = 5_000L
        private const val SERVER_NAME_SUBSCRIPTION_MS = 5_000L
        private const val SUBAGENT_PREVIEW_MESSAGES = 10
        private const val VOICE_LOG_ID_SUFFIX = 6
        private const val PLAN_AGENT = "plan"
        private const val BUILD_AGENT = "build"
        private const val VOICE_IDLE_POLL_MS = 700L
        private const val VOICE_IDLE_POLL_ATTEMPTS = 180
        private const val VOICE_REPLY_POLL_MS = 400L
        private const val VOICE_REPLY_POLL_ATTEMPTS = 25
        private val SHELL_TOOL_NAMES = setOf("bash", "execute", "shell")
        private const val KEY_ATTACHED_FILES = "chat_attached_files"
        private const val COMMAND_CATALOG_REFRESH_DEBOUNCE_MS = 150L
        private val RESPONSE_RECONCILIATION_DELAYS_MS = listOf(2_000L, 5_000L, 10_000L, 20_000L)
        private const val RUN_STALLED_NOTICE = "No completion update was received. " +
            "The run may still be active; stop it before retrying."

        // SavedState shares Android's Binder transaction budget with the rest of the Activity.
        private const val MAX_PERSISTED_DRAFT_CHARS = 64 * 1024
        private const val MAX_PERSISTED_ATTACHMENTS_JSON_CHARS = 64 * 1024
        private const val UNAVAILABLE_ATTACHMENTS_ERROR =
            "Remove unavailable attachments before sending."
        private const val COMMAND_REFUSED_WHILE_RUNNING_ERROR =
            "Wait for the current run to finish or stop it first."
        private const val NO_COMMAND_DISPATCH_OWNER = 0L
        private const val OPEN_SIDE_CHAT_BUFFER = 16
        private const val SIDE_CHAT_OPEN_FAILED_ERROR = "Could not open a side chat. Try again."
        private const val SIDE_CHAT_SEND_FAILED_ERROR = "Could not send the side chat message. Try again."

        /**
         * Local command fallbacks used when the server catalog omits them or cannot be loaded.
         * Server-provided metadata takes precedence by command name, while localized fallback
         * descriptions are resolved at Compose display boundaries.
         */
        private val BUILTIN_COMMANDS = listOf(
            Command(name = "compact", source = CommandSource.BuiltIn),
            Command(name = "clear", source = CommandSource.BuiltIn),
            Command(name = "new", source = CommandSource.BuiltIn),
            Command(name = "undo", source = CommandSource.BuiltIn),
            Command(name = "redo", source = CommandSource.BuiltIn),
            Command(name = "share", source = CommandSource.BuiltIn),
            Command(name = "init", source = CommandSource.BuiltIn),
            Command(name = "help", source = CommandSource.BuiltIn),
            Command(name = "connect", source = CommandSource.BuiltIn),
            Command(name = "bug", source = CommandSource.BuiltIn),
            Command(
                name = "btw",
                description = "Continue a side chat without adding to the main conversation",
                source = CommandSource.BuiltIn,
            ),
        )
    }

    private fun restoredInputText(): String = savedStateHandle.get<String>(KEY_DRAFT_TEXT).orEmpty()

    private fun restoredQuoteText(): String =
        normalizeQuoteSelection(savedStateHandle.get<String>(KEY_QUOTE_TEXT).orEmpty())

    private fun restoredQuoteTruncated(): Boolean =
        savedStateHandle.get<Boolean>(KEY_QUOTE_TRUNCATED) == true && restoredQuoteText().isNotEmpty()

    private fun restoredAttachedFiles(): List<SelectedFile> {
        val jsonString = savedStateHandle.get<String>(KEY_ATTACHED_FILES) ?: return emptyList()
        return try {
            json.decodeFromString<List<SelectedFile>>(jsonString)
        } catch (e: SerializationException) {
            AppLog.e(TAG, "Failed to restore attached files")
            savedStateHandle.remove<String>(KEY_ATTACHED_FILES)
            emptyList()
        } catch (e: IllegalArgumentException) {
            AppLog.e(TAG, "Failed to restore attached files")
            savedStateHandle.remove<String>(KEY_ATTACHED_FILES)
            emptyList()
        }
    }

    private fun persistInputText(text: String) {
        if (text.isEmpty() || text.length > MAX_PERSISTED_DRAFT_CHARS) {
            savedStateHandle.remove<String>(KEY_DRAFT_TEXT)
        } else {
            savedStateHandle[KEY_DRAFT_TEXT] = text
        }
    }

    private fun persistQuoteText(text: String) {
        if (text.isEmpty()) {
            savedStateHandle.remove<String>(KEY_QUOTE_TEXT)
        } else {
            savedStateHandle[KEY_QUOTE_TEXT] = text
        }
    }

    private fun persistQuoteTruncated(truncated: Boolean) {
        if (truncated) {
            savedStateHandle[KEY_QUOTE_TRUNCATED] = true
        } else {
            savedStateHandle.remove<Boolean>(KEY_QUOTE_TRUNCATED)
        }
    }

    private fun persistAttachedFiles(files: List<SelectedFile>) {
        if (files.isEmpty()) {
            savedStateHandle.remove<String>(KEY_ATTACHED_FILES)
        } else {
            val encoded = json.encodeToString(files)
            if (encoded.length <= MAX_PERSISTED_ATTACHMENTS_JSON_CHARS) {
                savedStateHandle[KEY_ATTACHED_FILES] = encoded
            } else {
                savedStateHandle.remove<String>(KEY_ATTACHED_FILES)
            }
        }
    }

    private fun observeComposerAttachments() {
        viewModelScope.launch {
            filePickerManager.attachedFiles.collect(::persistAttachedFiles)
        }
    }

    init {
        consumePendingSideChatQuote()
        consumePendingSideChatFocus()
        val restoredFiles = restoredAttachedFiles()
        if (restoredFiles.isNotEmpty()) filePickerManager.restoreAttachedFiles(restoredFiles)
        if (restoredFiles.isNotEmpty()) validateRestoredAttachments()
        observeComposerAttachments()
        observeSharedContent()
        loadSession()
        loadMessages()
        modelAgentManager.loadAgents()
        modelAgentManager.loadModels()
        observeEvents()
        refreshPendingForms()
        refreshBackgroundProcesses()
        viewModelScope.launch {
            connectionState.filter { it.isConnected }.collect {
                refreshPendingForms()
                refreshBackgroundProcesses()
            }
        }
        loadVcsInfo()
    }

    private fun validateRestoredAttachments() {
        viewModelScope.launch {
            filePickerManager.validateAttachedFiles()
        }
    }

    // --- Public API (delegating) ---

    fun markAsRead() {
        _isActiveTab.value = true
        _hasUnreadResponse.value = false
        _hasUnreadAgentMessage.value = false
        consumePendingSideChatQuote()
        consumePendingSideChatFocus()
        refreshPendingForms()
        refreshBackgroundProcesses()
    }

    fun markInactive() {
        _isActiveTab.value = false
    }

    fun updateInput(text: String) {
        val pendingSubmission = pendingComposerSubmission
        if (pendingSubmission?.failed == true && text.isEmpty()) {
            pendingComposerSubmission = pendingSubmission.copy(clearAcknowledged = true)
            failComposerSubmission(pendingSubmission.submission)
            return
        }
        val effectiveText = when {
            pendingSubmission == null -> text
            text.isNotEmpty() -> {
                pendingComposerSubmission = null
                text
            }
            else -> {
                pendingComposerSubmission = pendingSubmission.copy(clearAcknowledged = true)
                text
            }
        }
        persistInputText(effectiveText)
        _uiState.update { it.copy(inputText = effectiveText) }
    }

    fun setQuote(text: String) {
        applyQuote(text)
    }

    private fun applyQuote(text: String, truncatedInput: Boolean? = null) {
        val normalized = normalizeQuoteSelection(text)
        val truncated = (truncatedInput == true || isQuoteTruncated(text)) && normalized.isNotEmpty()
        persistQuoteText(normalized)
        persistQuoteTruncated(truncated)
        _uiState.update { it.copy(quoteText = normalized, quoteTruncated = truncated) }
    }

    fun removeQuote() {
        persistQuoteText("")
        persistQuoteTruncated(false)
        _uiState.update { it.copy(quoteText = "", quoteTruncated = false) }
    }

    fun quoteInCurrentChat(text: String) {
        setQuote(text)
        requestComposerFocus()
    }

    fun quoteInSideChat(text: String) {
        if (isCurrentSessionSideChat()) {
            setQuote(text)
            requestComposerFocus()
            return
        }
        val quote = normalizeQuoteSelection(text)
        if (quote.isEmpty()) return
        val truncated = isQuoteTruncated(text)
        viewModelScope.launch {
            val target = sideChatManager.openOrCreateSideChat(quote, quoteTruncated = truncated).getOrNull()
            if (target != null) {
                _openSideChatRequests.emit(target.sessionId)
            } else {
                _uiState.update { it.copy(error = SIDE_CHAT_OPEN_FAILED_ERROR) }
            }
        }
    }

    fun reopenSideChat(sideChatId: String) {
        sideChatManager.markSideChatOpen(sideChatId)
        viewModelScope.launch { _openSideChatRequests.emit(sideChatId) }
    }

    // --- Mini agent (Ask) ---

    private val miniAgentKey = MiniAgentSessionKey(
        endpointKey = workspaceClient.workspace.server.endpointKey,
        sessionId = sessionId,
    )

    /** Open Ask card/thread state for this chat; backed by the app-lifetime manager so it survives tabs. */
    val miniAgentState: StateFlow<MiniAgentSessionUi> =
        miniAgentManager?.state(miniAgentKey) ?: MutableStateFlow(MiniAgentSessionUi())

    /** Highlight metadata for quoted passages in messages (excludes draft/scroll/layout churn). */
    val miniAgentHighlights: StateFlow<List<MiniAgentHighlight>> = miniAgentState
        .map(::miniAgentHighlightsFrom)
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        observeServerMiniAgentThreads()
    }

    /** Imports one-time migrated ask threads from session metadata once messages can anchor them. */
    private fun observeServerMiniAgentThreads() {
        val manager = miniAgentManager ?: return
        viewModelScope.launch {
            combine(
                _uiState.map { it.session?.metadata }.distinctUntilChanged(),
                messages,
            ) { metadata, messageList -> metadata to messageList }
                .collect { (metadata, messageList) ->
                    val records = parseServerMiniAgentThreads(metadata)
                    if (records.isEmpty()) return@collect
                    val pending = manager.pendingServerRevisions(
                        miniAgentKey,
                        records.associate { it.sourceKey to it.revision() },
                    )
                    if (pending.isEmpty()) return@collect
                    val imported = resolveServerMiniAgentThreads(
                        records = records.filter { it.sourceKey in pending },
                        blocks = anchorTextBlocks(messageList),
                    )
                    if (imported.isNotEmpty()) manager.importServerThreads(miniAgentKey, imported)
                }
        }
    }

    fun askAboutSelection(selection: QuoteSelection) {
        miniAgentManager?.openCompose(miniAgentKey, selection)
    }

    fun openMiniAgentThread(threadId: Long) {
        miniAgentManager?.openThread(miniAgentKey, threadId)
    }

    fun closeMiniAgent() {
        miniAgentManager?.close(miniAgentKey)
    }

    fun updateMiniAgentDraft(threadId: Long, text: String) {
        miniAgentManager?.updateDraft(miniAgentKey, threadId, text)
    }

    fun sendMiniAgentMessage(threadId: Long) {
        miniAgentManager?.send(workspaceClient, miniAgentKey, threadId)
    }

    fun updateMiniAgentLayout(threadId: Long, layout: MiniAgentLayout) {
        miniAgentManager?.updateLayout(miniAgentKey, threadId, layout)
    }

    fun updateMiniAgentScroll(threadId: Long, scroll: MiniAgentScroll) {
        miniAgentManager?.updateScroll(threadId, scroll)
    }

    fun miniAgentScroll(threadId: Long): MiniAgentScroll =
        miniAgentManager?.scrollFor(threadId) ?: MiniAgentScroll()

    fun closeSideChat(sideChatId: String) {
        sideChatManager.closeSideChat(sideChatId)
    }

    private fun isCurrentSessionSideChat(): Boolean =
        _uiState.value.session?.isSidechat == true ||
            sideChatState.isSideChat(workspaceClient.workspace.server.endpointKey, sessionId)

    private fun requestComposerFocus() {
        _uiState.update { it.copy(composerFocusRequestId = it.composerFocusRequestId + 1) }
    }

    private fun consumePendingSideChatQuote() {
        val pendingQuote = sideChatState.consumePendingQuoteEntry(
            workspaceClient.workspace.server.endpointKey,
            sessionId,
        ) ?: return
        if (pendingQuote.text.isBlank()) return
        applyQuote(pendingQuote.text, pendingQuote.truncated)
        requestComposerFocus()
    }

    private fun consumePendingSideChatFocus() {
        val focusRequested = sideChatState.consumePendingInputFocus(
            workspaceClient.workspace.server.endpointKey,
            sessionId,
        )
        if (focusRequested) requestComposerFocus()
    }

    private fun registerLoadedSessionIfNeeded(session: Session?) {
        if (session == null) return
        val key = RegisteredSessionKey(session.id, session.isSidechat, session.parentID)
        if (key == lastRegisteredSessionKey) return
        lastRegisteredSessionKey = key
        sideChatManager.registerLoadedSession(session)
    }

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    // --- Session lifecycle ---

    private fun loadSession() {
        viewModelScope.launch {
            beginLoadStep("Loading session metadata")
            val result = safeApiCall { workspaceClient.getSession(sessionId) }
            endLoadStep("Loading session metadata")
            when (result) {
                is ApiResult.Success -> {
                    modelAgentManager.applyServerSessionModel(result.data.model)
                    val session = SessionMapper.mapToDomain(result.data)
                    _uiState.update { it.copy(session = session) }
                    registerLoadedSessionIfNeeded(session)
                    // Reload VCS now that we have the canonical session directory
                    loadVcsInfo()
                }
                is ApiResult.Error -> {
                    if (result.code == 404) {
                        _sessionMissing.emit(Unit)
                    } else {
                        _uiState.update { it.copy(error = "Failed to load session") }
                    }
                }
            }
        }
    }

    private fun loadMessages() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            beginLoadStep("Loading session messages")
            AppLog.d(TAG, "loadMessages() called")

            // Restore the persistent cache deterministically BEFORE deciding the fetch: the
            // seeding race (async restore racing this check) previously produced seeded=false on
            // a fresh entry over an existing cache, forcing the full 100-message window refetch.
            val seeded = runCatching {
                sessionRepository.restoreCachedMessages(SessionId(sessionId))
            }.getOrDefault(false)
            // Cache-seeded re-entry only needs a small recent tail to reconcile against the
            // server; the full window is fetched exactly once on a cold entry. The merge keeps
            // the fetched range authoritative (deletions repaired) while older cached history
            // is retained for pagination.
            val limit = if (seeded) INCREMENTAL_TAIL_WINDOW else INITIAL_HISTORY_LIMIT
            val result = safeApiCall {
                sessionRepository.loadMessages(SessionId(sessionId), limit = limit)
            }
            endLoadStep("Loading session messages")

            when (result) {
                is ApiResult.Success -> {
                    AppLog.d(TAG, "Loaded ${result.data} messages (limit=$limit, seeded=$seeded)")
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            historyLimit = INITIAL_HISTORY_LIMIT,
                            hasOlderMessages = result.data >= limit || it.hasOlderMessages && seeded,
                        )
                    }
                }
                is ApiResult.Error -> {
                    AppLog.e(TAG, "Failed to load messages")
                    if (result.code == 404) {
                        _sessionMissing.emit(Unit)
                    } else {
                        _uiState.update {
                            it.copy(isLoading = false, error = "Failed to load messages")
                        }
                    }
                }
            }
        }
    }

    fun loadOlderMessages() {
        val current = _uiState.value
        if (current.isLoading || current.isLoadingOlderMessages || !current.hasOlderMessages) return

        val nextLimit = current.historyLimit + HISTORY_PAGE_SIZE
        _uiState.update { it.copy(isLoadingOlderMessages = true) }
        viewModelScope.launch {
            when (
                val result = safeApiCall {
                    sessionRepository.loadMessages(SessionId(sessionId), limit = nextLimit)
                }
            ) {
                is ApiResult.Success -> _uiState.update {
                    it.copy(
                        isLoadingOlderMessages = false,
                        historyLimit = nextLimit,
                        hasOlderMessages = result.data >= nextLimit,
                    )
                }
                is ApiResult.Error -> {
                    AppLog.e(TAG, "Failed to load older messages")
                    _uiState.update {
                        it.copy(
                            isLoadingOlderMessages = false,
                            error = "Failed to load older messages",
                        )
                    }
                }
            }
        }
    }

    private fun loadVcsInfo() {
        viewModelScope.launch {
            beginLoadStep("Loading workspace status")
            when (val result = safeApiCall { workspaceClient.getVcsInfo() }) {
                is ApiResult.Success -> _branchName.value = result.data.branch
                is ApiResult.Error -> AppLog.w(TAG, "Failed to load VCS info")
            }
            endLoadStep("Loading workspace status")
        }
    }

    // --- Repository-owned session event state ---

    private fun observeEvents() {
        viewModelScope.launch {
            repositorySessionState.collect { state ->
                applyRepositorySessionState(state)
                registerLoadedSessionIfNeeded(state.session)
            }
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun applyRepositorySessionState(state: dev.blazelight.p4oc.data.session.SessionUiState) {
        dialogManager.setPermissionsByCallId(state.pendingPermissionsByCallId)
        dialogManager.setPendingQuestion(state.pendingQuestion)

        val isBusy = state.status is SessionStatus.Busy || state.status is SessionStatus.Retry
        val isTerminalTransition = hasResponseTokenBaseline &&
            state.responseCompletedToken > lastResponseCompletedToken
        val terminalBelongsToCurrentInit = isTerminalTransition &&
            terminalBelongsToCurrentInit(state.responseCompletedToken)
        val isUnrelatedTerminalDuringInit = isTerminalTransition &&
            currentInitOperationGeneration != null &&
            !terminalBelongsToCurrentInit
        if (!hasResponseTokenBaseline) {
            // The first collected repository state is the subscription snapshot, not a fresh
            // completion: adopt its token as the baseline so a token accumulated before this
            // ViewModel attached (e.g. a run completed in another tab holding the same session)
            // can never fire a spurious completion haptic/unread badge or act as a false
            // terminal boundary for notices and the bounded poll.
            hasResponseTokenBaseline = true
            lastResponseCompletedToken = state.responseCompletedToken
        }
        trackAgentMessageUnread(state)
        if (isBusy || (isTerminalTransition && !isUnrelatedTerminalDuringInit)) {
            // The run is confirmed active (its Busy transition already cleared the previous run's
            // repository error) or has genuinely completed (a fresh terminal error is real, not
            // stale). Either way, stale-error suppression for the in-flight send ends now, before
            // the error below is computed.
            suppressStaleRunErrors = false
        }
        val errorMessage = state.error?.takeUnless { it.isAborted() }?.toHumanMessage()
        val retryNotice = (state.status as? SessionStatus.Retry)?.toHumanMessage()
        _uiState.update {
            val ownsCommandEndpoint = commandDispatchOwner.get() != NO_COMMAND_DISPATCH_OWNER
            it.copy(
                session = state.session ?: it.session,
                isBusy = if (isUnrelatedTerminalDuringInit) it.isBusy else isBusy,
                isSending = when {
                    ownsCommandEndpoint -> true
                    state.status != null && !isUnrelatedTerminalDuringInit -> false
                    else -> it.isSending
                },
                todos = state.todos,
                error = if (
                    ownsCommandEndpoint || suppressStaleRunErrors || isUnrelatedTerminalDuringInit
                ) {
                    it.error
                } else {
                    errorMessage ?: it.error
                },
                runNotice = if (isUnrelatedTerminalDuringInit) {
                    it.runNotice
                } else {
                    resolveRunNotice(it.runNotice, retryNotice, isTerminalTransition, isBusy)
                },
            )
        }

        if (isTerminalTransition) {
            if (!isUnrelatedTerminalDuringInit) {
                responseReconciliationJob?.cancel()
                responseReconciliationJob = null
            }
            if (terminalBelongsToCurrentInit) invalidateInitOperation()
            lastResponseCompletedToken = state.responseCompletedToken
            if (!isUnrelatedTerminalDuringInit && state.error?.isAborted() != true) {
                _hasUnreadResponse.value = !_isActiveTab.value
                handleResponseCompleted()
            }
        }
    }

    private fun trackAgentMessageUnread(state: SessionUiState) {
        if (!hasAgentMessageTokenBaseline) {
            hasAgentMessageTokenBaseline = true
            lastAgentMessageToken = state.agentMessageToken
        }
        if (state.agentMessageToken > lastAgentMessageToken) {
            lastAgentMessageToken = state.agentMessageToken
            if (!_isActiveTab.value) _hasUnreadAgentMessage.value = true
        }
    }

    private fun terminalBelongsToCurrentInit(responseCompletedToken: Long): Boolean {
        val baseline = initTerminalTokenBaseline ?: return false
        return initRequestJob == null && responseCompletedToken > baseline
    }

    private fun handleResponseCompleted() {
        val settings = notificationSettings.value
        hapticFeedback.vibrate(settings.vibrationPattern, settings.customVibrationLevels)
    }

    private fun resolveRunNotice(
        current: String?,
        retryNotice: String?,
        isTerminalTransition: Boolean,
        isBusy: Boolean,
    ): String? = when {
        // A terminal boundary (completion, stop, or terminal error) retires any notice.
        isTerminalTransition -> null
        retryNotice != null -> retryNotice
        // The bounded poll's stalled-run warning stays visible across unrelated repository
        // emissions (todos, permissions, session updates) while the run remains busy; only
        // send/stop/terminal boundaries clear it. A non-busy emission also retires it: the
        // warning ("the run may still be active") is meaningless once the run is not running.
        isBusy && current == RUN_STALLED_NOTICE -> current
        else -> null
    }

    // --- Message sending ---

    /** Recovery for provider/context rejections: ask the server to compact this conversation. */
    fun compactChat() {
        updateInput("/compact")
        if (sendMessage()) clearError()
    }

    @Suppress("ReturnCount")
    fun sendMessage(): Boolean {
        val state = _uiState.value
        val input = state.inputText
        val quote = state.quoteText
        val trimmedInput = input.trim()
        val text = formatQuotedPrompt(quote, trimmedInput)
        val attachedFiles = filePickerManager.attachedFiles.value
        attachmentError(attachedFiles)?.let { message ->
            _uiState.update { it.copy(error = message) }
            return false
        }
        if (text.isEmpty() && attachedFiles.isEmpty()) return false
        // Slash commands only execute when no quote is staged; otherwise the typed text is literal.
        if (attachedFiles.isEmpty() && quote.isBlank() && trimmedInput.startsWith("/")) {
            return sendSlashCommand(trimmedInput, input)
        }
        if (attachedFiles.any { !it.available }) {
            _uiState.update { it.copy(error = UNAVAILABLE_ATTACHMENTS_ERROR) }
            return false
        }

        // A replacement send must supersede any in-flight reconciliation from a prior send so the
        // old poll can never reconcile the wrong assistant/status against the new run.
        invalidateInitOperation()
        responseReconciliationJob?.cancel()
        responseReconciliationJob = null
        val submission = beginComposerSubmission(input)
        suppressStaleRunErrors = true
        _uiState.update { it.copy(isSending = true, error = null, runNotice = null) }
        viewModelScope.launch {
            val validatedFiles = filePickerManager.validateAttachedFiles()
            if (validatedFiles.any { !it.available }) {
                suppressStaleRunErrors = false
                _uiState.update { it.copy(error = UNAVAILABLE_ATTACHMENTS_ERROR, isSending = false) }
                failComposerSubmission(submission)
                return@launch
            }

            sendValidatedMessage(text, validatedFiles, submission)
        }
        return true
    }

    private suspend fun sendValidatedMessage(
        text: String,
        attachedFiles: List<SelectedFile>,
        submission: ComposerSubmission?,
    ) {
        attachmentError(attachedFiles)?.let { message ->
            _uiState.update { it.copy(error = message, isSending = false) }
            failComposerSubmission(submission)
            return
        }
        val knownMessageIds = messages.value.mapTo(mutableSetOf()) { it.message.id }
        val selectedAgent = modelAgentManager.selectedAgent.value
        val selectedModel = modelAgentManager.selectedModel.value
        val selectedVariant = modelAgentManager.currentReasoningEffort()
        filePickerManager.clearAttachedFiles()

        val parts = buildPartInputs(text, attachedFiles)
        val request = SendMessageRequest(
            parts = parts,
            agent = selectedAgent,
            model = selectedModel,
            variant = selectedVariant,
        )

        val result = sessionRepository.sendMessageAsync(SessionId(sessionId), request).await().toApiResult()
        when (result) {
            is ApiResult.Success -> {
                completeComposerSubmission(submission)
                removeQuote()
                if (isCurrentSessionSideChat()) {
                    sideChatManager.requestTitleAfterFirstMessage(sessionId)
                }
                modelAgentManager.markComposerSelectionSent(selectedModel, selectedVariant)
                sessionRepository.acceptEvent(
                    OpenCodeEvent.SessionStatusChanged(sessionId, SessionStatus.Busy),
                )
                _uiState.update { it.copy(isSending = false, isBusy = true, runNotice = null) }
                startResponseReconciliation(knownMessageIds)
                AppLog.d(TAG, "sendMessage: Async call succeeded, waiting for SSE events")
            }
            is ApiResult.Error -> {
                suppressStaleRunErrors = false
                _uiState.update {
                    it.copy(
                        isSending = false,
                        error = "Could not send the message. Check the connection and try again.",
                    )
                }
                failComposerSubmission(submission)
                filePickerManager.restoreAttachedFiles(attachedFiles)
            }
        }
    }

    @Suppress("CyclomaticComplexMethod")
    private fun startResponseReconciliation(
        knownMessageIds: Set<String>,
        initOwnerGeneration: Long? = null,
    ) {
        if (!ownsResponseReconciliation(initOwnerGeneration)) return
        responseReconciliationJob?.cancel()
        if (!ownsResponseReconciliation(initOwnerGeneration)) return
        responseReconciliationJob = viewModelScope.launch {
            var lastNewAssistant: MessageWithParts? = null
            var observedRetry = false

            RESPONSE_RECONCILIATION_DELAYS_MS.forEach { delayMs ->
                delay(delayMs)
                if (!ownsResponseReconciliation(initOwnerGeneration)) return@launch
                if (!_uiState.value.isBusy) return@launch

                val status = runCatching {
                    workspaceClient.getSessionStatuses(workspaceClient.workspace.directory)[sessionId]
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                }.getOrNull()?.let(SessionMapper::mapStatusToDomain)
                if (!ownsResponseReconciliation(initOwnerGeneration)) return@launch
                observedRetry = observedRetry || status is SessionStatus.Retry

                // Reconcile canonical messages BEFORE publishing any status. A terminal Idle
                // published first bumps responseCompletedToken, whose collector cancels this very
                // job while the recovery fetch is still in flight — the run then ends with the
                // completed assistant reachable only via REST and no user-facing explanation.
                // The recent tail keeps this check small: the newest answer lives at the tail and
                // the merge preserves SSE-newer content while repairing deletions in-window.
                runCatching {
                    sessionRepository.loadMessages(
                        SessionId(sessionId),
                        limit = SEND_RECONCILE_TAIL_WINDOW,
                    )
                }.onFailure { error ->
                    if (error is CancellationException) throw error
                }
                if (!ownsResponseReconciliation(initOwnerGeneration)) return@launch
                lastNewAssistant = messages.value.asReversed().firstOrNull { messageWithParts ->
                    messageWithParts.message.id !in knownMessageIds &&
                        messageWithParts.message is Message.Assistant
                } ?: lastNewAssistant

                completedAssistantEvent(lastNewAssistant, status)?.let { event ->
                    if (!ownsResponseReconciliation(initOwnerGeneration)) return@launch
                    sessionRepository.acceptEvent(event)
                    return@launch
                }

                // No assistant completed yet: only non-terminal statuses may be published. A REST
                // Idle with no new assistant must not terminate the run (or cancel this poll);
                // keep polling until an assistant appears or the bounded window is exhausted.
                if (status is SessionStatus.Busy || status is SessionStatus.Retry) {
                    if (!ownsResponseReconciliation(initOwnerGeneration)) return@launch
                    sessionRepository.acceptEvent(OpenCodeEvent.SessionStatusChanged(sessionId, status))
                }
            }

            if (!ownsResponseReconciliation(initOwnerGeneration)) return@launch
            if (!_uiState.value.isBusy) return@launch
            if (!observedRetry) {
                _uiState.update { it.copy(runNotice = RUN_STALLED_NOTICE) }
            }

            // The bounded REST poll exhausted without a terminal status and with no completed
            // assistant: on-device evidence (on a flaky relay link) showed exactly this shape
            // when the SSE stream was dead but REST still worked — sends succeeded while live
            // updates and status events never arrived. Force an SSE-only reconnect from the
            // registry; the successful reconnect drives the repository's active-lease message
            // recovery, so the transcript heals without navigation.
            AppLog.w(TAG, "Run continued past bounded poll; forcing SSE recovery")
            serverConnectionRegistry?.recoverSse(workspaceClient.workspace.server)
        }
    }

    /**
     * A terminal SSE event can be missed (stream gap, app resumed mid-run, run started on another
     * client). Without one the chat keeps showing "in progress" for a finished run and the
     * completion notification never fires. The chat screen calls this while a run is busy; when the
     * server reports the session idle, the terminal event is synthesized so the UI settles.
     */
    @Suppress("ReturnCount")
    suspend fun settleIfRunFinished() {
        if (!_uiState.value.isBusy) return
        val status = runCatching {
            workspaceClient.getSessionStatuses(workspaceClient.workspace.directory)[sessionId]
        }.onFailure { error ->
            if (error is CancellationException) throw error
        }.getOrNull()?.let(SessionMapper::mapStatusToDomain) ?: return
        if (status is SessionStatus.Busy || status is SessionStatus.Retry) return
        AppLog.w(TAG, "Session reported idle while still busy locally; settling the run")
        runCatching {
            sessionRepository.loadMessages(SessionId(sessionId), limit = SEND_RECONCILE_TAIL_WINDOW)
        }
        sessionRepository.acceptEvent(OpenCodeEvent.SessionStatusChanged(sessionId, status))
    }

    private fun ownsResponseReconciliation(initOwnerGeneration: Long?): Boolean =
        initOwnerGeneration == null || isCurrentInitOperation(initOwnerGeneration)

    private fun completedAssistantEvent(
        messageWithParts: MessageWithParts?,
        status: SessionStatus?,
    ): OpenCodeEvent? {
        val assistant = messageWithParts?.message as? Message.Assistant ?: return null
        return when {
            // An authoritative Busy/Retry just fetched from REST means nothing terminal was
            // missed: multi-step runs emit one assistant message per step, so a completed
            // intermediate assistant mid-run must never synthesize a terminal Idle/Error (false
            // completion haptic, unread badge, poll cancellation). The caller republishes the
            // non-terminal status and keeps polling.
            status is SessionStatus.Busy || status is SessionStatus.Retry -> null
            assistant.error != null -> OpenCodeEvent.SessionError(sessionId, assistant.error)
            assistant.completedAt == null && status !is SessionStatus.Idle -> null
            messageWithParts.parts.isEmpty() -> OpenCodeEvent.SessionError(
                sessionId,
                MessageError(
                    name = "EmptyResponseError",
                    message = "The model completed without returning content",
                ),
            )
            else -> OpenCodeEvent.SessionStatusChanged(sessionId, SessionStatus.Idle)
        }
    }

    private fun sendSlashCommand(text: String, submittedDraft: String): Boolean {
        val commandText = text.removePrefix("/")
        val commandName = commandText.substringBefore(" ").trim()
        if (commandName.isEmpty()) return false
        val arguments = commandText.substringAfter(" ", "").trim()
        return executeCommand(commandName, arguments, submittedDraft)
    }

    private fun beginComposerSubmission(draft: String?): ComposerSubmission? {
        pendingComposerSubmission = null
        if (draft == null) return null
        val submission = ComposerSubmission(
            generation = ++composerSubmissionGeneration,
            draft = draft,
        )
        pendingComposerSubmission = PendingComposerSubmission(submission)
        return submission
    }

    private fun completeComposerSubmission(submission: ComposerSubmission?) {
        if (pendingComposerSubmission?.submission?.generation == submission?.generation) {
            pendingComposerSubmission = null
        }
    }

    private fun failComposerSubmission(submission: ComposerSubmission?) {
        val pendingSubmission = pendingComposerSubmission
            ?.takeIf { it.submission.generation == submission?.generation }
            ?: return
        if (pendingSubmission.clearAcknowledged || _uiState.value.inputText.isEmpty()) {
            pendingComposerSubmission = null
            val draft = pendingSubmission.submission.draft
            persistInputText(draft)
            _uiState.update {
                it.copy(
                    inputText = draft,
                    inputSyncGeneration = it.inputSyncGeneration + 1,
                )
            }
        } else {
            pendingComposerSubmission = pendingSubmission.copy(failed = true)
        }
    }

    private fun discardPendingComposerSubmission() {
        pendingComposerSubmission = null
    }

    private fun attachmentError(files: List<SelectedFile>): String? {
        if (files.isEmpty() && !filePickerManager.hasUnresolvedUploads) return null
        val selected = modelAgentManager.selectedModel.value
        val model =
            modelAgentManager.availableModels.value
                .firstOrNull { (provider, model) ->
                    provider == selected?.providerID && model.id == selected?.modelID
                }
                ?.second
        val unsupportedImage =
            model?.capabilities?.input?.image == false &&
                files.any {
                    (it.mimeType ?: FilenameMimeType.resolveOrOctetStream(it.name)).startsWith("image/")
                }
        return when {
            filePickerManager.hasUnresolvedUploads ->
                "Finish reviewing uploads, or retry or remove failed uploads before sending."
            files.isEmpty() -> null
            workspaceClient.workspace.directory == null ->
                "Open a project workspace before attaching files."
            unsupportedImage ->
                "This model does not accept images. Choose an image-capable model or remove the images."
            else -> null
        }
    }

    private fun buildPartInputs(text: String, files: List<SelectedFile>): List<PartInputDto> {
        val parts = mutableListOf<PartInputDto>()
        if (text.isNotEmpty()) {
            parts.add(PartInputDto(type = "text", text = text))
        }
        files.forEach { file ->
            parts.add(
                PartInputDto(
                    type = "file",
                    filename = file.name,
                    mime = file.mimeType ?: FilenameMimeType.resolveOrOctetStream(file.name),
                    url = file.toOpenCodeFileUrl(requireNotNull(workspaceClient.workspace.directory)),
                ),
            )
        }
        return parts
    }

    // --- Permission / question responses ---

    fun respondToPermission(permissionId: String, response: String) {
        viewModelScope.launch {
            val request = PermissionResponseRequest(reply = response)
            // A subagent's permission is shown here but belongs to the child session; v2 validates that owner.
            val owningSessionId = dialogManager.pendingPermissionsByCallId.value.values
                .firstOrNull { it.id == permissionId }?.sessionID ?: sessionId
            val result = safeApiCall { workspaceClient.respondToPermission(owningSessionId, permissionId, request) }
            when (result) {
                is ApiResult.Success -> {
                    dialogManager.clearPermission(permissionId)
                    sessionRepository.clearPermission(SessionId(sessionId), permissionId)
                }
                is ApiResult.Error -> _uiState.update {
                    if (result.message.contains("bad request", ignoreCase = true)) {
                        dialogManager.clearPermission(permissionId)
                        sessionRepository.clearPermission(SessionId(sessionId), permissionId)
                        it
                    } else {
                        it.copy(error = "Could not respond to the permission request. Try again.")
                    }
                }
            }
        }
    }

    fun respondToQuestion(requestId: String, answers: List<List<String>>) {
        viewModelScope.launch {
            val request = QuestionReplyRequest(answers = answers)
            when (val result = safeApiCall { workspaceClient.respondToQuestion(sessionId, requestId, request) }) {
                is ApiResult.Success -> sessionRepository.clearQuestion(SessionId(sessionId), requestId)
                is ApiResult.Error -> _uiState.update {
                    it.copy(
                        error = "Could not answer the question. Try again.",
                    )
                }
            }
        }
    }

    fun dismissQuestion(requestId: String) {
        viewModelScope.launch {
            // Reject the question server-side so the agent's pending request is
            // resolved (otherwise it stays pending forever and the session never
            // goes idle). The local modal is cleared optimistically; the matching
            // question.rejected SSE event (handled in SessionRepositoryImpl) will
            // also reconcile any other attached client.

            when (val result = safeApiCall { workspaceClient.rejectQuestion(sessionId, requestId) }) {
                is ApiResult.Success -> sessionRepository.clearQuestion(SessionId(sessionId), requestId)
                is ApiResult.Error -> {
                    // A NotFound here means it was already resolved elsewhere — clear
                    // locally anyway so the user is not stuck on a dead modal.
                    sessionRepository.clearQuestion(SessionId(sessionId), requestId)
                    AppLog.w(TAG, "Question rejection failed; clearing resolved prompt locally")
                }
            }
        }
    }

    /** Reconcile running background shells after opening, returning, reconnecting, or shell events. */
    fun refreshBackgroundProcesses() {
        backgroundProcessesManager.refresh()
    }

    /** Stop one running background shell; the row shows "Stopping…" until the server confirms it gone. */
    fun stopBackgroundProcess(shellId: String) {
        backgroundProcessesManager.stop(shellId)
    }

    /** Reconcile v2-only pending forms after opening or returning to this session. */
    fun refreshPendingForms() {
        if (!workspaceClient.supportsV2Forms) return
        if (pendingV2FormsRefreshJob?.isActive == true) {
            pendingV2FormsRefreshRequested = true
            return
        }
        pendingV2FormsRefreshRequested = false
        pendingV2FormsRefreshJob = viewModelScope.launch {
            var refreshAgain: Boolean
            do {
                markPendingFormsRefreshing()
                when (val result = safeApiCall { workspaceClient.listPendingForms(sessionId) }) {
                    is ApiResult.Success -> {
                        val summaries = result.data.orEmpty()
                        val hasForeignForm = summaries.any { it.sessionID != sessionId }
                        val pending = summaries.filter { it.sessionID == sessionId }.distinctBy(V2FormInfo::id)
                        _pendingV2Forms.update { current ->
                            val previous = current.forms.associateBy(PendingV2FormUi::id)
                            current.copy(
                                isLoading = false,
                                hasChecked = true,
                                error = if (hasForeignForm) {
                                    "The server returned a form for a different chat. Refresh to try again."
                                } else {
                                    null
                                },
                                forms = pending.map { summary ->
                                    val existing = previous[summary.id]
                                    if (existing == null) {
                                        PendingV2FormUi(id = summary.id)
                                    } else {
                                        existing.copy(isLoading = !existing.isSubmitting)
                                    }
                                },
                            )
                        }
                        pending.forEach { summary ->
                            val item = _pendingV2Forms.value.forms.firstOrNull { it.id == summary.id }
                            if (item?.isSubmitting != true) loadPendingForm(summary.id, preserveError = true)
                        }
                    }
                    is ApiResult.Error -> {
                        AppLog.w(TAG, "Failed to load pending v2 forms")
                        _pendingV2Forms.update {
                            it.copy(
                                isLoading = false,
                                hasChecked = true,
                                error = "Could not check for pending forms. Check the connection and try again.",
                            )
                        }
                    }
                }
                refreshAgain = pendingV2FormsRefreshRequested
                pendingV2FormsRefreshRequested = false
            } while (refreshAgain)
        }
    }

    /** Re-checking an already-completed empty state must not flash a loading card on activation. */
    private fun markPendingFormsRefreshing() {
        _pendingV2Forms.update { current ->
            if (current.hasChecked && current.forms.isEmpty() && current.error == null) {
                current
            } else {
                current.copy(isLoading = true, error = null)
            }
        }
    }

    fun retryPendingForm(formId: String) {
        if (workspaceClient.supportsV2Forms) loadPendingForm(formId, preserveError = false)
    }

    private fun loadPendingForm(formId: String, preserveError: Boolean) {
        val current = _pendingV2Forms.value.forms.firstOrNull { it.id == formId } ?: return
        if (current.isSubmitting) return
        markPendingFormLoading(formId, preserveError)
        viewModelScope.launch {
            when (val result = safeApiCall { workspaceClient.getPendingForm(sessionId, formId) }) {
                is ApiResult.Success -> {
                    val form = result.data
                    if (form.id != formId || form.sessionID != sessionId) {
                        updatePendingForm(formId) {
                            it.copy(
                                isLoading = false,
                                form = null,
                                error = "This form does not belong to the current chat.",
                            )
                        }
                    } else {
                        when (form.state?.status) {
                            "pending" -> updatePendingForm(formId) { item ->
                                item.copy(
                                    isLoading = false,
                                    form = form,
                                    error = if (preserveError) item.error else null,
                                )
                            }
                            "answered", "cancelled" -> removePendingForm(formId)
                            else -> updatePendingForm(formId) {
                                it.copy(
                                    isLoading = false,
                                    form = null,
                                    error = "Could not verify that this form is still pending. Refresh to try again.",
                                )
                            }
                        }
                    }
                }
                is ApiResult.Error -> {
                    AppLog.w(TAG, "Failed to load pending v2 form")
                    if (result.isFormSettled()) {
                        removePendingForm(formId)
                    } else {
                        updatePendingForm(formId) {
                            it.copy(isLoading = false, error = "Could not load this form. Refresh to try again.")
                        }
                    }
                }
            }
        }
    }

    private fun markPendingFormLoading(formId: String, preserveError: Boolean) {
        _pendingV2Forms.update { state ->
            state.copy(
                forms = state.forms.map { item ->
                    if (item.id == formId) {
                        item.copy(
                            isLoading = true,
                            error = if (preserveError) item.error else null,
                        )
                    } else {
                        item
                    }
                },
            )
        }
    }

    fun respondToForm(formId: String, answer: JsonObject) {
        val current = _pendingV2Forms.value.forms.firstOrNull { it.id == formId } ?: return
        if (current.isSubmitting || current.form == null) return
        updatePendingForm(formId) { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = safeApiCall { workspaceClient.replyToForm(sessionId, formId, answer) }) {
                is ApiResult.Success -> {
                    removePendingForm(formId)
                    refreshPendingForms()
                }
                is ApiResult.Error -> {
                    AppLog.w(TAG, "Failed to submit pending v2 form")
                    if (result.isFormSettled()) {
                        removePendingForm(formId)
                    } else {
                        updatePendingForm(formId) {
                            it.copy(
                                isSubmitting = false,
                                error = "Could not submit this form. Check the connection and try again.",
                            )
                        }
                    }
                }
            }
        }
    }

    fun rejectPendingForm(formId: String) {
        val current = _pendingV2Forms.value.forms.firstOrNull { it.id == formId } ?: return
        if (current.isSubmitting || current.form == null) return
        updatePendingForm(formId) { it.copy(isSubmitting = true, error = null) }
        viewModelScope.launch {
            when (val result = safeApiCall { workspaceClient.rejectForm(sessionId, formId) }) {
                is ApiResult.Success -> {
                    removePendingForm(formId)
                    refreshPendingForms()
                }
                is ApiResult.Error -> {
                    AppLog.w(TAG, "Failed to reject pending v2 form")
                    if (result.isFormSettled()) {
                        removePendingForm(formId)
                    } else {
                        updatePendingForm(formId) {
                            it.copy(
                                isSubmitting = false,
                                error = "Could not reject this form. Check the connection and try again.",
                            )
                        }
                    }
                }
            }
        }
    }

    private fun updatePendingForm(formId: String, transform: (PendingV2FormUi) -> PendingV2FormUi) {
        _pendingV2Forms.update { state ->
            state.copy(forms = state.forms.map { item -> if (item.id == formId) transform(item) else item })
        }
    }

    private fun removePendingForm(formId: String) {
        _pendingV2Forms.update { state -> state.copy(forms = state.forms.filterNot { it.id == formId }) }
    }

    private fun ApiResult.Error.isFormSettled(): Boolean = code == HTTP_NOT_FOUND || code == HTTP_CONFLICT

    // --- Commands & Todos ---

    fun loadCommands() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isLoadingCommands = true,
                    commandLoadError = null,
                    commands = it.commands.ifEmpty { BUILTIN_COMMANDS },
                )
            }
            beginLoadStep("Loading slash commands")
            val result = safeApiCall { workspaceClient.listCommands() }
            endLoadStep("Loading slash commands")
            when (result) {
                is ApiResult.Success -> {
                    AppLog.d(TAG, "loadCommands: Got ${result.data.size} commands from API")
                    val apiCommands = result.data.map { CommandMapper.mapToDomain(it) }
                    val allCommands = mergeCommands(apiCommands, BUILTIN_COMMANDS)
                    _uiState.update {
                        it.copy(
                            commands = allCommands,
                            isLoadingCommands = false,
                            hasLoadedWorkspaceCommands = true,
                            commandLoadError = null,
                        )
                    }
                }
                is ApiResult.Error -> {
                    AppLog.e(TAG, "loadCommands failed")
                    _uiState.update {
                        it.copy(
                            commands = it.commands.ifEmpty { BUILTIN_COMMANDS },
                            isLoadingCommands = false,
                            hasLoadedWorkspaceCommands = false,
                            commandLoadError = "Could not load workspace commands. Try again.",
                        )
                    }
                }
            }
        }
    }

    private fun refreshCommandsInBackground() {
        viewModelScope.launch {
            when (val result = safeApiCall { workspaceClient.listCommands() }) {
                is ApiResult.Success -> {
                    val apiCommands = result.data.map(CommandMapper::mapToDomain)
                    _uiState.update {
                        it.copy(
                            commands = mergeCommands(apiCommands, BUILTIN_COMMANDS),
                            hasLoadedWorkspaceCommands = true,
                        )
                    }
                }
                is ApiResult.Error -> AppLog.d(TAG, "Background command refresh failed")
            }
        }
    }

    fun refreshCommandsIfNeeded(force: Boolean = false) {
        val state = _uiState.value
        if (state.isLoadingCommands) return
        if (force || !state.hasLoadedWorkspaceCommands) {
            loadCommands()
        }
    }

    fun executeCommand(
        commandName: String,
        arguments: String,
        submittedDraft: String? = null,
    ): Boolean {
        val dispatchOwner = tryClaimCommandDispatch() ?: return false

        return when (commandName.trim().lowercase()) {
            "undo" -> undoSessionCommand(dispatchOwner, submittedDraft)
            "redo" -> redoSessionCommand(dispatchOwner, submittedDraft)
            "init" -> initializeSession(dispatchOwner, submittedDraft)
            "btw" -> continueSideChatCommand(arguments, dispatchOwner, submittedDraft)
            else -> {
                val submission = beginComposerSubmission(submittedDraft)
                executeServerCommand(commandName, arguments, dispatchOwner, submission)
                true
            }
        }
    }

    @Suppress("ReturnCount")
    private fun continueSideChatCommand(
        arguments: String,
        dispatchOwner: Long,
        submittedDraft: String?,
    ): Boolean {
        val submission = beginComposerSubmission(submittedDraft)
        viewModelScope.launch {
            try {
                val target = sideChatManager.openOrCreateSideChat().getOrNull()
                if (target == null) {
                    val finished = finishCommandDispatch(dispatchOwner) {
                        it.copy(isSending = false, error = SIDE_CHAT_OPEN_FAILED_ERROR)
                    }
                    if (finished) failComposerSubmission(submission)
                    return@launch
                }
                if (arguments.isNotBlank()) {
                    val sendResult = sideChatManager.sendToSideChat(target.sessionId, arguments)
                    if (sendResult.isFailure) {
                        if (target.created) sideChatManager.closeSideChat(target.sessionId)
                        val finished = finishCommandDispatch(dispatchOwner) {
                            it.copy(isSending = false, error = SIDE_CHAT_SEND_FAILED_ERROR)
                        }
                        if (finished) failComposerSubmission(submission)
                        return@launch
                    }
                }
                _openSideChatRequests.emit(target.sessionId)
                val finished = finishCommandDispatch(dispatchOwner) {
                    it.copy(isSending = false)
                }
                if (finished) completeComposerSubmission(submission)
            } finally {
                releaseCommandDispatch(dispatchOwner)
            }
        }
        return true
    }

    @Suppress("ComplexCondition", "ReturnCount")
    private fun tryClaimCommandDispatch(): Long? {
        val dispatchOwner = commandDispatchGeneration.incrementAndGet()
        while (true) {
            val state = _uiState.value
            if (
                commandDispatchOwner.get() != NO_COMMAND_DISPATCH_OWNER ||
                state.isSending ||
                state.isBusy ||
                currentInitOperationGeneration != null
            ) {
                _uiState.update { it.copy(error = COMMAND_REFUSED_WHILE_RUNNING_ERROR) }
                return null
            }
            if (_uiState.compareAndSet(state, state.copy(isSending = true, error = null))) {
                if (commandDispatchOwner.compareAndSet(NO_COMMAND_DISPATCH_OWNER, dispatchOwner)) {
                    // A repository emission can race the UI CAS above. Once the durable owner is
                    // installed, project its sending state again so the endpoint is never in
                    // flight while the UI appears dispatchable. Preserve a refusal another caller
                    // may already have published during that race.
                    _uiState.update {
                        it.copy(
                            isSending = true,
                            error = it.error?.takeIf { error ->
                                error == COMMAND_REFUSED_WHILE_RUNNING_ERROR
                            },
                        )
                    }
                    return dispatchOwner
                }

                // Another caller won ownership after an unrelated repository emission reopened
                // the UI-state CAS window. Its owner keeps isSending asserted; this caller only
                // contributes the visible refusal.
                _uiState.update { it.copy(error = COMMAND_REFUSED_WHILE_RUNNING_ERROR) }
                return null
            }
        }
    }

    private inline fun finishCommandDispatch(
        dispatchOwner: Long,
        updateUi: (ChatUiState) -> ChatUiState,
    ): Boolean {
        if (!commandDispatchOwner.compareAndSet(dispatchOwner, NO_COMMAND_DISPATCH_OWNER)) {
            return false
        }
        _uiState.update(updateUi)
        return true
    }

    private fun releaseCommandDispatch(dispatchOwner: Long) {
        finishCommandDispatch(dispatchOwner) { it.copy(isSending = false) }
    }

    private fun releaseActiveCommandDispatch(clearSending: Boolean) {
        while (true) {
            val dispatchOwner = commandDispatchOwner.get()
            if (dispatchOwner == NO_COMMAND_DISPATCH_OWNER) return
            if (commandDispatchOwner.compareAndSet(dispatchOwner, NO_COMMAND_DISPATCH_OWNER)) {
                if (currentInitCommandDispatchOwner == dispatchOwner) {
                    currentInitCommandDispatchOwner = null
                }
                if (clearSending) {
                    _uiState.update { it.copy(isSending = false) }
                }
                return
            }
        }
    }

    private fun initializeSession(dispatchOwner: Long, submittedDraft: String?): Boolean {
        val selectedModel = modelAgentManager.selectedModel.value
        if (selectedModel == null) {
            suppressStaleRunErrors = false
            finishCommandDispatch(dispatchOwner) {
                it.copy(
                    isSending = false,
                    error = "Select a model before initializing the session.",
                )
            }
            return false
        }

        val submission = beginComposerSubmission(submittedDraft)
        val operationGeneration = ++initOperationGeneration
        currentInitOperationGeneration = operationGeneration
        currentInitCommandDispatchOwner = dispatchOwner
        initTerminalTokenBaseline = null
        responseReconciliationJob?.cancel()
        responseReconciliationJob = null
        suppressStaleRunErrors = true
        val knownMessageIds = messages.value.mapTo(mutableSetOf()) { it.message.id }
        val request = InitSessionRequest(
            messageID = "msg_${UUID.randomUUID()}",
            providerID = selectedModel.providerID,
            modelID = selectedModel.modelID,
        )

        _uiState.update { it.copy(isSending = true, error = null, runNotice = null) }
        val requestJob = viewModelScope.launch(start = CoroutineStart.LAZY) {
            var endpointCompleted = false
            try {
                val result = safeApiCall {
                    sessionRepository.initSession(SessionId(sessionId), request)
                }
                when (result) {
                    is ApiResult.Success -> handleInitCompletion(
                        operationGeneration,
                        dispatchOwner,
                        result.data,
                        knownMessageIds,
                        submission,
                    )
                    is ApiResult.Error -> publishInitFailure(operationGeneration, dispatchOwner, submission)
                }
                endpointCompleted = true
            } finally {
                if (!endpointCompleted) {
                    cancelInitCommandDispatch(operationGeneration, dispatchOwner, submission)
                }
            }
        }
        initRequestJob = requestJob
        requestJob.invokeOnCompletion { cause ->
            if (cause != null) cancelInitCommandDispatch(operationGeneration, dispatchOwner, submission)
        }
        requestJob.start()
        return true
    }

    @Suppress("ReturnCount")
    private fun handleInitCompletion(
        operationGeneration: Long,
        dispatchOwner: Long,
        succeeded: Boolean,
        knownMessageIds: Set<String>,
        submission: ComposerSubmission?,
    ) {
        if (!isCurrentInitOperation(operationGeneration)) return
        if (!succeeded) {
            publishInitFailure(operationGeneration, dispatchOwner, submission)
            return
        }

        if (!isCurrentInitOperation(operationGeneration)) return
        sessionRepository.acceptEvent(
            OpenCodeEvent.SessionStatusChanged(sessionId, SessionStatus.Busy),
        )
        if (!isCurrentInitOperation(operationGeneration)) return
        initTerminalTokenBaseline = repositorySessionState.value.responseCompletedToken
        if (!isCurrentInitOperation(operationGeneration)) return
        if (
            !finishCommandDispatch(dispatchOwner) {
                it.copy(isSending = false, isBusy = true, runNotice = null)
            }
        ) {
            return
        }
        completeComposerSubmission(submission)
        currentInitCommandDispatchOwner = null
        if (!isCurrentInitOperation(operationGeneration)) return
        startResponseReconciliation(knownMessageIds, operationGeneration)
        if (isCurrentInitOperation(operationGeneration)) {
            initRequestJob = null
        }
    }

    @Suppress("ReturnCount")
    private fun publishInitFailure(
        operationGeneration: Long,
        dispatchOwner: Long,
        submission: ComposerSubmission?,
    ) {
        if (!isCurrentInitOperation(operationGeneration)) return
        suppressStaleRunErrors = false
        if (!isCurrentInitOperation(operationGeneration)) return
        if (
            !finishCommandDispatch(dispatchOwner) {
                it.copy(
                    isSending = false,
                    error = "Could not initialize the session. Try again.",
                )
            }
        ) {
            return
        }
        failComposerSubmission(submission)
        currentInitCommandDispatchOwner = null
        completeInitOperation(operationGeneration)
    }

    private fun cancelInitCommandDispatch(
        operationGeneration: Long,
        dispatchOwner: Long,
        submission: ComposerSubmission?,
    ) {
        // Invalidation owns release for a superseded generation, including whether an abort keeps
        // the sending presentation asserted while its own endpoint is pending.
        if (!isCurrentInitOperation(operationGeneration)) return
        suppressStaleRunErrors = false
        releaseCommandDispatch(dispatchOwner)
        completeComposerSubmission(submission)
        currentInitCommandDispatchOwner = null
        completeInitOperation(operationGeneration)
    }

    private fun isCurrentInitOperation(generation: Long): Boolean =
        currentInitOperationGeneration == generation

    private fun completeInitOperation(generation: Long) {
        if (!isCurrentInitOperation(generation)) return
        currentInitOperationGeneration = null
        currentInitCommandDispatchOwner = null
        initRequestJob = null
        initTerminalTokenBaseline = null
    }

    private fun invalidateInitOperation(clearSending: Boolean = true) {
        val dispatchOwner = currentInitCommandDispatchOwner
        discardPendingComposerSubmission()
        initOperationGeneration += 1
        currentInitOperationGeneration = null
        currentInitCommandDispatchOwner = null
        initRequestJob?.cancel()
        initRequestJob = null
        initTerminalTokenBaseline = null
        if (dispatchOwner != null) {
            if (clearSending) {
                releaseCommandDispatch(dispatchOwner)
            } else {
                releaseActiveCommandDispatch(clearSending = false)
            }
        }
    }

    private fun executeServerCommand(
        commandName: String,
        arguments: String,
        dispatchOwner: Long,
        submission: ComposerSubmission?,
    ) {
        viewModelScope.launch {
            try {
                val request = ExecuteCommandRequest(
                    command = commandName,
                    arguments = arguments,
                )
                val result = safeApiCall { workspaceClient.executeCommand(sessionId, request) }
                when (result) {
                    is ApiResult.Success -> {
                        val finished = finishCommandDispatch(dispatchOwner) {
                            it.copy(isSending = false, isBusy = true)
                        }
                        if (finished) completeComposerSubmission(submission)
                    }
                    is ApiResult.Error -> {
                        val finished = finishCommandDispatch(dispatchOwner) {
                            it.copy(isSending = false, error = "Could not execute the command. Try again.")
                        }
                        if (finished) failComposerSubmission(submission)
                    }
                }
            } finally {
                releaseCommandDispatch(dispatchOwner)
            }
        }
    }

    fun loadTodos() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingTodos = true) }
            beginLoadStep("Loading todos")
            val result = safeApiCall { workspaceClient.getSessionTodos(sessionId) }
            endLoadStep("Loading todos")
            when (result) {
                is ApiResult.Success -> {
                    val todos = result.data.map { TodoMapper.mapToDomain(it) }
                    _uiState.update { it.copy(todos = todos, isLoadingTodos = false) }
                }
                is ApiResult.Error -> {
                    _uiState.update { it.copy(isLoadingTodos = false) }
                }
            }
        }
    }

    // --- Revert / Unrevert ---

    private fun undoSessionCommand(dispatchOwner: Long, submittedDraft: String?): Boolean {
        val targetMessageId = previousUserMessageBoundary()
        if (targetMessageId == null) {
            finishCommandDispatch(dispatchOwner) {
                it.copy(isSending = false, error = "Nothing to undo")
            }
            return false
        }
        val submission = beginComposerSubmission(submittedDraft)
        revertSessionTo(targetMessageId, "undo", dispatchOwner, submission)
        return true
    }

    private fun redoSessionCommand(dispatchOwner: Long, submittedDraft: String?): Boolean {
        val targetMessageId = nextUserMessageBoundary()
        if (targetMessageId == null) {
            finishCommandDispatch(dispatchOwner) {
                it.copy(isSending = false, error = "Nothing to redo")
            }
            return false
        }
        val submission = beginComposerSubmission(submittedDraft)
        revertSessionTo(targetMessageId, "redo", dispatchOwner, submission)
        return true
    }

    private fun previousUserMessageBoundary(): String? {
        val userMessages = orderedUserMessages()
        val activeRevertIndex = activeRevertIndex(userMessages) ?: userMessages.size
        return userMessages.getOrNull(activeRevertIndex - 1)?.id
    }

    private fun nextUserMessageBoundary(): String? {
        val userMessages = orderedUserMessages()
        val activeRevertIndex = activeRevertIndex(userMessages) ?: return null
        return userMessages.getOrNull(activeRevertIndex + 1)?.id
    }

    private fun orderedUserMessages(): List<Message.User> = messages.value
        .mapNotNull { it.message as? Message.User }
        .sortedBy { it.createdAt }

    private fun activeRevertIndex(userMessages: List<Message.User>): Int? {
        val activeRevertMessageId = _uiState.value.session?.revert?.messageID ?: return null
        return userMessages.indexOfFirst { it.id == activeRevertMessageId }.takeIf { it >= 0 }
    }

    private fun revertSessionTo(
        messageId: String,
        action: String,
        dispatchOwner: Long,
        submission: ComposerSubmission?,
    ) {
        viewModelScope.launch {
            try {
                val request = RevertSessionRequest(messageID = messageId)
                val result = safeApiCall { workspaceClient.revertSession(sessionId, request) }
                when (result) {
                    is ApiResult.Success -> {
                        if (finishCommandDispatch(dispatchOwner) { it.copy(isSending = false) }) {
                            completeComposerSubmission(submission)
                            loadSession()
                        }
                    }
                    is ApiResult.Error -> {
                        val finished = finishCommandDispatch(dispatchOwner) {
                            it.copy(isSending = false, error = "Could not $action. Try again.")
                        }
                        if (finished) failComposerSubmission(submission)
                    }
                }
            } finally {
                releaseCommandDispatch(dispatchOwner)
            }
        }
    }

    fun revertMessage(messageId: String) {
        viewModelScope.launch {
            val request = RevertSessionRequest(messageID = messageId)
            val result = safeApiCall { workspaceClient.revertSession(sessionId, request) }
            when (result) {
                is ApiResult.Success -> {
                    loadSession() // Refresh to get updated revert state
                }
                is ApiResult.Error -> {
                    _uiState.update { it.copy(error = "Could not revert the session. Try again.") }
                }
            }
        }
    }

    fun unrevertSession() {
        viewModelScope.launch {
            val result = safeApiCall { workspaceClient.unrevertSession(sessionId) }
            when (result) {
                is ApiResult.Success -> {
                    loadSession() // Refresh to clear revert state
                }
                is ApiResult.Error -> {
                    _uiState.update { it.copy(error = "Could not restore the session. Try again.") }
                }
            }
        }
    }

    // --- Abort ---

    /**
     * "Send this queued message now": stop the active run, wait for the session to settle
     * server-side, drop the queued row, and re-send its text as a fresh prompt.
     *
     * Server reality checked against OpenCode 1.18: there is no "run the queued message now"
     * endpoint, message deletion is blocked (409) while a run is active, and abort discards the
     * whole queue — so the queued row cannot be forced while the run lives; aborting, it must be
     * deleted while idle and re-sent. The in-flight turn's partial output stays in the transcript
     * (abort does not erase rows); other queued messages are dropped by the stop and can be
     * force-sent individually afterwards.
     */
    fun forceSendQueued(messageId: String) {
        val queued = messages.value.firstOrNull { it.message.id == messageId } ?: return
        val text = queued.parts
            .filterIsInstance<Part.Text>()
            .filter { !it.synthetic && !it.ignored }
            .joinToString("\n") { it.text }
        if (text.isBlank()) return

        viewModelScope.launch {
            _uiState.update { it.copy(isSending = true, error = null) }
            suppressStaleRunErrors = true
            when (sessionRepository.abortSession(SessionId(sessionId)).await().toApiResult()) {
                is ApiResult.Success -> Unit
                is ApiResult.Error -> {
                    suppressStaleRunErrors = false
                    _uiState.update {
                        it.copy(isSending = false, error = "Could not stop the current run to send it now.")
                    }
                    return@launch
                }
            }

            // The abort is async on the server: wait for Idle (bounded) before touching the queue.
            var idle = false
            repeat(FORCE_SEND_IDLE_ATTEMPTS) {
                val statuses = runCatching {
                    workspaceClient.getSessionStatuses(workspaceClient.workspace.directory)
                }.getOrNull()
                val status = statuses?.get(sessionId)
                if (status == null || status.type == "idle") {
                    idle = true
                    return@repeat
                }
                delay(FORCE_SEND_IDLE_DELAY_MS)
            }

            // Drop the queued row now that deletion is allowed; failure is cosmetic only.
            if (idle) {
                runCatching { workspaceClient.removeMessage(sessionId, messageId) }
                    .onFailure { AppLog.w(TAG, "Queued row removal failed: ${it.javaClass.simpleName}") }
            }

            // Re-send as a fresh prompt (same request shape as a normal send).
            resendQueuedText(text)
        }
    }

    /** Re-sends force-sent text as a fresh prompt with fresh-message reconciliation. */
    private suspend fun resendQueuedText(text: String) {
        val knownMessageIds = messages.value.mapTo(mutableSetOf()) { it.message.id }
        val request = SendMessageRequest(parts = buildPartInputs(text, emptyList()))
        when (sessionRepository.sendMessageAsync(SessionId(sessionId), request).await().toApiResult()) {
            is ApiResult.Success -> {
                invalidateInitOperation()
                responseReconciliationJob?.cancel()
                responseReconciliationJob = null
                sessionRepository.acceptEvent(
                    OpenCodeEvent.SessionStatusChanged(sessionId, SessionStatus.Busy)
                )
                _uiState.update { it.copy(isSending = false, isBusy = true, runNotice = null) }
                startResponseReconciliation(knownMessageIds)
            }
            is ApiResult.Error -> {
                suppressStaleRunErrors = false
                _uiState.update {
                    it.copy(isSending = false, error = "The run stopped, but re-sending failed. Check the connection.")
                }
            }
        }
    }

    fun abortSession() {
        // Abort supersedes any command endpoint. Retire its dispatch owner immediately so a
        // non-cooperative response cannot publish stale success/error state, but leave the
        // sending presentation asserted until the abort endpoint itself resolves.
        invalidateInitOperation(clearSending = false)
        releaseActiveCommandDispatch(clearSending = false)
        responseReconciliationJob?.cancel()
        responseReconciliationJob = null
        viewModelScope.launch {
            when (val result = sessionRepository.abortSession(SessionId(sessionId)).await().toApiResult()) {
                is ApiResult.Success -> {
                    suppressStaleRunErrors = false
                    sessionRepository.clearStreamingFlags(SessionId(sessionId))
                    _uiState.update { it.copy(isBusy = false, isSending = false, runNotice = null) }
                }
                is ApiResult.Error -> {
                    suppressStaleRunErrors = false
                    _uiState.update {
                        it.copy(isSending = false, error = "Could not stop the run. Try again.")
                    }
                }
            }
        }
    }

    override fun onCleared() {
        invalidateInitOperation()
        releaseActiveCommandDispatch(clearSending = true)
        responseReconciliationJob?.cancel()
        responseReconciliationJob = null
        sessionLease.close()
        super.onCleared()
    }

    private fun dev.blazelight.p4oc.domain.model.MessageError.toHumanMessage(): String = when {
        name == "ProviderAuthError" -> "Provider authentication required"
        isUsageLimit() -> "Model usage limit reached. Try again later or choose another model."
        name == "EmptyResponseError" ->
            "The model returned no response. The provider may be unavailable or rate-limited."
        isRetryable -> "The request failed temporarily. Try again."
        else -> "The run failed. Try again."
    }

    private fun dev.blazelight.p4oc.domain.model.MessageError.isUsageLimit(): Boolean =
        statusCode == HTTP_TOO_MANY_REQUESTS ||
            message.containsUsageLimitMarker() ||
            responseBody.containsUsageLimitMarker()

    private fun SessionStatus.Retry.toHumanMessage(): String =
        if (message.containsUsageLimitMarker()) {
            "Model usage limit reached. OpenCode is retrying${attemptLabel()}."
        } else {
            "The model request failed temporarily. OpenCode is retrying${attemptLabel()}."
        }

    private fun SessionStatus.Retry.attemptLabel(): String =
        if (attempt > 0) " (attempt $attempt)" else ""

    private fun String?.containsUsageLimitMarker(): Boolean {
        val normalized = this?.lowercase().orEmpty()
        return "rate limit" in normalized || "rate-limit" in normalized ||
            "too many requests" in normalized || "status 429" in normalized ||
            "free usage exceeded" in normalized || "free limit" in normalized
    }

    private fun <T> Result<T>.toApiResult(): ApiResult<T> = fold(
        onSuccess = { ApiResult.Success(it) },
        onFailure = { ApiResult.Error(message = it.message ?: "Unknown error", throwable = it) },
    )
}

private fun mergeCommands(
    serverCommands: List<Command>,
    localFallbacks: List<Command>,
): List<Command> {
    val serverCommandNames = serverCommands.mapTo(HashSet(serverCommands.size), Command::name)
    return buildList(serverCommands.size + localFallbacks.size) {
        addAll(serverCommands)
        localFallbacks.filterTo(this) { it.name !in serverCommandNames }
    }
}

/**
 * Core UI state — only session lifecycle, sending state, commands, and todos.
 * Model/agent, file picker, and dialog state are exposed via sub-manager StateFlows.
 */
data class ChatUiState(
    val session: Session? = null,
    val inputText: String = "",
    val quoteText: String = "",
    val quoteTruncated: Boolean = false,
    val inputSyncGeneration: Long = 0,
    /** Increments whenever a quote action asks the composer to take focus. */
    val composerFocusRequestId: Long = 0,
    val isLoading: Boolean = false,
    val isLoadingOlderMessages: Boolean = false,
    val hasOlderMessages: Boolean = false,
    val historyLimit: Int = 0,
    val loadingSteps: Set<String> = emptySet(),
    val isSending: Boolean = false,
    val isBusy: Boolean = false,
    val error: String? = null,
    val runNotice: String? = null,
    val commands: List<Command> = emptyList(),
    val isLoadingCommands: Boolean = false,
    val hasLoadedWorkspaceCommands: Boolean = false,
    val commandLoadError: String? = null,
    val todos: List<Todo> = emptyList(),
    val isLoadingTodos: Boolean = false,
)

data class PendingV2FormsUiState(
    val isLoading: Boolean = false,
    val error: String? = null,
    val forms: List<PendingV2FormUi> = emptyList(),
    /** True after at least one completed check, so later refreshes do not flash a loading card. */
    val hasChecked: Boolean = false,
)

data class PendingV2FormUi(
    val id: String,
    val form: V2FormInfo? = null,
    val isLoading: Boolean = true,
    val isSubmitting: Boolean = false,
    val error: String? = null,
)

@file:Suppress("ImportOrdering", "DEPRECATION")

package dev.blazelight.p4oc.ui.screens.chat

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.core.network.ConnectionState
import dev.blazelight.p4oc.data.remote.dto.ModelInput
import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.domain.model.Permission
import dev.blazelight.p4oc.domain.model.SessionConnectionState
import dev.blazelight.p4oc.domain.model.SessionPresence
import dev.blazelight.p4oc.ui.components.TuiAlertDialog
import dev.blazelight.p4oc.ui.components.TuiButton
import dev.blazelight.p4oc.ui.components.TuiConfirmDialog
import dev.blazelight.p4oc.ui.components.TuiDropdownMenuItem
import dev.blazelight.p4oc.ui.components.ServerTag
import dev.blazelight.p4oc.ui.components.TuiLoadingScreen
import dev.blazelight.p4oc.ui.components.TuiSnackbar
import dev.blazelight.p4oc.ui.components.TuiTopBar
import dev.blazelight.p4oc.ui.components.chat.AttachmentSourceSheet
import dev.blazelight.p4oc.ui.components.chat.ChatInputBar
import dev.blazelight.p4oc.ui.components.chat.ChatJumpNavigationButtons
import dev.blazelight.p4oc.ui.components.chat.FilePickerDialog
import dev.blazelight.p4oc.ui.components.chat.InlinePermissionPrompt
import dev.blazelight.p4oc.ui.components.chat.LocalChatMediaLoader
import dev.blazelight.p4oc.ui.components.chat.LocalMiniAgentHighlights
import dev.blazelight.p4oc.ui.components.chat.LocalQuoteSelectionActions
import dev.blazelight.p4oc.ui.components.chat.MiniAgentHighlightActions
import dev.blazelight.p4oc.ui.components.chat.ModelAgentSelectorBar
import dev.blazelight.p4oc.ui.components.chat.PhoneAttachmentSheet
import dev.blazelight.p4oc.ui.components.chat.QuoteSelectionActions
import dev.blazelight.p4oc.ui.components.command.CommandPalette
import dev.blazelight.p4oc.ui.components.command.rememberResolvedCommandMetadata
import dev.blazelight.p4oc.ui.components.question.InlineQuestionCard
import dev.blazelight.p4oc.ui.components.form.InlineV2FormCard
import dev.blazelight.p4oc.ui.components.form.InlineV2FormStatusCard
import dev.blazelight.p4oc.ui.components.status.SessionStatusDot
import dev.blazelight.p4oc.ui.components.todo.TodoTrackerSheet
import dev.blazelight.p4oc.ui.components.toolwidgets.ToolWidgetState
import dev.blazelight.p4oc.ui.screens.chat.miniagent.MiniAgentHost
import dev.blazelight.p4oc.ui.screens.files.upload.ContentResolverUploadSource
import dev.blazelight.p4oc.ui.screens.files.upload.UploadProgressSheet
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing
import dev.blazelight.p4oc.ui.workspace.LocalWorkspaceLabels
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import org.koin.androidx.compose.koinViewModel

private const val BUSY_SETTLE_INTERVAL_MS = 20_000L
private const val RUNNING_SCRIPT_TAIL_LINES = 15
internal fun pendingPermissionAttentionVersion(pendingPermissionCallIds: Set<String>): String =
    pendingPermissionCallIds.sorted().joinToString(separator = "\u001F")

internal fun hasNewPendingPermission(previous: Set<String>, current: Set<String>): Boolean =
    current.any { it !in previous }

internal fun pendingPermissionBlockIndex(
    blocks: List<MessageBlock>,
    pendingCallIds: Set<String>,
): Int? = blocks.indexOfFirst { block ->
    val messages = when (block) {
        is MessageBlock.UserBlock -> listOf(block.message)
        is MessageBlock.AssistantBlock -> block.messages
    }
    messages.any { message ->
        message.parts.any { part -> part is Part.Tool && part.callID in pendingCallIds }
    }
}.takeIf { it >= 0 }

/** Permissions with no live tool call are session-scoped and must not be attached to an arbitrary message. */
internal fun unmatchedPendingPermissions(
    messages: List<MessageWithParts>,
    pendingPermissionsByKey: Map<String, Permission>,
): List<Permission> {
    val renderedToolCallIds = messages.asSequence()
        .flatMap { it.parts.asSequence() }
        .filterIsInstance<Part.Tool>()
        .map { it.callID }
        .toSet()
    return pendingPermissionsByKey.values
        .filter { permission -> permission.callID.isNullOrBlank() || permission.callID !in renderedToolCallIds }
        .distinctBy(Permission::id)
}

internal fun hasChatContent(
    hasMessages: Boolean,
    isBusy: Boolean,
    hasPendingQuestion: Boolean,
    hasSessionPendingPermissions: Boolean,
): Boolean = hasMessages || isBusy || hasPendingQuestion || hasSessionPendingPermissions

/**
 * Identity of the workspace an external phone picker was launched against. Deliberately
 * excludes the session id: it is null until the session loads, so including it made a
 * process-restored picker result compare against a different key and report a bogus
 * "workspace changed". The per-screen activity-result registration already binds the
 * result to the chat that launched it; only the server/workspace can really drift.
 */
internal fun attachmentOwnerKey(serverEndpointKey: String, workspaceDirectory: String?): String =
    "$serverEndpointKey|${workspaceDirectory.orEmpty()}"

internal enum class ChatLoadingOverlay {
    None,
    Transparent,
    Opaque,
}

/**
 * Presentation seam for the chat loading indicator. An opaque full-bleed overlay is shown only
 * while the session messages themselves are loading over an empty transcript, so cached or
 * populated content stays visible. Incidental in-session steps (slash commands, todos, file
 * picker) render a small transparent centered indicator regardless of content; when there is no
 * loading activity at all no overlay is shown.
 */
internal fun chatLoadingOverlay(
    isMessageLoading: Boolean,
    hasActiveLoadSteps: Boolean,
    hasContent: Boolean,
): ChatLoadingOverlay = when {
    !isMessageLoading && !hasActiveLoadSteps -> ChatLoadingOverlay.None
    isMessageLoading && !hasContent -> ChatLoadingOverlay.Opaque
    else -> ChatLoadingOverlay.Transparent
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod", "FunctionNaming")
fun ChatScreen(
    viewModel: ChatViewModel = koinViewModel(),
    onNavigateBack: () -> Unit,
    onOpenTerminal: () -> Unit,
    onOpenFiles: () -> Unit,
    onViewSessionDiff: ((String) -> Unit)? = null,
    onOpenSubSession: ((String) -> Unit)? = null,
    onProviderAuthRequired: ((String) -> Unit)? = null,
    onSessionLoaded: ((sessionId: String, sessionTitle: String, isSidechat: Boolean, mainId: String?) -> Unit)? = null,
    onConnectionStateChanged: ((SessionConnectionState?) -> Unit)? = null,
    onOpenSideChat: ((String) -> Unit)? = null,
    onOpenMainChat: ((String) -> Unit)? = null,
    onCloseSideChatTab: ((String) -> Unit)? = null,
    isActiveTab: () -> Boolean = { true },
    requestInitialInputFocus: Boolean = false,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val messages by viewModel.messages.collectAsStateWithLifecycle()
    val connectionState by viewModel.connectionState.collectAsStateWithLifecycle()
    val serverName by viewModel.serverName.collectAsStateWithLifecycle()
    val branchName by viewModel.branchName.collectAsStateWithLifecycle()
    val sessionConnectionState by viewModel.sessionConnectionState.collectAsStateWithLifecycle()
    val visualSettings by viewModel.visualSettings.collectAsStateWithLifecycle()
    val chatSettings by viewModel.chatSettings.collectAsStateWithLifecycle()

    // Sub-manager state
    val pendingQuestion by viewModel.dialogManager.pendingQuestion.collectAsStateWithLifecycle()
    val pendingV2Forms by viewModel.pendingV2Forms.collectAsStateWithLifecycle()
    val pendingPermissionsByCallId by viewModel.dialogManager.pendingPermissionsByCallId.collectAsStateWithLifecycle()
    val sessionPendingPermissions = remember(messages, pendingPermissionsByCallId) {
        unmatchedPendingPermissions(messages, pendingPermissionsByCallId)
    }
    val availableAgents by viewModel.modelAgentManager.availableAgents.collectAsStateWithLifecycle()
    val selectedAgent by viewModel.modelAgentManager.selectedAgent.collectAsStateWithLifecycle()
    val availableModels by viewModel.modelAgentManager.availableModels.collectAsStateWithLifecycle()
    val providerNames by viewModel.modelAgentManager.providerNames.collectAsStateWithLifecycle()
    val selectedModel by viewModel.modelAgentManager.selectedModel.collectAsStateWithLifecycle()
    val selectedReasoningEffort by viewModel.modelAgentManager.selectedReasoningEffort.collectAsStateWithLifecycle()
    val favoriteModels by viewModel.modelAgentManager.favoriteModels.collectAsStateWithLifecycle()
    val recentModels by viewModel.modelAgentManager.recentModels.collectAsStateWithLifecycle()
    val attachedFiles by viewModel.filePickerManager.attachedFiles.collectAsStateWithLifecycle()
    val pickerFiles by viewModel.filePickerManager.pickerFiles.collectAsStateWithLifecycle()
    val pickerCurrentPath by viewModel.filePickerManager.pickerCurrentPath.collectAsStateWithLifecycle()
    val isPickerLoading by viewModel.filePickerManager.isPickerLoading.collectAsStateWithLifecycle()
    val pickerError by viewModel.filePickerManager.pickerError.collectAsStateWithLifecycle()
    val uploadState by viewModel.filePickerManager.uploadState.collectAsStateWithLifecycle()
    val phoneReview by viewModel.filePickerManager.phoneReview.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val uploadSource = remember(context) {
        ContentResolverUploadSource(context.applicationContext.contentResolver)
    }
    val attachmentWorkspace = viewModel.filePickerManager.workspace
    val attachmentOwner = attachmentOwnerKey(
        attachmentWorkspace.server.endpointKey,
        attachmentWorkspace.directory,
    )
    var launchedAttachmentOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var attachmentOwnerError by remember { mutableStateOf(false) }
    val acceptPhoneSelection: (List<Uri>) -> Unit = { uris ->
        if (uris.isNotEmpty()) {
            if (launchedAttachmentOwner == attachmentOwner) {
                viewModel.filePickerManager.reviewPhoneFiles(
                    uploadSource,
                    uris.map { it.toString() },
                )
            } else {
                attachmentOwnerError = true
            }
        }
        launchedAttachmentOwner = null
    }
    val subagents by viewModel.subagents.collectAsStateWithLifecycle()
    val sideChats by viewModel.sideChats.collectAsStateWithLifecycle()
    val mainChat by viewModel.mainChat.collectAsStateWithLifecycle()
    val runningScripts by viewModel.runningScripts.collectAsStateWithLifecycle()
    val backgroundProcesses by viewModel.backgroundProcesses.collectAsStateWithLifecycle()
    var showRunningScripts by remember { mutableStateOf(false) }
    var showAgentMessaging by remember { mutableStateOf(false) }
    var showSideChatPicker by remember { mutableStateOf(false) }
    // A missed terminal event leaves the chat "in progress" forever; ask the server while busy.
    LaunchedEffect(uiState.isBusy) {
        while (uiState.isBusy) {
            delay(BUSY_SETTLE_INTERVAL_MS)
            viewModel.settleIfRunFinished()
        }
    }
    val voiceModel by viewModel.voiceModel.collectAsStateWithLifecycle()
    val voiceAssistant by viewModel.voiceAssistant.collectAsStateWithLifecycle()
    val whisperModelStore: dev.blazelight.p4oc.core.voice.WhisperModelStore = koinInject()
    val sherpaModelStore: dev.blazelight.p4oc.core.voice.SherpaModelStore = koinInject()
    val whisperController = remember {
        dev.blazelight.p4oc.core.voice.VoiceInputController(whisperModelStore)
    }
    val sherpaController = remember {
        dev.blazelight.p4oc.core.voice.SherpaVoiceController(sherpaModelStore)
    }
    val moonshineModelStore: dev.blazelight.p4oc.core.voice.MoonshineModelStore = koinInject()
    val moonshineController = remember {
        dev.blazelight.p4oc.core.voice.MoonshineVoiceController(moonshineModelStore)
    }
    val voiceController: dev.blazelight.p4oc.core.voice.VoiceController =
        when (voiceAssistant) {
            dev.blazelight.p4oc.core.voice.VoiceAssistant.Sherpa -> sherpaController
            dev.blazelight.p4oc.core.voice.VoiceAssistant.Moonshine -> moonshineController
            dev.blazelight.p4oc.core.voice.VoiceAssistant.Whisper -> whisperController
        }
    val streamingController: dev.blazelight.p4oc.core.voice.VoiceController =
        if (voiceAssistant == dev.blazelight.p4oc.core.voice.VoiceAssistant.Moonshine) {
            moonshineController
        } else {
            sherpaController
        }
    val streamingReady = if (voiceAssistant == dev.blazelight.p4oc.core.voice.VoiceAssistant.Moonshine) {
        runCatching { moonshineModelStore.isReady() }.getOrDefault(false)
    } else {
        runCatching { sherpaModelStore.isReady() }.getOrDefault(false)
    }
    val streamingNotice = if (voiceAssistant == dev.blazelight.p4oc.core.voice.VoiceAssistant.Moonshine) {
        R.string.voice_mode_needs_moonshine
    } else {
        R.string.voice_mode_needs_sherpa
    }
    val voiceState by voiceController.state.collectAsStateWithLifecycle()
    val ttsSpeaker: dev.blazelight.p4oc.core.voice.TtsSpeaker = koinInject()
    val settingsDataStore: dev.blazelight.p4oc.core.datastore.SettingsDataStore = koinInject()
    val speakerModelStore: dev.blazelight.p4oc.core.voice.SpeakerModelStore = koinInject()
    val isolation by settingsDataStore.voiceIsolation.collectAsStateWithLifecycle(
        initialValue = dev.blazelight.p4oc.core.datastore.SettingsDataStore.VoiceIsolationSettings(),
    )
    val speakerEmbedder = remember(isolation.isEnrolled) {
        if (isolation.isEnrolled && speakerModelStore.isReady()) {
            runCatching {
                dev.blazelight.p4oc.core.voice.SpeakerEmbedder(speakerModelStore.modelFile())
            }.getOrNull()
        } else {
            null
        }
    }
    DisposableEffect(speakerEmbedder) {
        onDispose { speakerEmbedder?.close() }
    }
    // Other people in the car are filtered per utterance, before the wake word is considered.
    val speakerGateCheck by rememberUpdatedState(
        dev.blazelight.p4oc.core.voice.VoiceModeController.SpeakerGateCheck { samples ->
            if (!isolation.enabled || !isolation.isEnrolled || speakerEmbedder == null) {
                true
            } else {
                val candidate = speakerEmbedder.embed(samples)
                // If an embedding cannot be computed, keep the utterance rather than swallow it.
                candidate == null || dev.blazelight.p4oc.core.voice.SpeakerGate.isSameSpeaker(
                    isolation.profile.toFloatArray(),
                    candidate,
                    isolation.threshold,
                )
            }
        },
    )
    val voiceModeScope = rememberCoroutineScope()
    val voiceCue: dev.blazelight.p4oc.core.voice.VoiceCue = koinInject()
    val voiceMode = remember(voiceModeScope, voiceAssistant) {
        dev.blazelight.p4oc.core.voice.VoiceModeController(
            scope = voiceModeScope,
            stt = streamingController,
            tts = ttsSpeaker,
            actions = object : dev.blazelight.p4oc.core.voice.VoiceModeController.Actions {
                override suspend fun prepareSideChat() = viewModel.prepareVoiceSideChat()
                override suspend fun askSideChat(prompt: String) = viewModel.askVoiceSideChat(prompt)
                override suspend fun askMainChat(prompt: String) = viewModel.askVoiceMainChat(prompt)
                override suspend fun resetSideChat() = viewModel.resetVoiceSideChat()
                override suspend fun setPlanMode(plan: Boolean) = viewModel.setVoicePlanMode(plan)
                override suspend fun setModel(query: String) = viewModel.setVoiceModel(query)
                override suspend fun setEffort(level: String?) = viewModel.setVoiceEffort(level)
            },
            speakerGate = dev.blazelight.p4oc.core.voice.VoiceModeController.SpeakerGateCheck { samples ->
                speakerGateCheck.isEnrolledSpeaker(samples)
            },
            cue = voiceCue,
        )
    }
    val voiceModeState by voiceMode.state.collectAsStateWithLifecycle()
    // Switching engines replaces the controller; stop the old one so it cannot keep the mic.
    DisposableEffect(voiceMode) {
        onDispose { voiceMode.stop() }
    }
    var voiceModeNotice by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            voiceMode.stop()
            // Voice mode's fork is disposable; drop it instead of leaving it in the session tree.
            viewModel.releaseVoiceSideChatAsync()
            whisperController.release()
            sherpaController.release()
            moonshineController.release()
        }
    }
    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            voiceController.start(onText = { viewModel.updateInput(it) })
        }
    }
    val voiceModePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            voiceMode.start()
        } else {
            voiceModeNotice = context.getString(R.string.voice_mode_mic_permission)
        }
    }
    val startVoiceMode: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        when {
            !streamingReady -> voiceModeNotice = context.getString(streamingNotice)
            granted -> voiceMode.start()
            else -> voiceModePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }
    val startVoice: () -> Unit = {
        val granted = ContextCompat.checkSelfPermission(
            context,
            android.Manifest.permission.RECORD_AUDIO,
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) {
            voiceController.start(onText = { viewModel.updateInput(it) })
        } else {
            micPermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
        }
    }
    val uploadLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        acceptPhoneSelection(uris)
    }
    val photosLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(),
    ) { uris ->
        acceptPhoneSelection(uris)
    }

    // A spoken "open <chat>" on Home continues hands-free here instead of stopping at the tab switch.
    val handoffSessionId by dev.blazelight.p4oc.core.voice.VoiceModeHandoff.requested
        .collectAsStateWithLifecycle()
    val currentStartVoiceMode by rememberUpdatedState(startVoiceMode)
    LaunchedEffect(handoffSessionId, uiState.session?.id) {
        val sessionId = uiState.session?.id ?: return@LaunchedEffect
        snapshotFlow { isActiveTab() }
            .filter { it }
            .collect {
                if (dev.blazelight.p4oc.core.voice.VoiceModeHandoff.consume(sessionId)) {
                    currentStartVoiceMode()
                }
            }
    }

    // Notify parent when session is loaded
    LaunchedEffect(uiState.session, mainChat) {
        uiState.session?.let { session ->
            val mainId = if (session.isSidechat) {
                mainChat?.sessionId ?: session.parentID
            } else {
                session.id
            }
            onSessionLoaded?.invoke(session.id, session.title, session.isSidechat, mainId)
        }
    }

    // Propagate connection state changes to parent (for tab indicator)
    LaunchedEffect(sessionConnectionState) {
        onConnectionStateChanged?.invoke(sessionConnectionState)
    }

    // Mark as read when the tab becomes active. markAsRead() also refreshes pending forms and
    // background processes once, so activation does not issue duplicate network refreshes.
    LaunchedEffect(viewModel) {
        snapshotFlow { isActiveTab() }
            .distinctUntilChanged()
            .collect { active ->
                if (active) {
                    viewModel.markAsRead()
                } else {
                    viewModel.markInactive()
                    voiceController.cancel()
                    if (voiceMode.isActive) {
                        voiceMode.stop()
                        viewModel.releaseVoiceSideChatAsync()
                    }
                }
            }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && isActiveTab()) {
                viewModel.refreshPendingForms()
                viewModel.refreshBackgroundProcesses()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.sessionMissing.collect { onNavigateBack() }
    }

    // Convert setting string to ToolWidgetState
    val defaultToolWidgetState = remember(visualSettings.toolWidgetDefaultState) {
        ToolWidgetState.fromString(visualSettings.toolWidgetDefaultState)
    }

    val listState = rememberSaveable(uiState.session?.id, saver = LazyListState.Saver) { LazyListState() }
    var showCommandPalette by remember { mutableStateOf(false) }
    var showTodoTracker by remember { mutableStateOf(false) }
    var showFilePicker by remember { mutableStateOf(false) }
    var showAttachmentSources by remember { mutableStateOf(false) }
    var choosingUploadFolder by remember { mutableStateOf(false) }
    var showUploads by remember { mutableStateOf(true) }
    var showRevertDialog by remember { mutableStateOf<String?>(null) }
    if (attachmentOwnerError) {
        TuiAlertDialog(
            onDismissRequest = { attachmentOwnerError = false },
            title = stringResource(R.string.chat_attachment_workspace_changed_title),
            modifier = Modifier.testTag("chat_attachment_workspace_changed"),
            confirmButton = {
                TuiButton(onClick = { attachmentOwnerError = false }) {
                    Text(stringResource(android.R.string.ok))
                }
            },
        ) {
            Text(stringResource(R.string.chat_attachment_workspace_changed_message))
        }
    }

    val scrollRestorationState = rememberSaveable(
        uiState.session?.id,
        saver = ChatScrollRestorationState.Saver
    ) { ChatScrollRestorationState() }
    // A fresh list is positioned at its tail before it is composed for the first time, so the
    // first open never lays out the oldest loaded message just to jump to the newest one.
    var initialListPositioned by rememberSaveable(uiState.session?.id) {
        mutableStateOf(scrollRestorationState.didInitialTailScroll)
    }
    val messageBlocks = remember(messages, uiState.isBusy) { groupMessagesIntoBlocks(messages, uiState.isBusy) }
    val olderMessagesItemOffset = if (uiState.hasOlderMessages) 1 else 0
    // A streaming assistant is initially reported with all-zero token totals.
    // Retain the newest meaningful usage until the live reply gains real usage.
    val contextUsage = remember(messages) { latestAssistantContextUsage(messages) }
    val searchMatches = remember(messageBlocks, scrollRestorationState.searchQuery) {
        findChatMatches(messageBlocks, scrollRestorationState.searchQuery)
    }
    val promptHistory = remember(messages) { messages.toPromptHistory() }
    val coroutineScope = rememberCoroutineScope()
    var composerFocused by remember { mutableStateOf(false) }
    val quoteSelectionActions = remember(viewModel) {
        QuoteSelectionActions(
            onQuote = viewModel::quoteInCurrentChat,
            onQuoteInSideChat = viewModel::quoteInSideChat,
            onAsk = viewModel::askAboutSelection,
        )
    }
    val miniAgentHighlights by viewModel.miniAgentHighlights.collectAsStateWithLifecycle()
    val miniAgentHighlightActions = remember(viewModel, miniAgentHighlights) {
        MiniAgentHighlightActions(
            highlights = miniAgentHighlights,
            onOpen = viewModel::openMiniAgentThread,
        )
    }

    // Derived state: true when the list cannot advance toward the tail. Keyed on listState so a
    // session's async null->id load (which recreates listState) cannot leave this observing a
    // discarded, zero-item instance.
    val isAtBottom by remember(listState) {
        derivedStateOf { !listState.canScrollForward }
    }
    val textOffsets = remember(uiState.session?.id) { mutableStateMapOf<String, Int>() }
    val previousAnchor by remember(listState, messageBlocks, olderMessagesItemOffset, textOffsets) {
        derivedStateOf {
            val anchors = navigationAnchors(messageBlocks, textOffsets)
            previousMessageAnchor(
                anchors = anchors,
                firstVisibleBlockIndex = listState.firstVisibleItemIndex - olderMessagesItemOffset,
                firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
            )
        }
    }

    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    BackHandler {
        if (scrollRestorationState.showSearch) {
            scrollRestorationState.showSearch = false
            scrollRestorationState.searchQuery = ""
        } else {
            focusManager.clearFocus()
            keyboardController?.hide()
            onNavigateBack()
        }
    }

    // A user drag disables tail-following immediately so IME pinning cannot fight the gesture.
    LaunchedEffect(listState, uiState.session?.id) {
        listState.interactionSource.interactions
            .filterIsInstance<DragInteraction.Start>()
            .collect { scrollRestorationState.onUserScrollStarted() }
    }

    // Re-evaluate follow state after any scroll (touch, wheel, keyboard, semantics/TalkBack)
    // settles. The initial emission is ignored so a freshly composed list does not settle from a
    // stale position; the frame wait lets the final layout commit before reading the live bottom.
    LaunchedEffect(listState, uiState.session?.id) {
        snapshotFlow { listState.isScrollInProgress }
            .drop(1)
            .collect { scrolling ->
                if (!scrolling) {
                    withFrameNanos { }
                    scrollRestorationState.onScrollSettled(!listState.canScrollForward)
                }
            }
    }

    // Auto-scroll when new messages arrive or content changes during streaming
    val messageCount = messages.size
    val tailMessage = messages.lastOrNull()
    val tailContentVersion = tailMessage?.parts?.sumOf { part ->
        when (part) {
            is Part.Text -> part.text.length
            is Part.Reasoning -> part.text.length
            else -> 1
        }
    } ?: 0
    val isBusy = uiState.isBusy
    val pendingQuestionId = pendingQuestion?.id
    val showFormsLoadingCard = pendingV2Forms.isLoading && pendingV2Forms.forms.isEmpty()
    val showFormsErrorCard = pendingV2Forms.error != null
    val hasRenderableFormContent = pendingV2Forms.forms.isNotEmpty() ||
        showFormsLoadingCard || showFormsErrorCard
    val pendingFormVersion = buildString {
        append(pendingV2Forms.isLoading)
        append(pendingV2Forms.error != null)
        pendingV2Forms.forms.forEach { item ->
            append(item.id)
            append(':')
            append(item.form != null)
            append(item.isLoading)
            append(item.error != null)
        }
    }
    val pendingPermissionCallIds = pendingPermissionsByCallId.keys
    val pendingPermissionVersion = pendingPermissionAttentionVersion(pendingPermissionCallIds)
    val hasRenderableTailContent = messages.isNotEmpty() || pendingQuestionId != null ||
        hasRenderableFormContent || sessionPendingPermissions.isNotEmpty()
    val hasRenderableTail = !uiState.isLoading && hasRenderableTailContent
    val trailingChatItems = sessionPendingPermissions.size +
        (if (pendingQuestion != null) 1 else 0) +
        (if (showFormsLoadingCard) 1 else 0) +
        (if (showFormsErrorCard) 1 else 0) +
        pendingV2Forms.forms.size
    val tailItemIndex = chatListTailItemIndex(
        olderItemCount = olderMessagesItemOffset,
        messageBlockCount = messageBlocks.size,
        trailingItemCount = trailingChatItems,
    )
    var previouslyPendingPermissionCallIds by remember(uiState.session?.id) {
        mutableStateOf(emptySet<String>())
    }

    // Scroll on new messages, new parts, or streaming text/reasoning growth.
    LaunchedEffect(messageCount, tailContentVersion, isBusy, pendingQuestionId, pendingFormVersion) {
        if (scrollRestorationState.onTailContentChanged(
                messages.isNotEmpty() || pendingQuestionId != null || hasRenderableFormContent,
            )
        ) {
            listState.scrollChatToBottom()
        }
    }

    // While the composer is focused and the user is already following the tail, keep the latest
    // content visible as the IME opens or resizes. This never forces a scrolled-away viewport back
    // to the tail: it only pins when shouldFollowTail is already true, and scrolling away mid-typing
    // clears that flag so later viewport changes do not snap. The LazyColumn's actual viewport
    // height is observed (not the IME inset), so the effect reacts to real layout changes without
    // recomposing ChatScreen per animation pixel. The initial emission is ignored so merely
    // focusing the composer cannot scroll; only a real viewport-height transition pins the tail.
    LaunchedEffect(listState, composerFocused, scrollRestorationState.shouldFollowTail, hasRenderableTail) {
        if (!scrollRestorationState.shouldPinTailForIme(composerFocused, hasRenderableTail)) {
            return@LaunchedEffect
        }
        snapshotFlow {
            val info = listState.layoutInfo
            info.viewportEndOffset - info.viewportStartOffset
        }
            .drop(1)
            .collect {
                listState.scrollChatToBottom()
            }
    }

    // Permissions can arrive for a tool rendered far above the current viewport without changing
    // the message tail. Treat a newly pending call as explicit attention and reveal the approval UI.
    LaunchedEffect(pendingPermissionVersion) {
        val newPendingCallIds = pendingPermissionCallIds - previouslyPendingPermissionCallIds
        val hasNewPermission = hasNewPendingPermission(
            previous = previouslyPendingPermissionCallIds,
            current = pendingPermissionCallIds,
        )
        previouslyPendingPermissionCallIds = pendingPermissionCallIds.toSet()
        if (hasNewPermission) {
            val blockIndex = pendingPermissionBlockIndex(messageBlocks, newPendingCallIds)
            if (blockIndex != null) {
                // Keep streaming tail updates from immediately pulling the viewport away again.
                scrollRestorationState.shouldFollowTail = false
                listState.scrollToItem(blockIndex + olderMessagesItemOffset)
            } else {
                scrollRestorationState.onJumpToBottom()
                listState.scrollChatToBottom()
            }
        }
    }

    // Keep the active hit in range when matches change, and scroll it into view.
    LaunchedEffect(searchMatches.size) {
        if (scrollRestorationState.currentMatchIndex >= searchMatches.size) {
            scrollRestorationState.currentMatchIndex = 0
        }
    }
    LaunchedEffect(scrollRestorationState.currentMatchIndex, searchMatches) {
        searchMatches.getOrNull(scrollRestorationState.currentMatchIndex)?.let { match ->
            scrollRestorationState.shouldFollowTail = false
            listState.scrollToItem(match.blockIndex)
        }
    }

    // The loading screen hides the list until its initial scroll position is resolved. Requesting
    // the tail position before the LazyColumn is first measured avoids rendering the oldest loaded
    // message and then jumping to the tail.
    LaunchedEffect(
        uiState.session?.id,
        uiState.isLoading,
        messageCount,
        pendingQuestionId,
        pendingFormVersion,
        tailItemIndex,
        sessionPendingPermissions.size,
    ) {
        when (scrollRestorationState.onContentReady(hasRenderableTail)) {
            InitialTailDecision.ScrollToTail -> {
                if (tailItemIndex >= 0) {
                    listState.requestScrollToItem(tailItemIndex, Int.MAX_VALUE)
                }
                initialListPositioned = true
            }
            InitialTailDecision.KeepRestoredPosition -> initialListPositioned = true
            InitialTailDecision.NoContent -> Unit
        }
    }

    Scaffold(
        topBar = {
            if (voiceModeState.active) {
                VoiceModeHeader(
                    state = voiceModeState,
                    chatTitle = uiState.session?.title?.ifBlank { "Untitled session" } ?: "Chat",
                    onStop = {
                        voiceMode.stop()
                        viewModel.releaseVoiceSideChatAsync()
                    },
                )
            } else {
                ChatTopBar(
                // v2 sessions start without a title; match Home's fallback instead of rendering an empty header.
                title = uiState.session?.title?.ifBlank { "Untitled session" } ?: "Chat",
                connectionState = connectionState,
                serverName = serverName,
                onBack = onNavigateBack,
                onTerminal = onOpenTerminal,
                onFiles = onOpenFiles,
                onSearch = {
                    scrollRestorationState.showSearch = true
                    scrollRestorationState.currentMatchIndex = 0
                },
                onCommands = {
                    viewModel.refreshCommandsIfNeeded(force = true)
                    showCommandPalette = true
                },
                onViewChanges = {
                    uiState.session?.id?.let { onViewSessionDiff?.invoke(it) }
                },
                isBusy = uiState.isBusy,
                onMoveToBackground = onNavigateBack,
                runningScriptCount = runningScripts.size,
                onRunningScripts = { showRunningScripts = true },
                supportsAgentMessaging = viewModel.supportsAgentMessaging,
                onMessageAgent = {
                    viewModel.agentMessagingManager.open()
                    showAgentMessaging = true
                },
                onVoiceMode = startVoiceMode,
                onCompact = viewModel::compactChat,
                branchName = branchName,
                todoCount = if (viewModel.supportsSessionTodos) {
                    uiState.todos.count { it.status == "in_progress" || it.status == "pending" }
                } else {
                    0
                },
                onTodos = {
                    viewModel.loadTodos()
                    showTodoTracker = true
                },
                onSideChats = { showSideChatPicker = true },
                )
            }
        },
        bottomBar = {
            // Sub-agent sessions are read-only — hide input bar and model selector.
            // Side chats are writable chats, not subagents.
            val isSubAgent = uiState.session?.isSubagent == true
            ChatSideChatWiring(
                isSubAgent = isSubAgent,
                sideChats = sideChats,
                mainChat = mainChat,
                openSideChatRequests = viewModel.openSideChatRequests,
                closeSideChat = viewModel::closeSideChat,
                reopenSideChat = viewModel::reopenSideChat,
                onOpenSideChat = onOpenSideChat,
                onOpenMainChat = onOpenMainChat,
                onCloseSideChatTab = onCloseSideChatTab,
                showPicker = showSideChatPicker,
                onShowPickerChange = { showSideChatPicker = it },
            ) {
                SubagentStrip(
                    subagents = subagents,
                    onOpen = { subSessionId -> onOpenSubSession?.invoke(subSessionId) },
                    onMoveToBackground = onNavigateBack,
                )
                // Hairline separating the flat composer from the chat above it.
                HorizontalDivider(
                    color = LocalOpenCodeTheme.current.border,
                    thickness = Sizing.strokeThin
                )
                uiState.runNotice?.let { notice -> RunNoticeBanner(notice) }
                BackgroundProcessStrip(
                    processes = backgroundProcesses,
                    onStop = viewModel::stopBackgroundProcess,
                )
                ModelAgentSelectorBar(
                    availableAgents = availableAgents,
                    selectedAgent = selectedAgent,
                    onAgentSelected = viewModel.modelAgentManager::selectAgent,
                    availableModels = availableModels,
                    selectedModel = selectedModel,
                    onModelSelected = viewModel.modelAgentManager::selectModel,
                    selectedReasoningEffort = selectedReasoningEffort,
                    onReasoningEffortSelected = viewModel.modelAgentManager::selectReasoningEffort,
                    favoriteModels = favoriteModels,
                    recentModels = recentModels,
                    onToggleFavorite = viewModel.modelAgentManager::toggleFavoriteModel,
                    usedContextTokens = contextUsage?.tokens,
                    contextUsageModel = contextUsage?.let {
                        ModelInput(providerID = it.providerID, modelID = it.modelID)
                    },
                    providerNames = providerNames,
                )
                if (uploadState.isActive || uploadState.failures.isNotEmpty()) {
                    val theme = LocalOpenCodeTheme.current
                    TextButton(
                        onClick = { showUploads = true },
                        modifier = Modifier.testTag("review_pending_uploads"),
                    ) {
                        Text(
                            if (uploadState.isActive) {
                                stringResource(R.string.chat_upload_active_review)
                            } else {
                                stringResource(R.string.chat_upload_attention_review)
                            },
                            color = if (uploadState.isActive) theme.accent else theme.warning,
                        )
                    }
                }
                ChatComposerQuoteWiring(
                    uiState = uiState,
                    onRemoveQuote = viewModel::removeQuote,
                ) { quoteText, quoteTruncated, onRemoveQuote, focusRequestId ->
                    CompositionLocalProvider(LocalChatMediaLoader provides viewModel.mediaLoader) {
                        ChatInputBar(
                            value = uiState.inputText,
                            valueSyncGeneration = uiState.inputSyncGeneration,
                            onValueChange = { text ->
                                viewModel.updateInput(text)
                                if (text.startsWith("/") && !text.contains(" ")) {
                                    viewModel.refreshCommandsIfNeeded()
                                }
                            },
                            onSend = {
                                val sent = viewModel.sendMessage()
                                // Sending ends dictation so the next mic press starts a fresh draft.
                                if (sent && !voiceModeState.active) voiceController.cancel()
                                sent
                            },
                            isLoading = uiState.isSending,
                            enabled = connectionState is ConnectionState.Connected,
                            isBusy = uiState.isBusy,
                            onAbort = viewModel::abortSession,
                            attachedFiles = attachedFiles,
                            workspaceDirectory = viewModel.filePickerManager.workspace.directory,
                            submissionBlocked = viewModel.filePickerManager.hasUnresolvedUploads,
                            onAttachClick = {
                                if (uploadState.isActive || uploadState.failures.isNotEmpty()) {
                                    showUploads = true
                                } else {
                                    showAttachmentSources = true
                                }
                            },
                            onRemoveAttachment = viewModel.filePickerManager::detachFile,
                            commands = uiState.commands,
                            isLoadingCommands = uiState.isLoadingCommands,
                            commandLoadError = uiState.commandLoadError,
                            onRetryCommands = { viewModel.refreshCommandsIfNeeded(force = true) },
                            onCommandSelected = { /* Command text is already updated via onValueChange */ },
                            requestFocus = requestInitialInputFocus,
                            focusRequestId = focusRequestId,
                            isActiveTab = isActiveTab,
                            onComposerFocusChanged = { composerFocused = it },
                            promptHistory = promptHistory,
                            promptHistorySessionId = uiState.session?.id,
                            enterToSend = chatSettings.enterToSend,
                            voiceState = when {
                                // Hands-free voice mode owns the streaming recognizer; the composer
                                // mic must not stop it or dump its transcript into the draft.
                                voiceModeState.active ->
                                    dev.blazelight.p4oc.ui.components.chat.VoiceButtonState.Hidden
                                voiceState.phase == dev.blazelight.p4oc.core.voice.VoicePhase.Listening ->
                                    dev.blazelight.p4oc.ui.components.chat.VoiceButtonState.Listening
                                voiceState.phase == dev.blazelight.p4oc.core.voice.VoicePhase.Preparing ->
                                    dev.blazelight.p4oc.ui.components.chat.VoiceButtonState.Preparing
                                else -> dev.blazelight.p4oc.ui.components.chat.VoiceButtonState.Idle
                            },
                            onMicClick = {
                                when (voiceState.phase) {
                                    dev.blazelight.p4oc.core.voice.VoicePhase.Listening ->
                                        voiceController.stop { viewModel.updateInput(it) }
                                    dev.blazelight.p4oc.core.voice.VoicePhase.Preparing -> Unit
                                    else -> startVoice()
                                }
                            },
                            onMicLongPress = {
                                val listening =
                                    voiceState.phase ==
                                        dev.blazelight.p4oc.core.voice.VoicePhase.Listening
                                if (listening) {
                                    voiceController.stopAndSend { text ->
                                        viewModel.updateInput(text)
                                        viewModel.sendMessage()
                                    }
                                }
                            },
                            quoteText = quoteText,
                            quoteTruncated = quoteTruncated,
                            onRemoveQuote = onRemoveQuote,
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (scrollRestorationState.showSearch) {
                ChatSearchBar(
                    query = scrollRestorationState.searchQuery,
                    onQueryChange = { scrollRestorationState.searchQuery = it },
                    matchCount = searchMatches.size,
                    currentIndex = scrollRestorationState.currentMatchIndex,
                    onPrev = {
                        if (searchMatches.isNotEmpty()) {
                            scrollRestorationState.currentMatchIndex =
                                (scrollRestorationState.currentMatchIndex - 1 + searchMatches.size) % searchMatches.size
                        }
                    },
                    onNext = {
                        if (searchMatches.isNotEmpty()) {
                            scrollRestorationState.currentMatchIndex =
                                (scrollRestorationState.currentMatchIndex + 1) % searchMatches.size
                        }
                    },
                    onClose = {
                        scrollRestorationState.showSearch = false
                        scrollRestorationState.searchQuery = ""
                    },
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
            ) {
                // Revert active banner
                uiState.session?.revert?.let {
                    val theme = LocalOpenCodeTheme.current
                    Surface(
                        color = theme.warning.copy(alpha = 0.15f),
                        shape = RectangleShape
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "\u21BA ${stringResource(R.string.revert_active_banner)}",
                                style = MaterialTheme.typography.labelMedium,
                                color = theme.warning
                            )
                            Text(
                                text = "[${stringResource(R.string.unrevert_all)}]",
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                                color = theme.accent,
                                modifier = Modifier.clickable(role = Role.Button) { viewModel.unrevertSession() }
                            )
                        }
                    }
                }

                val hasContent = hasChatContent(
                    hasMessages = messages.isNotEmpty(),
                    isBusy = uiState.isBusy,
                    hasPendingQuestion = pendingQuestion != null,
                    hasSessionPendingPermissions = sessionPendingPermissions.isNotEmpty(),
                ) || hasRenderableFormContent

                if (!hasContent && !uiState.isLoading) {
                    EmptyChatView(modifier = Modifier.align(Alignment.Center))
                } else if (initialListPositioned) {
                    CompositionLocalProvider(
                        LocalQuoteSelectionActions provides quoteSelectionActions,
                        LocalMiniAgentHighlights provides miniAgentHighlightActions,
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().testTag("message_list"),
                            contentPadding = PaddingValues(vertical = Spacing.xxs, horizontal = Spacing.xs),
                            verticalArrangement = Arrangement.spacedBy(Spacing.hairline),
                        ) {
                            if (uiState.hasOlderMessages) {
                                item(key = "load_older_messages") {
                                    TextButton(
                                        onClick = viewModel::loadOlderMessages,
                                        enabled = !uiState.isLoadingOlderMessages,
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        if (uiState.isLoadingOlderMessages) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(Sizing.iconSm),
                                                strokeWidth = Spacing.hairline,
                                            )
                                            Spacer(Modifier.width(Spacing.xs))
                                        }
                                        Text(stringResource(R.string.chat_load_older_messages))
                                    }
                                }
                            }
                            // All messages - stable keys ensure only changed items recompose
                            itemsIndexed(
                                items = messageBlocks,
                                key = { _, block ->
                                    when (block) {
                                        is MessageBlock.UserBlock -> block.message.message.id
                                        is MessageBlock.AssistantBlock -> block.messages.first().message.id
                                    }
                                }
                            ) { index, block ->
                                val isCurrentMatch = scrollRestorationState.showSearch &&
                                    scrollRestorationState.searchQuery.isNotBlank() &&
                                    searchMatches
                                        .getOrNull(scrollRestorationState.currentMatchIndex)
                                        ?.blockIndex == index
                                val highlight = if (isCurrentMatch) {
                                    Modifier.background(LocalOpenCodeTheme.current.accent.copy(alpha = 0.08f))
                                } else {
                                    Modifier
                                }
                                Box(modifier = highlight) {
                                    CompositionLocalProvider(LocalChatMediaLoader provides viewModel.mediaLoader) {
                                        MessageBlockView(
                                            block = block,
                                            onTextAnchor = { partId, offset ->
                                                if (textOffsets[partId] != offset) textOffsets[partId] = offset
                                            },
                                            onToolApprove = { viewModel.respondToPermission(it, "once") },
                                            onToolDeny = { viewModel.respondToPermission(it, "reject") },
                                            onToolAlways = { viewModel.respondToPermission(it, "always") },
                                            onOpenSubSession = onOpenSubSession,
                                            onProviderAuthRequired = onProviderAuthRequired,
                                            onCompact = viewModel::compactChat,
                                            defaultToolWidgetState = defaultToolWidgetState,
                                            pendingPermissionsByCallId = pendingPermissionsByCallId,
                                            onRevert = { messageId -> showRevertDialog = messageId },
                                            onForceSendQueued = { messageId -> viewModel.forceSendQueued(messageId) },
                                        )
                                    }
                                }
                            }

                            itemsIndexed(
                                items = sessionPendingPermissions,
                                key = { _, permission -> "pending_permission_${permission.id}" },
                            ) { _, permission ->
                                InlinePermissionPrompt(
                                    permission = permission,
                                    onAllow = { viewModel.respondToPermission(permission.id, "once") },
                                    onAlways = { viewModel.respondToPermission(permission.id, "always") },
                                    onReject = { viewModel.respondToPermission(permission.id, "reject") },
                                    modifier = Modifier.padding(vertical = Spacing.xs),
                                )
                            }
                            pendingQuestion?.let { questionRequest ->
                                item(key = "pending_question_${questionRequest.id}") {
                                    InlineQuestionCard(
                                        questionRequestId = questionRequest.id,
                                        questionData = dev.blazelight.p4oc.domain.model.QuestionData(
                                            questionRequest.questions
                                        ),
                                        onDismiss = { viewModel.dismissQuestion(questionRequest.id) },
                                        onSubmit = { answers ->
                                            viewModel.respondToQuestion(questionRequest.id, answers)
                                        },
                                        modifier = Modifier.padding(vertical = Spacing.xs)
                                    )
                                }
                            }

                            if (showFormsLoadingCard) {
                                item(key = "pending_forms_loading") {
                                    InlineV2FormStatusCard(
                                        message = stringResource(R.string.v2_form_checking_pending),
                                        isLoading = true,
                                        modifier = Modifier.padding(vertical = Spacing.xs),
                                    )
                                }
                            }
                            pendingV2Forms.error?.let { error ->
                                item(key = "pending_forms_error") {
                                    InlineV2FormStatusCard(
                                        message = error,
                                        isLoading = false,
                                        onRetry = viewModel::refreshPendingForms,
                                        modifier = Modifier.padding(vertical = Spacing.xs),
                                    )
                                }
                            }
                            itemsIndexed(
                                items = pendingV2Forms.forms,
                                key = { _, item -> "pending_v2_form_${item.id}" },
                            ) { _, item ->
                                InlineV2FormCard(
                                    form = item.form,
                                    isLoading = item.isLoading,
                                    isSubmitting = item.isSubmitting,
                                    error = item.error,
                                    onSubmit = { answer -> viewModel.respondToForm(item.id, answer) },
                                    onReject = { viewModel.rejectPendingForm(item.id) },
                                    onRetry = { viewModel.retryPendingForm(item.id) },
                                    modifier = Modifier.padding(vertical = Spacing.xs),
                                )
                            }
                        }
                    }
                }

                val activeLoadSteps = buildList {
                    addAll(uiState.loadingSteps)
                    if (isPickerLoading) add("Loading files")
                }
                val waitingForInitialPosition = hasContent && !initialListPositioned
                val overlayPresentation = chatLoadingOverlay(
                    isMessageLoading = uiState.isLoading || waitingForInitialPosition,
                    hasActiveLoadSteps = activeLoadSteps.isNotEmpty(),
                    hasContent = hasContent,
                )
                if (overlayPresentation != ChatLoadingOverlay.None) {
                    val loadingDescription = stringResource(R.string.cd_loading)
                    val modifier = when (overlayPresentation) {
                        ChatLoadingOverlay.Opaque ->
                            Modifier
                                .matchParentSize()
                                .background(LocalOpenCodeTheme.current.background)
                        ChatLoadingOverlay.Transparent ->
                            Modifier
                                .align(Alignment.Center)
                        ChatLoadingOverlay.None -> Modifier
                    }
                    TuiLoadingScreen(
                        modifier = modifier
                            .testTag("chat_loading_overlay")
                            .semantics { contentDescription = loadingDescription },
                        text = activeLoadSteps.ifEmpty { listOf("Loading session") }.joinToString("\n")
                    )
                }

                uiState.error?.let { error ->
                    TuiSnackbar(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(Spacing.md),
                        action = {
                            TextButton(onClick = viewModel::clearError, shape = RectangleShape) {
                                Text(stringResource(R.string.dismiss))
                            }
                        }
                    ) {
                        Text(error)
                    }
                }

                ChatJumpNavigationButtons(
                    showPrevious = previousAnchor != null,
                    showNext = !isAtBottom,
                    hasNewContent = scrollRestorationState.hasNewContentWhileAway,
                    onPrevious = {
                        previousAnchor?.let { anchor ->
                            coroutineScope.launch {
                                scrollRestorationState.onJumpToMessage()
                                listState.scrollToMessageAnchor(anchor, textOffsets, olderMessagesItemOffset)
                            }
                        }
                    },
                    onNext = {
                        val anchors = navigationAnchors(messageBlocks, textOffsets)
                        val firstVisibleBlockIndex = listState.firstVisibleItemIndex - olderMessagesItemOffset
                        val anchor = nextMessageAnchor(
                            anchors = anchors,
                            firstVisibleBlockIndex = firstVisibleBlockIndex,
                            firstVisibleItemScrollOffset = listState.firstVisibleItemScrollOffset,
                        )
                        if (anchor != null) {
                            coroutineScope.launch {
                                scrollRestorationState.onJumpToMessage()
                                listState.scrollToMessageAnchor(anchor, textOffsets, olderMessagesItemOffset)
                            }
                        } else {
                            coroutineScope.launch {
                                scrollRestorationState.onJumpToBottom()
                                listState.scrollChatToBottom()
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = Spacing.xl, bottom = Spacing.md)
                )
                MiniAgentHost(
                    viewModel = viewModel,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
    }

    if (showCommandPalette) {
        val resolvedCommands = rememberResolvedCommandMetadata(uiState.commands)
        CommandPalette(
            commands = resolvedCommands,
            isLoading = uiState.isLoadingCommands,
            error = uiState.commandLoadError,
            executionError = uiState.error,
            onRetry = { viewModel.refreshCommandsIfNeeded(force = true) },
            onCommandSelected = { command, args ->
                viewModel.executeCommand(command.name, args)
            },
            onDismiss = { showCommandPalette = false }
        )
    }

    if (showTodoTracker) {
        TodoTrackerSheet(
            todos = uiState.todos,
            isLoading = uiState.isLoadingTodos,
            onDismiss = { showTodoTracker = false },
            onRefresh = { viewModel.loadTodos() }
        )
    }

    if (showAttachmentSources) {
        AttachmentSourceSheet(
            onPhotos = {
                launchedAttachmentOwner = attachmentOwner
                showAttachmentSources = false
                photosLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onPhoneFiles = {
                launchedAttachmentOwner = attachmentOwner
                showAttachmentSources = false
                uploadLauncher.launch(arrayOf("*/*"))
            },
            onWorkspace = {
                showAttachmentSources = false
                viewModel.filePickerManager.loadPickerFiles()
                showFilePicker = true
            },
            onDismiss = { showAttachmentSources = false },
        )
    }
    phoneReview
        ?.takeUnless { choosingUploadFolder }
        ?.let { review ->
            val workspace = viewModel.filePickerManager.workspace
            PhoneAttachmentSheet(
                review = review,
                destination =
                    "${workspace.server.displayName}\n" +
                        "${workspace.directory.orEmpty().trimEnd('/')}/${pickerCurrentPath.trim('/')}",
                destinationError =
                    if (workspace.directory == null) {
                        stringResource(R.string.attach_review_workspace_required)
                    } else {
                        pickerError
                    },
                loadingDestination = isPickerLoading,
                onChangeFolder = {
                    choosingUploadFolder = true
                    showFilePicker = true
                },
                onRemove = viewModel.filePickerManager::removePhoneFile,
                onUpload = {
                    showUploads = true
                    viewModel.filePickerManager.confirmPhoneUpload(uploadSource)
                },
                onDismiss = viewModel.filePickerManager::cancelPhoneReview,
            )
        }

    if (showFilePicker) {
        val workspaceLabels = LocalWorkspaceLabels.current
        val pickerWorkspaceLabel = attachmentWorkspace.directory
            ?.let { directory ->
                val label = workspaceLabels.directoryLabel(attachmentWorkspace.server.endpointKey, directory)
                "${attachmentWorkspace.server.displayName} · ${label.primary}\n${label.path}"
            }
            ?: "${attachmentWorkspace.server.displayName}\n${stringResource(R.string.picker_server_workspace)}"
        FilePickerDialog(
            files =
                if (choosingUploadFolder) pickerFiles.filter { it.isDirectory } else pickerFiles,
            currentPath = pickerCurrentPath,
            workspaceLabel = pickerWorkspaceLabel,
            isLoading = isPickerLoading,
            error = pickerError,
            selectedFiles = attachedFiles,
            choosingDirectory = choosingUploadFolder,
            onNavigateTo = { path -> viewModel.filePickerManager.loadPickerFiles(path.ifBlank { "." }) },
            onNavigateUp = {
                val parent = pickerCurrentPath.substringBeforeLast("/", "")
                viewModel.filePickerManager.loadPickerFiles(parent.ifBlank { "." })
            },
            onFileSelected = { viewModel.filePickerManager.attachFile(it) },
            onFileDeselected = { viewModel.filePickerManager.detachFile(it) },
            onConfirm = {
                showFilePicker = false
                choosingUploadFolder = false
            },
            onDismiss = {
                showFilePicker = false
                choosingUploadFolder = false
            },
        )
    }

    if (showUploads && (!uploadState.isEmpty || uploadState.isActive)) {
        UploadProgressSheet(
            state = uploadState,
            onCancel = { viewModel.filePickerManager.cancelUploads() },
            // Dismissal must clear the terminal queue, not just hide the sheet: the gate above
            // re-opens on the retained state, and a remembered visibility flag is lost on the
            // next composition (tab re-entry, rotation, restore), so the summary would return.
            onDismiss = {
                viewModel.filePickerManager.dismissUploadResult()
                showUploads = false
            },
            onRetryFailed = { viewModel.filePickerManager.retryFailedUploads() },
            onRemoveFailed = {
                viewModel.filePickerManager.dismissUploadResult()
                showUploads = false
            },
            contextLabel = stringResource(R.string.upload_sheet_draft_context),
        )
    }

    LaunchedEffect(voiceModeNotice) {
        voiceModeNotice?.let { notice ->
            android.widget.Toast.makeText(context, notice, android.widget.Toast.LENGTH_LONG).show()
            voiceModeNotice = null
        }
    }

    if (showRunningScripts) {
        RunningScriptsDialog(
            scripts = runningScripts,
            onDismiss = { showRunningScripts = false },
        )
    }

    if (showAgentMessaging) {
        AgentMessageDialog(
            manager = viewModel.agentMessagingManager,
            onDismiss = { showAgentMessaging = false },
        )
    }

    showRevertDialog?.let { messageId ->
        TuiConfirmDialog(
            onDismissRequest = { showRevertDialog = null },
            onConfirm = { viewModel.revertMessage(messageId) },
            title = stringResource(R.string.revert_confirm_title),
            message = stringResource(R.string.revert_confirm_message),
            confirmText = stringResource(R.string.revert_changes),
            dismissText = stringResource(R.string.button_cancel),
            isDestructive = true
        )
    }
}

internal data class AssistantContextUsage(
    val tokens: Long,
    val providerID: String,
    val modelID: String,
)

internal fun latestAssistantContextUsage(messages: List<MessageWithParts>): AssistantContextUsage? =
    messages.asReversed().firstNotNullOfOrNull { messageWithParts ->
        val assistant = messageWithParts.message as? Message.Assistant
            ?: return@firstNotNullOfOrNull null
        val tokens = assistant.tokens.run {
            input + output + reasoning + cacheRead + cacheWrite
        }
        if (tokens <= 0L) {
            null
        } else {
            AssistantContextUsage(
                tokens = tokens,
                providerID = assistant.providerID,
                modelID = assistant.modelID,
            )
        }
    }

@Composable
@Suppress("FunctionNaming")
private fun RunNoticeBanner(message: String) {
    val theme = LocalOpenCodeTheme.current
    Surface(
        color = theme.warning.copy(alpha = 0.15f),
        shape = RectangleShape,
    ) {
        Text(
            text = "! $message",
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.sm),
            style = MaterialTheme.typography.bodySmall,
            color = theme.warning,
        )
    }
}

/**
 * Bottom composer region of [ChatScreen]: side-chat strip (main chat) or Main chat row (side-chat
 * tab) sits above the rest of the composer content. Read-only subagent sessions render nothing.
 * Extracted so Compose tests can exercise the composer gating and side-chat rows directly.
 */
@Composable
@Suppress("FunctionNaming", "LongParameterList")
internal fun ChatComposerPane(
    isSubAgent: Boolean,
    mainChat: MainChatRef?,
    sideChats: List<SideChatInfo>,
    onOpenSideChat: (String) -> Unit,
    onCloseSideChat: (String) -> Unit,
    onMoreSideChats: () -> Unit,
    onOpenMainChat: (String) -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (isSubAgent) return
    Column(
        modifier = Modifier
            .imePadding()
            .navigationBarsPadding(),
    ) {
        if (mainChat != null) {
            MainChatRow(
                mainChat = mainChat,
                onOpen = { onOpenMainChat(mainChat.sessionId) },
            )
        } else {
            SideChatStrip(
                sideChats = sideChats,
                onOpen = onOpenSideChat,
                onClose = onCloseSideChat,
                onMore = onMoreSideChats,
            )
        }
        content()
    }
}

/**
 * Side-chat wiring for [ChatScreen]: collects open requests, renders the composer pane header and
 * the Side chats picker, and routes open/close/reopen actions through the supplied adapters.
 * Extracted so Compose tests can exercise the real wiring with fakes instead of Koin/voice setup.
 */
@Composable
@Suppress("FunctionNaming", "LongParameterList", "LongMethod")
internal fun ChatSideChatWiring(
    isSubAgent: Boolean,
    sideChats: List<SideChatInfo>,
    mainChat: MainChatRef?,
    openSideChatRequests: Flow<String>,
    closeSideChat: (String) -> Unit,
    reopenSideChat: (String) -> Unit,
    onOpenSideChat: ((String) -> Unit)?,
    onOpenMainChat: ((String) -> Unit)?,
    onCloseSideChatTab: ((String) -> Unit)?,
    showPicker: Boolean,
    onShowPickerChange: (Boolean) -> Unit,
    composerContent: @Composable ColumnScope.() -> Unit,
) {
    val currentOnOpenSideChat by rememberUpdatedState(onOpenSideChat)
    LaunchedEffect(openSideChatRequests) {
        openSideChatRequests.collect { sideChatId ->
            currentOnOpenSideChat?.invoke(sideChatId)
        }
    }
    ChatComposerPane(
        isSubAgent = isSubAgent,
        mainChat = mainChat,
        sideChats = sideChats,
        onOpenSideChat = { sideChatId ->
            // Route row taps through the ViewModel so the side chat is marked open/active and the
            // single request flow below performs navigation.
            reopenSideChat(sideChatId)
        },
        onCloseSideChat = { sideChatId ->
            closeSideChat(sideChatId)
            onCloseSideChatTab?.invoke(sideChatId)
        },
        onMoreSideChats = { onShowPickerChange(true) },
        onOpenMainChat = { mainSessionId -> onOpenMainChat?.invoke(mainSessionId) },
        content = composerContent,
    )
    if (showPicker) {
        SideChatPicker(
            sideChats = sideChats,
            onSelect = { sideChatId ->
                // reopenSideChat emits on openSideChatRequests; the collector above is the single
                // path to onOpenSideChat so a pick cannot open the side chat twice.
                reopenSideChat(sideChatId)
                onShowPickerChange(false)
            },
            onDismiss = { onShowPickerChange(false) },
        )
    }
}

/**
 * Feeds the current chat's quote card and composer focus token from [ChatUiState] into the
 * composer input. Extracted so Compose tests can exercise the real state -> ChatInputBar wiring
 * without mounting the whole ChatScreen.
 */
@Composable
@Suppress("FunctionNaming")
internal fun ChatComposerQuoteWiring(
    uiState: ChatUiState,
    onRemoveQuote: () -> Unit,
    content: @Composable (
        quoteText: String,
        quoteTruncated: Boolean,
        onRemoveQuote: () -> Unit,
        focusRequestId: Long,
    ) -> Unit,
) {
    content(
        uiState.quoteText,
        uiState.quoteTruncated,
        onRemoveQuote,
        uiState.composerFocusRequestId,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("LongParameterList", "LongMethod", "FunctionNaming")
internal fun ChatTopBar(
    title: String,
    connectionState: ConnectionState,
    serverName: String,
    onBack: () -> Unit,
    onTerminal: () -> Unit,
    onFiles: () -> Unit,
    onSearch: () -> Unit,
    onCommands: () -> Unit,
    onViewChanges: () -> Unit,
    branchName: String? = null,
    todoCount: Int = 0,
    onTodos: () -> Unit = {},
    isBusy: Boolean = false,
    onMoveToBackground: () -> Unit = {},
    runningScriptCount: Int = 0,
    onRunningScripts: () -> Unit = {},
    supportsAgentMessaging: Boolean = false,
    onMessageAgent: () -> Unit = {},
    onVoiceMode: () -> Unit = {},
    onCompact: () -> Unit = {},
    onSideChats: () -> Unit = {},
) {
    val theme = LocalOpenCodeTheme.current
    var showOverflow by remember { mutableStateOf(false) }

    TuiTopBar(
        onNavigateBack = onBack,
        titleContent = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ConnectionDot(state = connectionState)
                    Spacer(Modifier.width(Spacing.xs))
                    Text(
                        text = title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                    if (runningScriptCount > 0) {
                        IconButton(
                            onClick = onRunningScripts,
                            modifier = Modifier
                                .size(Sizing.iconButtonSm)
                                .testTag("running_scripts_button")
                                .semantics {
                                    contentDescription =
                                        "Running scripts ($runningScriptCount)"
                                },
                        ) {
                            Text(
                                text = ">_",
                                color = theme.primary,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
                // Server identity and branch sit below the title so they get full width
                // instead of being squeezed/truncated in the actions row.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                ) {
                    ServerTag(
                        name = serverName,
                        modifier = Modifier.testTag("chat_server_tag"),
                    )
                    branchName?.let { branch ->
                        Text(
                            text = "${stringResource(R.string.vcs_branch_prefix)} $branch",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace
                            ),
                            color = theme.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        title = title,
        actions = {
            // Todo count — only when there are todos (TUI glyph, no rounded badge)
            if (todoCount > 0) {
                IconButton(
                    onClick = onTodos,
                    modifier = Modifier.size(Sizing.iconButtonMd)
                ) {
                    Text(
                        text = "☐$todoCount",
                        color = theme.accent,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }

            // Single overflow glyph — navigation actions collapse into menu
            Box {
                IconButton(
                    onClick = { showOverflow = true },
                    modifier = Modifier.size(Sizing.iconButtonLg).testTag("chat_overflow_button")
                ) {
                    Text(
                        text = "≡",
                        color = theme.text,
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.headlineSmall
                    )
                }
                DropdownMenu(
                    expanded = showOverflow,
                    onDismissRequest = { showOverflow = false }
                ) {
                    if (isBusy) {
                        TuiDropdownMenuItem(
                            text = "⇣ Move to background",
                            onClick = {
                                showOverflow = false
                                onMoveToBackground()
                            }
                        )
                    }
                    if (supportsAgentMessaging) {
                        TuiDropdownMenuItem(
                            text = "⇄ ${stringResource(R.string.agent_message_action)}",
                            onClick = {
                                showOverflow = false
                                onMessageAgent()
                            },
                            modifier = Modifier.testTag("chat_message_agent_action"),
                        )
                    }
                    TuiDropdownMenuItem(
                        text = stringResource(R.string.side_chats_menu),
                        onClick = {
                            showOverflow = false
                            onSideChats()
                        },
                        modifier = Modifier.testTag("chat_side_chats_action"),
                    )
                    TuiDropdownMenuItem(
                        text = "🎙 ${stringResource(R.string.voice_mode)}",
                        onClick = {
                            showOverflow = false
                            onVoiceMode()
                        }
                    )
                    TuiDropdownMenuItem(
                        text = "≡ ${stringResource(R.string.chat_compact_action)}",
                        onClick = {
                            showOverflow = false
                            onCompact()
                        }
                    )
                    TuiDropdownMenuItem(
                        text = "⌕ ${stringResource(R.string.chat_search_action)}",
                        onClick = {
                            showOverflow = false
                            onSearch()
                        }
                    )
                    TuiDropdownMenuItem(
                        text = "± ${stringResource(R.string.sessions_view_changes)}",
                        onClick = {
                            showOverflow = false
                            onViewChanges()
                        }
                    )
                    TuiDropdownMenuItem(
                        text = "/ ${stringResource(R.string.cd_commands)}",
                        onClick = {
                            showOverflow = false
                            onCommands()
                        }
                    )
                    TuiDropdownMenuItem(
                        text = ">_ ${stringResource(R.string.cd_terminal)}",
                        onClick = {
                            showOverflow = false
                            onTerminal()
                        }
                    )
                    TuiDropdownMenuItem(
                        text = "▤ ${stringResource(R.string.cd_files)}",
                        onClick = {
                            showOverflow = false
                            onFiles()
                        }
                    )
                }
            }
        }
    )
}

/**
 * Compact connection dot for the title subtitle row — just a colored text glyph.
 * No bounding box or dropdown.
 */
@Composable
private fun ConnectionDot(state: ConnectionState) {
    val presence = when (state) {
        ConnectionState.Connected -> SessionPresence.IDLE
        ConnectionState.Connecting -> SessionPresence.RETRYING
        ConnectionState.Disconnected -> SessionPresence.BACKGROUND
        is ConnectionState.Error -> SessionPresence.ERROR
    }
    SessionStatusDot(presence = presence, size = Sizing.indicatorDot)
}

@Composable
private fun EmptyChatView(modifier: Modifier = Modifier) {
    val theme = LocalOpenCodeTheme.current
    Column(
        modifier = modifier.padding(Spacing.lg),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.md)
    ) {
        Text(
            text = "◇",
            style = MaterialTheme.typography.displayMedium,
            color = theme.textMuted
        )
        Text(
            text = stringResource(R.string.chat_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = theme.text
        )
        Text(
            text = stringResource(R.string.chat_empty_description),
            style = MaterialTheme.typography.bodyMedium,
            color = theme.textMuted
        )
    }
}

private suspend fun LazyListState.scrollToMessageAnchor(
    anchor: MessageAnchor,
    partOffsets: Map<String, Int>,
    olderMessagesItemOffset: Int,
) {
    val index = anchor.blockIndex + olderMessagesItemOffset
    if (index !in 0 until layoutInfo.totalItemsCount) return
    val partId = anchor.partId
    val known = partId?.let { partOffsets[it] }
    if (partId == null) {
        scrollToItem(index)
    } else if (known != null) {
        scrollToItem(index, known)
    } else {
        scrollToItem(index)
        withFrameNanos { }
        withFrameNanos { }
        partOffsets[partId]?.takeIf { it > 0 }?.let { scrollToItem(index, it) }
    }
}

internal fun chatListTailItemIndex(
    olderItemCount: Int,
    messageBlockCount: Int,
    trailingItemCount: Int,
): Int = olderItemCount + messageBlockCount + trailingItemCount - 1

private suspend fun LazyListState.scrollChatToBottom() {
    val target = layoutInfo.totalItemsCount - 1
    if (target >= 0) scrollToItem(target, Int.MAX_VALUE)
}

internal fun List<MessageWithParts>.toPromptHistory(): List<String> {
    val prompts = mapNotNull { messageWithParts ->
        if (messageWithParts.message !is Message.User) return@mapNotNull null
        messageWithParts.parts
            .filterIsInstance<Part.Text>()
            .filter { !it.synthetic && !it.ignored }
            .joinToString(separator = "\n") { it.text }
            .takeIf(String::isNotBlank)
    }
    return prompts.asReversed().distinct().asReversed()
}

// MessageBlock, groupMessagesIntoBlocks, and MessageBlockView are now in MessageBlockUtils.kt

/** Live child sessions of the open chat: status dot, title, latest line, tap to open. */
@Suppress("FunctionNaming", "LongMethod")
@Composable
private fun SubagentStrip(
    subagents: List<dev.blazelight.p4oc.ui.screens.chat.ChatViewModel.SubagentStatus>,
    onOpen: (String) -> Unit,
    onMoveToBackground: () -> Unit,
) {
    if (subagents.isEmpty()) return
    val theme = LocalOpenCodeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.md, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        subagents.forEach { subagent ->
            val status = subagent.status
            val running = status is dev.blazelight.p4oc.domain.model.SessionStatus.Busy ||
                status is dev.blazelight.p4oc.domain.model.SessionStatus.Retry
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button) { onOpen(subagent.sessionId) }
                    .padding(vertical = Spacing.xxs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (running) "●" else "○",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (running) theme.primary else theme.textMuted,
                )
                Text(
                    text = "subagent",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = theme.secondary,
                )
                Text(
                    text = subagent.title,
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "⇣",
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.textMuted,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onMoveToBackground)
                        .semantics { contentDescription = "Move to background" }
                        .testTag("subagent_move_to_background")
                        .padding(horizontal = Spacing.xs),
                )
                Text(
                    text = "›",
                    style = MaterialTheme.typography.labelSmall,
                    color = theme.textMuted,
                )
            }
            subagent.lastLine?.let { line ->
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
}

/**
 * Popup listing the shell commands the agent is running right now. Each row shows the script and its
 * last command line; tapping expands the last 15 output lines in place.
 */
@Suppress("FunctionNaming", "LongMethod", "MagicNumber")
@Composable
private fun RunningScriptsDialog(
    scripts: List<dev.blazelight.p4oc.ui.screens.chat.ChatViewModel.RunningScript>,
    onDismiss: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    var expandedCallId by remember { mutableStateOf<String?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(theme.backgroundPanel)
                .border(Sizing.strokeMd, theme.border, RectangleShape)
                .padding(Spacing.md)
                .testTag("running_scripts_dialog"),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Running scripts · ${scripts.size}",
                    style = MaterialTheme.typography.titleSmall,
                    color = theme.text,
                )
                Text(
                    text = "✕",
                    style = MaterialTheme.typography.bodyMedium,
                    color = theme.textMuted,
                    modifier = Modifier
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "Close" }
                        .testTag("running_scripts_close")
                        .padding(Spacing.xs),
                )
            }
            if (scripts.isEmpty()) {
                Text(
                    text = "No scripts are running.",
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.textMuted,
                )
            }
            scripts.forEach { script ->
                val expanded = expandedCallId == script.callId
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) {
                            expandedCallId = if (expanded) null else script.callId
                        }
                        .padding(vertical = Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (expanded) "▾" else "▸",
                            style = MaterialTheme.typography.labelSmall,
                            color = theme.textMuted,
                        )
                        Text(
                            text = script.command.lineSequence().firstOrNull()?.trim()?.take(80)
                                ?: "bash",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = theme.text,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = script.lastLine ?: script.command.lineSequence().last().trim(),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = theme.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = Spacing.md),
                    )
                    if (expanded) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = Sizing.embeddedScrollMaxHeight)
                                .background(theme.backgroundElement)
                                .padding(Spacing.sm),
                        ) {
                            val tail = script.output.lineSequence().filter { it.isNotBlank() }
                                .toList()
                                .takeLast(RUNNING_SCRIPT_TAIL_LINES)
                            Text(
                                text = if (tail.isEmpty()) "(no output yet)" else tail.joinToString("\n"),
                                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                color = theme.textMuted,
                                modifier = Modifier.verticalScroll(rememberScrollState()),
                            )
                        }
                    }
                }
                HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
            }
        }
    }
}

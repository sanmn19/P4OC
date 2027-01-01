package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.core.datastore.SessionComposerSelection
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.datastore.sideChatStateKey
import dev.blazelight.p4oc.core.log.AppLog
import dev.blazelight.p4oc.core.network.ApiResult
import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.ModelInput
import dev.blazelight.p4oc.data.remote.dto.PartInputDto
import dev.blazelight.p4oc.data.remote.dto.SendMessageRequest
import dev.blazelight.p4oc.data.remote.dto.SessionDto
import dev.blazelight.p4oc.data.remote.dto.SessionModelDto
import dev.blazelight.p4oc.data.remote.mapper.SessionMapper
import dev.blazelight.p4oc.data.session.RepoState
import dev.blazelight.p4oc.data.session.SessionRepositoryImpl
import dev.blazelight.p4oc.data.session.Snapshot
import dev.blazelight.p4oc.data.sidechat.SideChatState
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.domain.model.Session
import dev.blazelight.p4oc.domain.model.SessionStatus
import dev.blazelight.p4oc.domain.session.SessionId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.concurrent.ConcurrentHashMap

data class SideChatSelection(
    val agent: String?,
    val model: ModelInput?,
    val variant: String?,
)

data class SideChatInfo(
    val sessionId: String,
    val mainSessionId: String,
    val title: String,
    val updatedAt: Long,
    val status: SessionStatus?,
    val lastLine: String?,
    val isOpen: Boolean,
    val isActive: Boolean = false,
)

data class SideChatTarget(
    val sessionId: String,
    val mainSessionId: String,
    val created: Boolean,
)

data class MainChatRef(
    val sessionId: String,
    val title: String,
    val updatedAt: Long,
)

/**
 * Owns creation, reuse, sending and title inference for side chats anchored to the current chat.
 *
 * Side chats are child sessions marked with `metadata.sidechat = true`. Messages stay in
 * [SessionRepositoryImpl]; this manager only projects their latest assistant line into
 * [sideChats] and never keeps a second message buffer.
 */
@Suppress("LongParameterList", "TooGenericExceptionCaught", "ReturnCount", "TooManyFunctions")
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SideChatManager(
    private val workspaceClient: WorkspaceClient,
    private val sessionRepository: SessionRepositoryImpl,
    private val settingsDataStore: SettingsDataStore,
    private val sideChatState: SideChatState,
    private val scope: CoroutineScope,
    private val sessionId: String,
    private val currentSelection: () -> SideChatSelection?,
) {
    private val endpointKey: String = workspaceClient.workspace.server.endpointKey
    private val knownSessions = ConcurrentHashMap<String, Session>()
    private val titleRequested = ConcurrentHashMap.newKeySet<String>()
    private val creationMutex = Mutex()
    private val _mainRoot = MutableStateFlow<Session?>(null)
    private var sideChatLoadJob: Job? = null

    init {
        scope.launch {
            var previousHydrating = false
            var loadedMainId: String? = null
            sessionRepository.state.collect { repoState ->
                val snapshot = repoState.snapshot
                _mainRoot.value = resolveMainRoot(snapshot)
                val hydrating = repoState is RepoState.Hydrating
                val hydrationFinished = previousHydrating && !hydrating
                previousHydrating = hydrating
                val mainId = _mainRoot.value?.id
                if (mainId != null && !hydrating) {
                    if (mainId != loadedMainId || hydrationFinished) {
                        loadedMainId = mainId
                        sideChatLoadJob?.cancel()
                        sideChatLoadJob = scope.launch { loadServerSideChats(mainId) }
                    }
                }
            }
        }
    }

    private suspend fun loadServerSideChats(mainId: String) {
        val children = try {
            sessionRepository.loadSideChats(mainId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed to load side chats (${e::class.simpleName})")
            return
        }
        children.forEach { child ->
            knownSessions[child.id.value] = child.session
            sideChatState.register(endpointKey, child.id.value, mainId)
        }
    }

    val mainChat: StateFlow<MainChatRef?> = _mainRoot
        .map { root ->
            root?.takeIf { it.id != sessionId }?.let { main ->
                MainChatRef(
                    sessionId = main.id,
                    title = main.title.ifBlank { MAIN_CHAT_FALLBACK_TITLE },
                    updatedAt = main.updatedAt,
                )
            }
        }
        .stateIn(scope, SharingStarted.Eagerly, null)

    private data class SideChatsInput(
        val snapshot: Snapshot,
        val hidden: Set<String>,
        val active: Map<String, String>,
        val mainId: String?,
    )

    val sideChats: StateFlow<List<SideChatInfo>> = combine(
        sessionRepository.state,
        sideChatState.hidden,
        sideChatState.active,
        _mainRoot,
    ) { repoState, hidden, active, root ->
        SideChatsInput(repoState.snapshot, hidden, active, root?.id)
    }.flatMapLatest { input ->
        if (input.mainId == null) {
            flowOf(emptyList())
        } else {
            sideChatInfos(input.snapshot, input.hidden, input.active, input.mainId)
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private fun sideChatInfos(
        snapshot: Snapshot,
        hidden: Set<String>,
        active: Map<String, String>,
        mainId: String,
    ): Flow<List<SideChatInfo>> {
        val children = snapshot.sessions.values
            .map { it.session }
            .filter { it.parentID == mainId && it.isVisibleSideChat() }
            .sortedByDescending { it.updatedAt }
        if (children.isEmpty()) return flowOf(emptyList())
        val activeId = active[sideChatStateKey(endpointKey, mainId)]
        val messageFlows = children.map { child -> sessionRepository.messages(SessionId(child.id)) }
        return combine(messageFlows) { lists ->
            children.mapIndexed { index, child ->
                SideChatInfo(
                    sessionId = child.id,
                    mainSessionId = mainId,
                    title = child.title.ifBlank { SIDE_CHAT_FALLBACK_TITLE },
                    updatedAt = child.updatedAt,
                    status = snapshot.statuses[child.id],
                    lastLine = lastAssistantLine(lists[index]),
                    isOpen = sideChatStateKey(endpointKey, child.id) !in hidden,
                    isActive = child.id == activeId,
                )
            }
        }
    }

    fun registerLoadedSession(session: Session) {
        knownSessions[session.id] = session
        if (!session.isVisibleSideChat()) return
        val parentId = session.parentID ?: return
        val mainId = rootIdFor(parentId)
        sideChatState.register(endpointKey, session.id, mainId)
        sideChatState.open(endpointKey, session.id)
        sideChatState.markActive(endpointKey, mainId, session.id)
        if (session.id == sessionId) {
            scope.launch {
                _mainRoot.value = resolveMainRoot(sessionRepository.state.value.snapshot)
            }
        }
    }

    suspend fun openOrCreateSideChat(
        quote: String? = null,
        quoteTruncated: Boolean = false,
    ): Result<SideChatTarget> =
        creationMutex.withLock {
            try {
                Result.success(openOrCreateLocked(quote, quoteTruncated))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Failed to open side chat (${e::class.simpleName})")
                Result.failure(e)
            }
        }

    private suspend fun openOrCreateLocked(quote: String?, quoteTruncated: Boolean): SideChatTarget {
        val snapshot = sessionRepository.state.value.snapshot
        val current = snapshot.sessions[sessionId]?.session
            ?: knownSessions[sessionId]
            ?: fetchSession(sessionId)
            ?: error("Current chat is not loaded")
        val main = resolveMainRoot(snapshot)
            ?: error("Could not resolve the main chat")
        _mainRoot.value = main
        val isCurrentSideChat = current.id != main.id &&
            (current.isVisibleSideChat() || sideChatState.isSideChat(endpointKey, current.id))
        if (isCurrentSideChat) {
            sideChatState.register(endpointKey, current.id, main.id)
            sideChatState.open(endpointKey, current.id)
            quote?.let { sideChatState.putPendingQuote(endpointKey, current.id, it, quoteTruncated) }
            sideChatState.markActive(endpointKey, main.id, current.id)
            return SideChatTarget(sessionId = current.id, mainSessionId = main.id, created = false)
        }
        val candidates = snapshot.sessions.values
            .map { it.session }
            .filter { it.parentID == main.id && it.isVisibleSideChat() }
        val activeId = sideChatState.activeFor(endpointKey, main.id)
        val activeTarget = candidates.firstOrNull {
            it.id == activeId && !sideChatState.isHidden(endpointKey, it.id)
        }
        val selected = activeTarget ?: candidates
            .filterNot { sideChatState.isHidden(endpointKey, it.id) }
            .maxByOrNull { it.updatedAt }
        if (selected != null) {
            quote?.let { sideChatState.putPendingQuote(endpointKey, selected.id, it, quoteTruncated) }
            sideChatState.markActive(endpointKey, main.id, selected.id)
            return SideChatTarget(sessionId = selected.id, mainSessionId = main.id, created = false)
        }
        return createSideChat(main, quote, quoteTruncated)
    }

    private suspend fun createSideChat(
        main: Session,
        quote: String?,
        quoteTruncated: Boolean,
    ): SideChatTarget {
        val parentDto = fetchSessionDto(main.id)
        val selection = effectiveSelection(currentSelection(), parentDto)
        val metadata = JsonObject(
            parentDto?.metadata.orEmpty() + (SIDECHAT_METADATA_KEY to JsonPrimitive(true)),
        )
        val modelDto = selection.model?.let { model ->
            SessionModelDto(
                id = model.modelID,
                providerID = model.providerID,
                variant = selection.variant,
            )
        }
        val created = sessionRepository.createSession(
            CreateSessionRequest(
                parentID = main.id,
                title = null,
                metadata = metadata,
                agent = selection.agent,
                model = modelDto,
            ),
        )
        val newId = created.id.value
        knownSessions[newId] = created.session
        persistSelectionForNewSession(newId, selection)
        sideChatState.register(endpointKey, newId, main.id)
        sideChatState.open(endpointKey, newId)
        quote?.let { sideChatState.putPendingQuote(endpointKey, newId, it, quoteTruncated) }
        sideChatState.markActive(endpointKey, main.id, newId)
        return SideChatTarget(sessionId = newId, mainSessionId = main.id, created = true)
    }

    private fun effectiveSelection(selection: SideChatSelection?, parentDto: SessionDto?): SideChatSelection {
        val selectedModel = selection?.model
        if (selectedModel != null) {
            return SideChatSelection(
                agent = selection.agent ?: parentDto?.agent,
                model = selectedModel,
                variant = selection.variant,
            )
        }
        val parentModel = parentDto?.model
        return SideChatSelection(
            agent = selection?.agent ?: parentDto?.agent,
            model = parentModel?.let { ModelInput(providerID = it.providerID, modelID = it.id) },
            variant = parentModel?.variant,
        )
    }

    private suspend fun persistSelectionForNewSession(targetSessionId: String, selection: SideChatSelection) {
        selection.agent?.let { agent ->
            try {
                settingsDataStore.setSelectedAgentForSession(targetSessionId, agent)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Failed to persist side chat agent (${e::class.simpleName})")
            }
        }
        selection.model?.let { model ->
            try {
                settingsDataStore.setComposerSelectionForSession(
                    workspaceClient.workspace,
                    targetSessionId,
                    SessionComposerSelection(
                        model = model,
                        variant = selection.variant,
                        pendingServerSync = false,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Failed to persist side chat selection (${e::class.simpleName})")
            }
        }
    }

    suspend fun sendToSideChat(sideChatId: String, text: String): Result<Unit> = try {
        val selection = resolveSendSelection(sideChatId)
        val request = SendMessageRequest(
            parts = listOf(PartInputDto(type = "text", text = text)),
            agent = selection.agent,
            model = selection.model,
            variant = selection.variant,
        )
        when (val result = sessionRepository.sendMessageAsync(SessionId(sideChatId), request).await().toApiResult()) {
            is ApiResult.Success -> {
                mainIdForSideChat(sideChatId)?.let { mainId ->
                    sideChatState.markActive(endpointKey, mainId, sideChatId)
                }
                requestTitleAfterFirstMessage(sideChatId)
                Result.success(Unit)
            }
            is ApiResult.Error -> Result.failure(result.throwable ?: IllegalStateException(result.message))
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "Failed to send side chat message (${e::class.simpleName})")
        Result.failure(e)
    }

    private suspend fun resolveSendSelection(sideChatId: String): SideChatSelection {
        val savedComposer = readComposerSelection(sideChatId)
        val savedAgent = readSelectedAgent(sideChatId)
        var agent = savedAgent
        var model = savedComposer?.model
        var variant = savedComposer?.variant
        if (model == null || agent == null) {
            val dto = fetchSessionDto(sideChatId)
            if (agent == null) agent = dto?.agent
            if (model == null) {
                model = dto?.model?.let { ModelInput(providerID = it.providerID, modelID = it.id) }
                variant = dto?.model?.variant
            }
        }
        return SideChatSelection(agent = agent, model = model, variant = variant)
    }

    private suspend fun readComposerSelection(sideChatId: String): SessionComposerSelection? = try {
        settingsDataStore.getComposerSelectionForSession(workspaceClient.workspace, sideChatId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "Failed to read side chat selection (${e::class.simpleName})")
        null
    }

    private suspend fun readSelectedAgent(sideChatId: String): String? = try {
        settingsDataStore.getSelectedAgentForSession(sideChatId)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "Failed to read side chat agent (${e::class.simpleName})")
        null
    }

    fun requestTitleAfterFirstMessage(sideChatId: String) {
        if (isCustomTitle(titleFor(sideChatId))) return
        if (!titleRequested.add(sideChatId)) return
        scope.launch {
            try {
                if (!awaitFirstMessage(sideChatId)) {
                    titleRequested.remove(sideChatId)
                    return@launch
                }
                if (isCustomTitle(titleFor(sideChatId))) return@launch
                sessionRepository.renameSession(SessionId(sideChatId), "")
            } catch (e: CancellationException) {
                titleRequested.remove(sideChatId)
                throw e
            } catch (e: Exception) {
                titleRequested.remove(sideChatId)
                AppLog.w(TAG, "Side chat title request failed (${e::class.simpleName})")
            }
        }
    }

    private suspend fun awaitFirstMessage(sideChatId: String): Boolean {
        repeat(TITLE_MESSAGE_POLL_ATTEMPTS) { attempt ->
            val messages = try {
                workspaceClient.getMessages(sideChatId, limit = 1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AppLog.w(TAG, "Side chat message poll failed (${e::class.simpleName})")
                null
            }
            if (!messages.isNullOrEmpty()) return true
            if (attempt < TITLE_MESSAGE_POLL_ATTEMPTS - 1) {
                delay(TITLE_MESSAGE_POLL_DELAY_MS)
            }
        }
        return false
    }

    private fun titleFor(sideChatId: String): String? =
        sessionRepository.state.value.snapshot.sessions[sideChatId]?.session?.title
            ?: knownSessions[sideChatId]?.title

    private fun isCustomTitle(title: String?): Boolean =
        title != null && title.isNotBlank() && title != SIDE_CHAT_FALLBACK_TITLE

    fun closeSideChat(sideChatId: String) {
        sideChatState.hide(endpointKey, sideChatId)
    }

    fun markSideChatOpen(sideChatId: String) {
        sideChatState.open(endpointKey, sideChatId)
        mainIdForSideChat(sideChatId)?.let { mainId ->
            sideChatState.markActive(endpointKey, mainId, sideChatId)
        }
    }

    private fun mainIdForSideChat(sideChatId: String): String? {
        sideChatState.mainIdFor(endpointKey, sideChatId)?.let { return it }
        val snapshot = sessionRepository.state.value.snapshot
        val session = snapshot.sessions[sideChatId]?.session ?: knownSessions[sideChatId]
        val parentId = session?.parentID
        if (parentId != null) return rootIdFor(parentId)
        return _mainRoot.value?.takeIf { it.id != sessionId }?.id ?: _mainRoot.value?.id
    }

    private suspend fun resolveMainRoot(snapshot: Snapshot): Session? {
        var current = snapshot.sessions[sessionId]?.session
            ?: knownSessions[sessionId]
            ?: fetchSession(sessionId)
            ?: return null
        val visited = HashSet<String>()
        var hops = 0
        while (true) {
            val parentId = current.parentID ?: return current
            if (!visited.add(current.id) || hops >= MAX_PARENT_HOPS) return null
            val parent = snapshot.sessions[parentId]?.session
                ?: knownSessions[parentId]
                ?: fetchSession(parentId)
                ?: return null
            current = parent
            hops++
        }
    }

    private suspend fun fetchSession(id: String): Session? {
        val dto = fetchSessionDto(id) ?: return null
        return SessionMapper.mapToDomain(dto).also { knownSessions[id] = it }
    }

    private suspend fun fetchSessionDto(id: String): SessionDto? = try {
        workspaceClient.getSession(id)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.w(TAG, "Failed to fetch session (${e::class.simpleName})")
        null
    }

    private fun rootIdFor(id: String): String {
        val snapshot = sessionRepository.state.value.snapshot
        var current = snapshot.sessions[id]?.session ?: knownSessions[id] ?: return id
        val visited = HashSet<String>()
        var hops = 0
        while (current.parentID != null && hops < MAX_PARENT_HOPS && visited.add(current.id)) {
            val parentId = current.parentID
            current = snapshot.sessions[parentId]?.session ?: knownSessions[parentId] ?: return parentId
            hops++
        }
        return current.id
    }

    private fun lastAssistantLine(messages: List<MessageWithParts>): String? = messages
        .asReversed()
        .firstOrNull { it.message is Message.Assistant }
        ?.parts
        ?.filterIsInstance<Part.Text>()
        ?.filter { !it.synthetic && !it.ignored }
        ?.joinToString(" ") { it.text }
        ?.replace(WHITESPACE_REGEX, " ")
        ?.trim()
        ?.takeIf(String::isNotBlank)

    private fun <T> Result<T>.toApiResult(): ApiResult<T> = fold(
        onSuccess = { ApiResult.Success(it) },
        onFailure = { ApiResult.Error(message = it.message ?: "Unknown error", throwable = it) },
    )

    private companion object {
        const val TAG = "SideChatManager"
        const val SIDECHAT_METADATA_KEY = "sidechat"
        const val SIDE_CHAT_FALLBACK_TITLE = "Side chat"
        const val MAIN_CHAT_FALLBACK_TITLE = "Main chat"
        const val MAX_PARENT_HOPS = 8
        const val TITLE_MESSAGE_POLL_ATTEMPTS = 5
        const val TITLE_MESSAGE_POLL_DELAY_MS = 200L
        val WHITESPACE_REGEX = Regex("\\s+")
    }
}

private fun Session.isVisibleSideChat(): Boolean = isSidechat && !isAskThread

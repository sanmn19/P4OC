package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.core.datastore.SessionComposerSelection
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.datastore.sideChatStateKey
import dev.blazelight.p4oc.core.datastore.updatedHiddenSideChats
import dev.blazelight.p4oc.core.log.AppLog
import dev.blazelight.p4oc.core.network.ConnectionState
import dev.blazelight.p4oc.core.network.OpenCodeApi
import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.MessageInfoDto
import dev.blazelight.p4oc.data.remote.dto.MessageTimeDto
import dev.blazelight.p4oc.data.remote.dto.MessageWrapperDto
import dev.blazelight.p4oc.data.remote.dto.ModelInput
import dev.blazelight.p4oc.data.remote.dto.ModelRefDto
import dev.blazelight.p4oc.data.remote.dto.PartDto
import dev.blazelight.p4oc.data.remote.dto.PartInputDto
import dev.blazelight.p4oc.data.remote.dto.SendMessageRequest
import dev.blazelight.p4oc.data.remote.dto.SessionDto
import dev.blazelight.p4oc.data.remote.dto.SessionModelDto
import dev.blazelight.p4oc.data.remote.dto.SessionStatusDto
import dev.blazelight.p4oc.data.remote.dto.TimeDto
import dev.blazelight.p4oc.data.remote.dto.UpdateSessionRequest
import dev.blazelight.p4oc.data.remote.mapper.MessageMapper
import dev.blazelight.p4oc.data.server.ActiveServerApiProvider
import dev.blazelight.p4oc.data.session.SessionRepositoryImpl
import dev.blazelight.p4oc.data.sidechat.SideChatState
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.OpenCodeEvent
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.domain.model.Session
import dev.blazelight.p4oc.domain.model.SessionStatus
import dev.blazelight.p4oc.domain.model.TokenUsage
import dev.blazelight.p4oc.domain.server.ServerGeneration
import dev.blazelight.p4oc.domain.server.ServerRef
import dev.blazelight.p4oc.domain.workspace.Workspace
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass", "TooManyFunctions")
class SideChatManagerTest {
    private val workspace = Workspace(ServerRef.fromEndpointKey("http://test.local"), "/workspace")
    private val endpoint = workspace.server.endpointKey
    private val api: OpenCodeApi = mockk()
    private val workspaceClient = WorkspaceClient(
        workspace = workspace,
        generation = ServerGeneration(1L),
        apiProvider = ActiveServerApiProvider { _, _ -> api },
        connectionState = MutableStateFlow(ConnectionState.Disconnected),
    )
    private val settingsDataStore: SettingsDataStore = mockk(relaxed = true)
    private val persistedHidden = MutableStateFlow<Set<String>>(emptySet())
    private val composerSelections = mutableMapOf<String, SessionComposerSelection>()
    private val agentSelections = mutableMapOf<String, String>()
    private val createdScopes = mutableListOf<CoroutineScope>()

    @Before
    fun setUp() {
        mockkObject(AppLog)
        every { AppLog.d(any(), any<String>()) } returns Unit
        every { AppLog.w(any(), any<String>()) } returns Unit
        every { AppLog.e(any(), any<String>()) } returns Unit
        every { settingsDataStore.hiddenSideChats } returns persistedHidden
        coEvery { settingsDataStore.setSideChatHidden(any(), any(), any()) } answers {
            val key = sideChatStateKey(firstArg(), secondArg())
            persistedHidden.value = updatedHiddenSideChats(persistedHidden.value, key, thirdArg())
        }
        coEvery { settingsDataStore.getComposerSelectionForSession(any(), any()) } answers {
            composerSelections[secondArg()]
        }
        coEvery { settingsDataStore.setComposerSelectionForSession(any(), any(), any()) } answers {
            composerSelections[secondArg()] = thirdArg()
        }
        coEvery { settingsDataStore.getSelectedAgentForSession(any()) } answers {
            agentSelections[firstArg()]
        }
        coEvery { settingsDataStore.setSelectedAgentForSession(any(), any()) } answers {
            agentSelections[firstArg()] = secondArg()
        }
        coEvery { api.getMessages(any(), any(), any(), any(), any()) } returns emptyList()
        coEvery { api.getSessionChildren(any(), any(), any()) } returns emptyList()
    }

    @After
    fun tearDown() {
        createdScopes.forEach { it.cancel() }
        createdScopes.clear()
        unmockkObject(AppLog)
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private fun metadata(sidechat: Boolean = false, origin: String? = null): JsonObject = JsonObject(
        buildMap {
            if (origin != null) put("origin", JsonPrimitive(origin))
            if (sidechat) put("sidechat", JsonPrimitive(true))
        },
    )

    @Suppress("LongParameterList")
    private fun sessionDto(
        id: String,
        title: String = id,
        parentID: String? = null,
        updatedAt: Long = 1L,
        metadata: JsonObject? = null,
        agent: String? = null,
        model: SessionModelDto? = null,
    ): SessionDto = SessionDto(
        id = id,
        projectID = "project-1",
        directory = "/workspace",
        parentID = parentID,
        title = title,
        version = "1",
        time = TimeDto(created = 1L, updated = updatedAt),
        metadata = metadata,
        agent = agent,
        model = model,
    )

    private fun mainDto(
        id: String = MAIN_ID,
        title: String = "Main chat",
        updatedAt: Long = 10L,
        metadata: JsonObject? = metadata(origin = "mobile"),
    ): SessionDto = sessionDto(id = id, title = title, updatedAt = updatedAt, metadata = metadata)

    private fun sideChatDto(
        id: String,
        parentID: String = MAIN_ID,
        title: String = "Side chat",
        updatedAt: Long = 100L,
        metadata: JsonObject = metadata(sidechat = true),
    ): SessionDto = sessionDto(
        id = id,
        title = title,
        parentID = parentID,
        updatedAt = updatedAt,
        metadata = metadata,
    )

    private fun messageWrapper(
        id: String,
        sessionId: String,
        text: String = "reply",
        role: String = "assistant",
    ): MessageWrapperDto = MessageWrapperDto(
        info = MessageInfoDto(
            id = id,
            sessionID = sessionId,
            time = MessageTimeDto(created = 1L),
            role = role,
            model = ModelRefDto(providerID = "p", modelID = "m"),
            agent = "build",
        ),
        parts = listOf(
            PartDto(
                id = "part-$id",
                sessionID = sessionId,
                messageID = id,
                type = "text",
                text = text,
            ),
        ),
    )

    private suspend fun TestScope.newRepository(
        sessions: List<SessionDto>,
        statuses: Map<String, SessionStatusDto> = emptyMap(),
    ): SessionRepositoryImpl {
        coEvery { api.listProjects(null, null) } returns emptyList()
        coEvery { api.listSessions(any(), any(), any(), any(), any(), any(), any(), any()) } returns sessions
        coEvery { api.getSessionStatuses(any(), any()) } returns statuses
        val repository = SessionRepositoryImpl(
            workspaceClient,
            messageMapper = MessageMapper(),
            dispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        repository.refresh()
        return repository
    }

    private fun TestScope.newSideChatState(): SideChatState = SideChatState(
        settingsDataStore,
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
    )

    private fun TestScope.newManager(
        repository: SessionRepositoryImpl,
        state: SideChatState,
        currentSessionId: String = MAIN_ID,
        selection: () -> SideChatSelection? = { null },
    ): SideChatManager {
        val managerScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler))
            .also { createdScopes += it }
        return SideChatManager(
            workspaceClient = workspaceClient,
            sessionRepository = repository,
            settingsDataStore = settingsDataStore,
            sideChatState = state,
            scope = managerScope,
            sessionId = currentSessionId,
            currentSelection = selection,
        )
    }

    private fun addAssistantMessage(
        repository: SessionRepositoryImpl,
        sessionId: String,
        messageId: String,
        text: String,
        createdAt: Long = 2L,
    ) {
        repository.acceptEvent(
            OpenCodeEvent.MessageUpdated(
                Message.Assistant(
                    id = messageId,
                    sessionID = sessionId,
                    createdAt = createdAt,
                    parentID = "parent-$messageId",
                    providerID = "p",
                    modelID = "m",
                    mode = "build",
                    agent = "build",
                    cost = 0.0,
                    tokens = TokenUsage(0L, 0L),
                ),
            ),
        )
        repository.acceptEvent(
            OpenCodeEvent.MessagePartUpdated(
                Part.Text(
                    id = "part-$messageId",
                    sessionID = sessionId,
                    messageID = messageId,
                    text = text,
                ),
                delta = null,
            ),
        )
    }

    // ── sideChats flow ──────────────────────────────────────────────────────

    @Test
    fun `sideChats loads existing server side chats and preserves persisted hidden state`() = runTest {
        val repository = newRepository(sessions = listOf(mainDto(id = MAIN_ID)))
        coEvery { api.getSessionChildren(MAIN_ID, "/workspace", null) } returns listOf(
            sideChatDto(id = "side-server-open", title = "From desktop", updatedAt = 300L),
            sideChatDto(id = "side-server-hidden", title = "Hidden one", updatedAt = 200L),
        )
        val state = newSideChatState()
        state.hide(endpoint, "side-server-hidden")
        val manager = newManager(repository, state)

        advanceUntilIdle()

        val infos = manager.sideChats.value.associateBy { it.sessionId }
        assertTrue(infos.getValue("side-server-open").isOpen)
        assertFalse(infos.getValue("side-server-hidden").isOpen)
        assertTrue(state.isSideChat(endpoint, "side-server-open"))
        assertEquals(MAIN_ID, state.mainIdFor(endpoint, "side-server-open"))
        coVerify(exactly = 1) { api.getSessionChildren(MAIN_ID, "/workspace", null) }
    }

    @Test
    fun `sideChats reload server side chats after a root-only hydrate refresh`() = runTest {
        val repository = newRepository(sessions = listOf(mainDto(id = MAIN_ID)))
        coEvery { api.getSessionChildren(MAIN_ID, "/workspace", null) } returns listOf(
            sideChatDto(id = "side-server", title = "From desktop", updatedAt = 300L),
        )
        val state = newSideChatState()
        val manager = newManager(repository, state)
        advanceUntilIdle()
        assertTrue(manager.sideChats.value.any { it.sessionId == "side-server" })

        repository.refresh()
        advanceUntilIdle()

        assertTrue(manager.sideChats.value.any { it.sessionId == "side-server" })
        coVerify(exactly = 2) { api.getSessionChildren(MAIN_ID, "/workspace", null) }
    }

    @Test
    fun `sideChats lists sidechat children with last line status and open state excluding subagents`() = runTest {
        val repository = newRepository(
            sessions = listOf(
                mainDto(id = MAIN_ID),
                sideChatDto(id = "side-a", title = "Side A", updatedAt = 100L),
                sideChatDto(id = "side-b", title = "", updatedAt = 200L),
                sessionDto(
                    id = "sub-1",
                    title = "Subagent",
                    parentID = MAIN_ID,
                    updatedAt = 300L,
                    metadata = metadata(),
                ),
                sessionDto(id = "root-2", title = "Other root", updatedAt = 400L),
            ),
            statuses = mapOf("side-a" to SessionStatusDto(type = "busy")),
        )
        addAssistantMessage(repository, "side-a", "msg-1", "Latest answer")
        val state = newSideChatState()
        state.hide(endpoint, "side-b")
        val manager = newManager(repository, state)

        advanceUntilIdle()

        val infos = manager.sideChats.value
        assertEquals(listOf("side-b", "side-a"), infos.map { it.sessionId })
        val sideA = infos.first { it.sessionId == "side-a" }
        assertEquals(MAIN_ID, sideA.mainSessionId)
        assertEquals("Side A", sideA.title)
        assertEquals(100L, sideA.updatedAt)
        assertEquals(SessionStatus.Busy, sideA.status)
        assertEquals("Latest answer", sideA.lastLine)
        assertTrue(sideA.isOpen)
        val sideB = infos.first { it.sessionId == "side-b" }
        assertEquals("Side chat", sideB.title)
        assertEquals(200L, sideB.updatedAt)
        assertNull(sideB.status)
        assertNull(sideB.lastLine)
        assertFalse(sideB.isOpen)
        assertFalse(infos.any { it.sessionId == "sub-1" })
        assertFalse(infos.any { it.sessionId == MAIN_ID })
        assertNull(manager.mainChat.value)

        state.hide(endpoint, "side-a")
        advanceUntilIdle()
        assertFalse(manager.sideChats.value.first { it.sessionId == "side-a" }.isOpen)
    }

    // ── openOrCreateSideChat: creation ──────────────────────────────────────

    @Test
    fun `openOrCreateSideChat creates child with inherited metadata and current selection`() = runTest {
        val parent = mainDto(metadata = metadata(origin = "mobile"))
        val repository = newRepository(sessions = listOf(parent))
        val createdMetadata = metadata(sidechat = true, origin = "mobile")
        val created = sideChatDto(id = "side-new", title = "", metadata = createdMetadata)
        coEvery { api.getSession(MAIN_ID, "/workspace", null) } returns parent
        val createRequest = slot<CreateSessionRequest>()
        coEvery { api.createSession("/workspace", null, capture(createRequest)) } returns created
        val state = newSideChatState()
        val manager = newManager(
            repository = repository,
            state = state,
            selection = {
                SideChatSelection(
                    agent = "build",
                    model = ModelInput(providerID = "prov", modelID = "model"),
                    variant = "high",
                )
            },
        )

        val result = manager.openOrCreateSideChat(quote = "quoted text")

        val target = result.getOrThrow()
        assertEquals(SideChatTarget(sessionId = "side-new", mainSessionId = MAIN_ID, created = true), target)
        coVerify(exactly = 1) { api.getSession(MAIN_ID, "/workspace", null) }
        coVerify(exactly = 1) { api.createSession("/workspace", null, any()) }
        val request = createRequest.captured
        assertEquals(MAIN_ID, request.parentID)
        assertNull(request.title)
        assertEquals("mobile", request.metadata?.get("origin")?.let { (it as JsonPrimitive).content })
        assertEquals(true, request.metadata?.get("sidechat")?.let { (it as JsonPrimitive).booleanOrNull })
        assertEquals("build", request.agent)
        assertEquals(SessionModelDto(id = "model", providerID = "prov", variant = "high"), request.model)
        assertEquals("build", agentSelections["side-new"])
        assertEquals(
            SessionComposerSelection(
                model = ModelInput(providerID = "prov", modelID = "model"),
                variant = "high",
                pendingServerSync = false,
            ),
            composerSelections["side-new"],
        )
        assertEquals(MAIN_ID, state.mainIdFor(endpoint, "side-new"))
        assertFalse(state.isHidden(endpoint, "side-new"))
        assertEquals("side-new", state.activeFor(endpoint, MAIN_ID))
        assertEquals("quoted text", state.consumePendingQuote(endpoint, "side-new"))
        assertNull(state.consumePendingQuote(endpoint, "side-new"))
        assertEquals("side-new", repository.state.value.snapshot.sessions.getValue("side-new").session.id)
    }

    @Test
    fun `openOrCreateSideChat falls back to parent agent model and variant when selection is empty`() = runTest {
        val parent = mainDto().copy(
            agent = "plan",
            model = SessionModelDto(id = "parent-model", providerID = "parent-provider", variant = "low"),
        )
        val repository = newRepository(sessions = listOf(parent))
        coEvery { api.getSession(MAIN_ID, "/workspace", null) } returns parent
        val createRequest = slot<CreateSessionRequest>()
        coEvery { api.createSession("/workspace", null, capture(createRequest)) } returns
            sideChatDto(id = "side-new", metadata = metadata(sidechat = true))
        val state = newSideChatState()
        val manager = newManager(repository, state) { SideChatSelection(null, null, null) }

        val target = manager.openOrCreateSideChat().getOrThrow()

        assertEquals("side-new", target.sessionId)
        assertEquals("plan", createRequest.captured.agent)
        assertEquals(
            SessionModelDto(id = "parent-model", providerID = "parent-provider", variant = "low"),
            createRequest.captured.model,
        )
        assertEquals(
            metadata(sidechat = true, origin = "mobile"),
            createRequest.captured.metadata,
        )
        assertEquals("plan", agentSelections["side-new"])
        assertEquals(
            SessionComposerSelection(
                model = ModelInput(providerID = "parent-provider", modelID = "parent-model"),
                variant = "low",
                pendingServerSync = false,
            ),
            composerSelections["side-new"],
        )
    }

    @Test
    fun `openOrCreateSideChat falls back to sidechat-only metadata when parent fetch fails`() = runTest {
        val repository = newRepository(sessions = listOf(mainDto()))
        coEvery { api.getSession(MAIN_ID, "/workspace", null) } throws IOException("offline")
        val createRequest = slot<CreateSessionRequest>()
        coEvery { api.createSession("/workspace", null, capture(createRequest)) } returns
            sideChatDto(id = "side-new", metadata = metadata(sidechat = true))
        val state = newSideChatState()
        val manager = newManager(repository, state)

        val target = manager.openOrCreateSideChat().getOrThrow()

        assertEquals("side-new", target.sessionId)
        assertTrue(target.created)
        assertEquals(metadata(sidechat = true), createRequest.captured.metadata)
        assertNull(createRequest.captured.agent)
        assertNull(createRequest.captured.model)
        assertTrue(state.isSideChat(endpoint, "side-new"))
    }

    @Test
    fun `openOrCreateSideChat failure does not register a phantom sidechat`() = runTest {
        val repository = newRepository(sessions = listOf(mainDto()))
        coEvery { api.getSession(MAIN_ID, "/workspace", null) } returns mainDto()
        coEvery { api.createSession("/workspace", null, any()) } throws IOException("offline")
        val state = newSideChatState()
        val manager = newManager(repository, state)

        val result = manager.openOrCreateSideChat()

        assertTrue(result.isFailure)
        assertNull(state.activeFor(endpoint, MAIN_ID))
        assertEquals(1, repository.state.value.snapshot.sessions.size)
    }

    @Test
    fun `openOrCreateSideChat dedupes concurrent creations`() = runTest {
        val repository = newRepository(sessions = listOf(mainDto()))
        coEvery { api.getSession(MAIN_ID, "/workspace", null) } returns mainDto()
        var createCalls = 0
        coEvery { api.createSession("/workspace", null, any()) } answers {
            createCalls += 1
            sideChatDto(id = "side-new", metadata = metadata(sidechat = true))
        }
        val state = newSideChatState()
        val manager = newManager(repository, state)

        val first = async { manager.openOrCreateSideChat() }
        val second = async { manager.openOrCreateSideChat() }
        advanceUntilIdle()

        assertEquals(1, createCalls)
        assertEquals("side-new", first.await().getOrThrow().sessionId)
        assertEquals("side-new", second.await().getOrThrow().sessionId)
    }

    // ── openOrCreateSideChat: reuse and hidden handling ─────────────────────

    @Test
    fun `openOrCreateSideChat reuses active open sidechat without calling create`() = runTest {
        val repository = newRepository(
            sessions = listOf(
                mainDto(),
                sideChatDto(id = "side-a", updatedAt = 100L),
                sideChatDto(id = "side-b", updatedAt = 200L),
            ),
        )
        val state = newSideChatState()
        state.markActive(endpoint, MAIN_ID, "side-a")
        val manager = newManager(repository, state)

        val target = manager.openOrCreateSideChat().getOrThrow()

        assertEquals(SideChatTarget(sessionId = "side-a", mainSessionId = MAIN_ID, created = false), target)
        coVerify(exactly = 0) { api.createSession(any(), any(), any()) }
        assertEquals("side-a", state.activeFor(endpoint, MAIN_ID))
    }

    @Test
    fun `openOrCreateSideChat reuses most recently updated open sidechat when none active`() = runTest {
        val repository = newRepository(
            sessions = listOf(
                mainDto(),
                sideChatDto(id = "side-a", updatedAt = 100L),
                sideChatDto(id = "side-b", updatedAt = 200L),
            ),
        )
        val state = newSideChatState()
        val manager = newManager(repository, state)

        val target = manager.openOrCreateSideChat(quote = "reuse quote").getOrThrow()

        assertEquals(SideChatTarget(sessionId = "side-b", mainSessionId = MAIN_ID, created = false), target)
        coVerify(exactly = 0) { api.createSession(any(), any(), any()) }
        assertEquals("side-b", state.activeFor(endpoint, MAIN_ID))
        assertEquals("reuse quote", state.consumePendingQuote(endpoint, "side-b"))
    }

    @Test
    fun `openOrCreateSideChat ignores hidden sidechats and creates a new one`() = runTest {
        val repository = newRepository(
            sessions = listOf(
                mainDto(),
                sideChatDto(id = "side-hidden", updatedAt = 500L),
            ),
        )
        coEvery { api.getSession(MAIN_ID, "/workspace", null) } returns mainDto()
        val created = sideChatDto(id = "side-new", updatedAt = 600L, metadata = metadata(sidechat = true))
        coEvery { api.createSession("/workspace", null, any()) } returns created
        val state = newSideChatState()
        state.hide(endpoint, "side-hidden")
        val manager = newManager(repository, state)

        val target = manager.openOrCreateSideChat().getOrThrow()

        assertEquals(SideChatTarget(sessionId = "side-new", mainSessionId = MAIN_ID, created = true), target)
        coVerify(exactly = 1) { api.createSession("/workspace", null, any()) }
        assertFalse(state.isHidden(endpoint, "side-new"))
        assertEquals("side-new", state.activeFor(endpoint, MAIN_ID))
        assertTrue(state.isHidden(endpoint, "side-hidden"))
    }

    // ── openOrCreateSideChat / mainChat inside a sidechat ───────────────────

    @Test
    fun `openOrCreateSideChat in sidechat reuses current session and mainChat resolves parent root`() = runTest {
        val repository = newRepository(
            sessions = listOf(
                mainDto(title = "Main Title", updatedAt = 50L),
                sideChatDto(id = "side-a", title = "Side A", updatedAt = 100L),
            ),
        )
        val state = newSideChatState()
        val manager = newManager(repository, state, currentSessionId = "side-a")

        advanceUntilIdle()

        assertEquals(MainChatRef(sessionId = MAIN_ID, title = "Main Title", updatedAt = 50L), manager.mainChat.value)
        val target = manager.openOrCreateSideChat(quote = "current quote").getOrThrow()
        assertEquals(SideChatTarget(sessionId = "side-a", mainSessionId = MAIN_ID, created = false), target)
        coVerify(exactly = 0) { api.createSession(any(), any(), any()) }
        assertEquals("side-a", state.activeFor(endpoint, MAIN_ID))
        assertFalse(state.isHidden(endpoint, "side-a"))
        assertEquals("current quote", state.consumePendingQuote(endpoint, "side-a"))
    }

    @Test
    fun `mainChat fetches missing parent via getSession`() = runTest {
        val repository = newRepository(
            sessions = listOf(
                sideChatDto(id = "side-a", title = "Side A", updatedAt = 100L),
            ),
        )
        coEvery { api.getSession(MAIN_ID, "/workspace", null) } returns
            mainDto(title = "Fetched Main", updatedAt = 75L)
        val state = newSideChatState()
        val manager = newManager(repository, state, currentSessionId = "side-a")

        advanceUntilIdle()

        assertEquals(MainChatRef(sessionId = MAIN_ID, title = "Fetched Main", updatedAt = 75L), manager.mainChat.value)
        coVerify(exactly = 1) { api.getSession(MAIN_ID, "/workspace", null) }
    }

    // ── registerLoadedSession / close / mark open ───────────────────────────

    @Test
    fun `registerLoadedSession registers and opens sidechat but ignores plain sessions`() = runTest {
        val repository = newRepository(sessions = listOf(mainDto()))
        val state = newSideChatState()
        val manager = newManager(repository, state)
        state.hide(endpoint, "side-b")
        val sidechat = Session(
            id = "side-b",
            projectID = "project-1",
            directory = "/workspace",
            parentID = MAIN_ID,
            title = "Side B",
            createdAt = 1L,
            updatedAt = 100L,
            metadata = metadata(sidechat = true),
        )
        val subagent = sidechat.copy(id = "sub-1", title = "Sub", metadata = metadata())

        manager.registerLoadedSession(sidechat)
        manager.registerLoadedSession(subagent)

        assertEquals(MAIN_ID, state.mainIdFor(endpoint, "side-b"))
        assertTrue(state.isSideChat(endpoint, "side-b"))
        assertFalse(state.isHidden(endpoint, "side-b"))
        assertEquals("side-b", state.activeFor(endpoint, MAIN_ID))
        assertFalse(state.isSideChat(endpoint, "sub-1"))
        assertNull(state.mainIdFor(endpoint, "sub-1"))
    }

    @Test
    fun `sideChats marks active sidechat and follows active changes`() = runTest {
        val repository = newRepository(
            sessions = listOf(
                mainDto(),
                sideChatDto(id = "side-a", updatedAt = 100L),
                sideChatDto(id = "side-b", updatedAt = 200L),
            ),
        )
        val state = newSideChatState()
        state.markActive(endpoint, MAIN_ID, "side-a")
        val manager = newManager(repository, state)
        advanceUntilIdle()

        val initial = manager.sideChats.value.associateBy { it.sessionId }
        assertTrue(initial.getValue("side-a").isActive)
        assertFalse(initial.getValue("side-b").isActive)

        state.markActive(endpoint, MAIN_ID, "side-b")
        advanceUntilIdle()

        val updated = manager.sideChats.value.associateBy { it.sessionId }
        assertFalse(updated.getValue("side-a").isActive)
        assertTrue(updated.getValue("side-b").isActive)
    }

    @Test
    fun `openOrCreateSideChat propagates quote truncation flag to pending quote`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", updatedAt = 100L)),
        )
        val state = newSideChatState()
        val manager = newManager(repository, state)

        manager.openOrCreateSideChat(quote = "bounded", quoteTruncated = true).getOrThrow()

        val entry = state.consumePendingQuoteEntry(endpoint, "side-a")
        assertEquals("bounded", entry?.text)
        assertTrue(entry?.truncated == true)
    }

    @Test
    fun `closeSideChat hides and markSideChatOpen reopens and marks active`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a")),
        )
        val state = newSideChatState()
        state.register(endpoint, "side-a", MAIN_ID)
        val manager = newManager(repository, state)

        manager.closeSideChat("side-a")
        assertTrue(state.isHidden(endpoint, "side-a"))

        manager.markSideChatOpen("side-a")
        assertFalse(state.isHidden(endpoint, "side-a"))
        assertEquals("side-a", state.activeFor(endpoint, MAIN_ID))
    }

    // ── sendToSideChat ──────────────────────────────────────────────────────

    @Test
    fun `sendToSideChat uses saved composer selection and agent`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Side A")),
        )
        composerSelections["side-a"] = SessionComposerSelection(
            model = ModelInput(providerID = "p1", modelID = "m1"),
            variant = "high",
            pendingServerSync = true,
        )
        agentSelections["side-a"] = "build"
        val request = slot<SendMessageRequest>()
        coEvery { api.sendMessageAsync("side-a", capture(request), "/workspace", null) } returns Unit
        val state = newSideChatState()
        val manager = newManager(repository, state)

        val result = manager.sendToSideChat("side-a", "hello there")

        assertTrue(result.isSuccess)
        assertEquals(
            SendMessageRequest(
                model = ModelInput(providerID = "p1", modelID = "m1"),
                agent = "build",
                variant = "high",
                parts = listOf(PartInputDto(type = "text", text = "hello there")),
            ),
            request.captured,
        )
        coVerify(exactly = 0) { api.getSession(any(), any(), any()) }
        coVerify(exactly = 1) { api.sendMessageAsync("side-a", any(), "/workspace", null) }
        assertEquals("side-a", state.activeFor(endpoint, MAIN_ID))
    }

    @Test
    fun `sendToSideChat falls back to fetched session agent and model`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Side A")),
        )
        coEvery { api.getSession("side-a", "/workspace", null) } returns sideChatDto(
            id = "side-a",
            title = "Side A",
        ).copy(
            agent = "plan",
            model = SessionModelDto(id = "m2", providerID = "p2", variant = "low"),
        )
        val request = slot<SendMessageRequest>()
        coEvery { api.sendMessageAsync("side-a", capture(request), "/workspace", null) } returns Unit
        val state = newSideChatState()
        val manager = newManager(repository, state)

        val result = manager.sendToSideChat("side-a", "hello")

        assertTrue(result.isSuccess)
        assertEquals("plan", request.captured.agent)
        assertEquals(ModelInput(providerID = "p2", modelID = "m2"), request.captured.model)
        assertEquals("low", request.captured.variant)
        coVerify(exactly = 1) { api.getSession("side-a", "/workspace", null) }
    }

    @Test
    fun `sendToSideChat failure returns error without marking active or requesting title`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Side A")),
        )
        agentSelections["side-a"] = "build"
        composerSelections["side-a"] = SessionComposerSelection(
            model = ModelInput(providerID = "p1", modelID = "m1"),
        )
        coEvery { api.sendMessageAsync("side-a", any(), "/workspace", null) } throws IOException("network down")
        val state = newSideChatState()
        state.markActive(endpoint, MAIN_ID, "side-other")
        val manager = newManager(repository, state)

        val result = manager.sendToSideChat("side-a", "hello")

        assertTrue(result.isFailure)
        assertEquals("side-other", state.activeFor(endpoint, MAIN_ID))
        coVerify(exactly = 0) { api.getMessages(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { api.updateSession(any(), any(), any(), any()) }
    }

    // ── requestTitleAfterFirstMessage ───────────────────────────────────────

    @Test
    fun `requestTitleAfterFirstMessage polls first message then patches empty title once`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Side chat")),
        )
        var messageCalls = 0
        coEvery { api.getMessages("side-a", 1, null, "/workspace", null) } answers {
            messageCalls++
            if (messageCalls == 1) emptyList() else listOf(messageWrapper("msg-1", "side-a"))
        }
        val updateRequest = slot<UpdateSessionRequest>()
        coEvery { api.updateSession("side-a", capture(updateRequest), "/workspace", null) } returns
            sideChatDto(id = "side-a", title = "Generated title")
        val state = newSideChatState()
        val manager = newManager(repository, state)

        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()

        coVerify(exactly = 2) { api.getMessages("side-a", 1, null, "/workspace", null) }
        coVerify(exactly = 1) { api.updateSession("side-a", any(), "/workspace", null) }
        assertEquals("", updateRequest.captured.title)
        assertEquals("Generated title", repository.state.value.snapshot.sessions.getValue("side-a").session.title)

        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()

        coVerify(exactly = 1) { api.updateSession("side-a", any(), "/workspace", null) }
    }

    @Test
    fun `requestTitleAfterFirstMessage skips custom title`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Custom title")),
        )
        val state = newSideChatState()
        val manager = newManager(repository, state)

        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()

        coVerify(exactly = 0) { api.getMessages(any(), any(), any(), any(), any()) }
        coVerify(exactly = 0) { api.updateSession(any(), any(), any(), any()) }
    }

    @Test
    fun `requestTitleAfterFirstMessage requests once when title stays fallback`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Side chat")),
        )
        coEvery { api.getMessages("side-a", 1, null, "/workspace", null) } returns
            listOf(messageWrapper("msg-1", "side-a"))
        coEvery { api.updateSession("side-a", any(), "/workspace", null) } returns
            sideChatDto(id = "side-a", title = "Side chat")
        val state = newSideChatState()
        val manager = newManager(repository, state)

        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()
        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()

        coVerify(exactly = 1) { api.getMessages("side-a", 1, null, "/workspace", null) }
        coVerify(exactly = 1) { api.updateSession("side-a", any(), "/workspace", null) }
    }

    @Test
    fun `requestTitleAfterFirstMessage retries on a later request after failure`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Side chat")),
        )
        coEvery { api.getMessages("side-a", 1, null, "/workspace", null) } returns
            listOf(messageWrapper("msg-1", "side-a"))
        var updateCalls = 0
        coEvery { api.updateSession("side-a", any(), "/workspace", null) } answers {
            updateCalls++
            if (updateCalls == 1) throw IOException("offline")
            sideChatDto(id = "side-a", title = "Generated title")
        }
        val state = newSideChatState()
        val manager = newManager(repository, state)

        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()
        coVerify(exactly = 1) { api.updateSession("side-a", any(), "/workspace", null) }

        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()

        coVerify(exactly = 2) { api.updateSession("side-a", any(), "/workspace", null) }
        assertEquals("Generated title", repository.state.value.snapshot.sessions.getValue("side-a").session.title)
    }

    @Test
    fun `requestTitleAfterFirstMessage bounds polling when no message arrives`() = runTest {
        val repository = newRepository(
            sessions = listOf(mainDto(), sideChatDto(id = "side-a", title = "Side chat")),
        )
        coEvery { api.getMessages("side-a", 1, null, "/workspace", null) } returns emptyList()
        val state = newSideChatState()
        val manager = newManager(repository, state)

        manager.requestTitleAfterFirstMessage("side-a")
        advanceUntilIdle()

        coVerify(exactly = 5) { api.getMessages("side-a", 1, null, "/workspace", null) }
        coVerify(exactly = 0) { api.updateSession(any(), any(), any(), any()) }
    }

    private companion object {
        const val MAIN_ID = "main-1"
    }
}

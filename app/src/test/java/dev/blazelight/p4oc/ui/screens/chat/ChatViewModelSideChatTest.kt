package dev.blazelight.p4oc.ui.screens.chat

import androidx.lifecycle.SavedStateHandle
import dev.blazelight.p4oc.core.datastore.ChatSettings
import dev.blazelight.p4oc.core.datastore.NotificationSettings
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.datastore.VisualSettings
import dev.blazelight.p4oc.core.datastore.sideChatStateKey
import dev.blazelight.p4oc.core.datastore.updatedHiddenSideChats
import dev.blazelight.p4oc.core.haptic.HapticFeedback
import dev.blazelight.p4oc.core.log.AppLog
import dev.blazelight.p4oc.core.network.ConnectionState
import dev.blazelight.p4oc.core.network.OpenCodeApi
import dev.blazelight.p4oc.data.files.FileRepositoryFactory
import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.MessageInfoDto
import dev.blazelight.p4oc.data.remote.dto.MessageTimeDto
import dev.blazelight.p4oc.data.remote.dto.MessageWrapperDto
import dev.blazelight.p4oc.data.remote.dto.ModelRefDto
import dev.blazelight.p4oc.data.remote.dto.PartDto
import dev.blazelight.p4oc.data.remote.dto.SendMessageRequest
import dev.blazelight.p4oc.data.remote.dto.SessionDto
import dev.blazelight.p4oc.data.remote.dto.SessionStatusDto
import dev.blazelight.p4oc.data.remote.dto.TimeDto
import dev.blazelight.p4oc.data.remote.dto.UpdateSessionRequest
import dev.blazelight.p4oc.data.remote.mapper.MessageMapper
import dev.blazelight.p4oc.data.remote.mapper.SessionMapper
import dev.blazelight.p4oc.data.server.ActiveServerApiProvider
import dev.blazelight.p4oc.data.session.SessionRepositoryImpl
import dev.blazelight.p4oc.data.sidechat.SideChatState
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import dev.blazelight.p4oc.domain.model.CommandSource
import dev.blazelight.p4oc.domain.model.OpenCodeEvent
import dev.blazelight.p4oc.domain.model.SessionStatus
import dev.blazelight.p4oc.domain.server.ServerGeneration
import dev.blazelight.p4oc.domain.server.ServerRef
import dev.blazelight.p4oc.domain.workspace.Workspace
import dev.blazelight.p4oc.ui.navigation.Screen
import dev.blazelight.p4oc.ui.screens.files.upload.UploadCoordinator
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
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
import org.junit.Rule
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
@Suppress("LargeClass", "TooManyFunctions")
class ChatViewModelSideChatTest {

    @get:Rule
    val mainDispatcherRule = ChatViewModelMainDispatcherRule()

    private val workspace = Workspace(
        server = ServerRef.fromEndpointKey("http://test.local"),
        directory = "/test",
    )
    private val endpoint = workspace.server.endpointKey

    private lateinit var settingsDataStore: SettingsDataStore
    private lateinit var api: OpenCodeApi
    private lateinit var workspaceClient: WorkspaceClient
    private lateinit var hapticFeedback: HapticFeedback
    private lateinit var persistedHidden: MutableStateFlow<Set<String>>
    private lateinit var sideChatState: SideChatState
    private val sessionDtos = mutableMapOf<String, SessionDto>()

    @Before
    fun setUp() {
        mockkObject(AppLog)
        every { AppLog.d(any(), any<String>()) } returns Unit
        every { AppLog.d(any(), any<() -> String>()) } returns Unit
        every { AppLog.v(any(), any<String>()) } returns Unit
        every { AppLog.v(any(), any<() -> String>()) } returns Unit
        every { AppLog.i(any(), any<String>()) } returns Unit
        every { AppLog.i(any(), any<() -> String>()) } returns Unit
        every { AppLog.w(any(), any<String>()) } returns Unit
        every { AppLog.w(any(), any<String>(), any()) } returns Unit
        every { AppLog.e(any(), any<String>()) } returns Unit
        every { AppLog.e(any(), any<String>(), any()) } returns Unit

        settingsDataStore = mockk()
        api = mockk(relaxed = true)
        workspaceClient = WorkspaceClient(
            workspace = workspace,
            generation = ServerGeneration(0L),
            apiProvider = ActiveServerApiProvider { _, _ -> api },
            connectionState = MutableStateFlow(ConnectionState.Disconnected),
        )
        persistedHidden = MutableStateFlow(emptySet())
        every { settingsDataStore.favoriteModels } returns flowOf(emptySet())
        every { settingsDataStore.recentModels } returns flowOf(emptyList())
        every { settingsDataStore.chatSettings } returns flowOf(ChatSettings())
        every { settingsDataStore.visualSettings } returns flowOf(VisualSettings())
        every { settingsDataStore.notificationSettings } returns flowOf(NotificationSettings())
        every { settingsDataStore.savedServers } returns flowOf(emptyList())
        every { settingsDataStore.voiceModelId } returns
            flowOf(dev.blazelight.p4oc.core.voice.WhisperModel.DEFAULT.id)
        every { settingsDataStore.voiceAssistantId } returns
            flowOf(dev.blazelight.p4oc.core.voice.VoiceAssistant.DEFAULT.id)
        every { settingsDataStore.hiddenSideChats } returns persistedHidden
        coEvery { settingsDataStore.setSideChatHidden(any(), any(), any()) } answers {
            persistedHidden.value = updatedHiddenSideChats(
                persistedHidden.value,
                sideChatStateKey(firstArg(), secondArg()),
                thirdArg(),
            )
        }
        coEvery { settingsDataStore.getComposerSelectionForSession(any(), any()) } returns null
        coEvery { settingsDataStore.setComposerSelectionForSession(any(), any(), any()) } returns Unit
        coEvery { settingsDataStore.addRecentModel(any()) } returns Unit
        coEvery { settingsDataStore.getSelectedAgentForSession(any()) } returns null
        coEvery { settingsDataStore.setSelectedAgentForSession(any(), any()) } returns Unit
        coEvery { api.getSession(any(), any(), null) } answers {
            val id = firstArg<String>()
            sessionDtos[id] ?: throw IOException("Unknown session $id")
        }
        coEvery { api.getMessages(any(), any(), any(), any(), any()) } returns emptyList()
        coEvery { api.getSessionChildren(any(), any(), any()) } returns emptyList()
        coEvery { api.listProjects(any(), any()) } returns emptyList()
        coEvery { api.getSessionStatuses(any(), any()) } returns emptyMap()

        hapticFeedback = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        unmockkObject(AppLog)
    }

    // ── /btw ────────────────────────────────────────────────────────────────

    @Test
    fun btw_bareWithoutOpenSideChat_createsEmitsClearsDraftAndResetsSending() = runTest {
        val repository = newRepository(listOf(mainDto()))
        val createRequest = slot<CreateSessionRequest>()
        coEvery { api.createSession("/test", null, capture(createRequest)) } returns sideChatDto("side-new")
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)

        vm.updateInput("  /btw  ")
        assertTrue(vm.sendMessage())
        runCurrent()
        vm.updateInput("")
        advanceUntilIdle()

        assertEquals(listOf("side-new"), requests)
        assertEquals("", vm.uiState.value.inputText)
        assertFalse(vm.uiState.value.isSending)
        assertNull(vm.uiState.value.error)
        coVerify(exactly = 1) { api.createSession("/test", null, any()) }
        assertEquals(MAIN_ID, createRequest.captured.parentID)
        assertEquals(
            true,
            (createRequest.captured.metadata?.get("sidechat") as? JsonPrimitive)?.booleanOrNull,
        )
        coVerify(exactly = 0) { api.executeCommand(any(), any(), any(), any()) }
        coVerify(exactly = 0) { api.sendMessageAsync(any(), any(), any(), any()) }
    }

    @Test
    fun btw_withMessage_sendsPromptToSideChat_andRequestsTitleAfterFirstMessage() = runTest {
        val repository = newRepository(listOf(mainDto()))
        coEvery { api.createSession("/test", null, any()) } returns sideChatDto("side-new")
        val sent = slot<SendMessageRequest>()
        val sendGate = CompletableDeferred<Unit>()
        coEvery { api.sendMessageAsync("side-new", capture(sent), "/test", null) } coAnswers {
            sendGate.await()
        }
        coEvery { api.getMessages("side-new", 1, null, "/test", null) } returns
            listOf(messageWrapper("m1", "side-new"))
        val titleRequest = slot<UpdateSessionRequest>()
        coEvery { api.updateSession("side-new", capture(titleRequest), "/test", null) } returns
            sideChatDto("side-new", title = "Generated title")
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)

        vm.updateInput("/btw what changed?")
        assertTrue(vm.sendMessage())
        runCurrent()
        vm.updateInput("")
        assertTrue(requests.isEmpty())
        sendGate.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf("side-new"), requests)
        assertEquals("what changed?", sent.captured.parts.single().text)
        assertEquals(UpdateSessionRequest(title = ""), titleRequest.captured)
        coVerify(exactly = 1) { api.updateSession("side-new", any(), "/test", null) }
        assertEquals("", vm.uiState.value.inputText)
        assertFalse(vm.uiState.value.isSending)
        assertNull(vm.uiState.value.error)
    }

    @Test
    fun btw_refusedWhileBusy_showsReadableRefusalAndDoesNotCreateOrSend() = runTest {
        val repository = newRepository(listOf(mainDto()))
        val vm = createViewModel(repository = repository)
        repository.acceptEvent(OpenCodeEvent.SessionStatusChanged(MAIN_ID, SessionStatus.Busy))
        advanceUntilIdle()
        assertTrue(vm.uiState.value.isBusy)

        vm.updateInput("/btw hello")
        assertFalse(vm.sendMessage())
        advanceUntilIdle()

        assertEquals(
            "Wait for the current run to finish or stop it first.",
            vm.uiState.value.error,
        )
        assertEquals("/btw hello", vm.uiState.value.inputText)
        coVerify(exactly = 0) { api.createSession(any(), any(), any()) }
        coVerify(exactly = 0) { api.sendMessageAsync(any(), any(), any(), any()) }
    }

    @Test
    fun btw_refusedWhileSending_showsReadableRefusalAndDoesNotCreateOrSend() = runTest {
        val repository = newRepository(listOf(mainDto()))
        val sendGate = CompletableDeferred<Unit>()
        coEvery { api.sendMessageAsync(MAIN_ID, any(), "/test", null) } coAnswers { sendGate.await() }
        val vm = createViewModel(repository = repository)
        vm.updateInput("in flight")
        assertTrue(vm.sendMessage())
        runCurrent()
        assertTrue(vm.uiState.value.isSending)

        assertFalse(vm.executeCommand("btw", "", null))
        advanceUntilIdle()

        assertEquals(
            "Wait for the current run to finish or stop it first.",
            vm.uiState.value.error,
        )
        coVerify(exactly = 0) { api.createSession(any(), any(), any()) }
        coVerify(exactly = 1) { api.sendMessageAsync(MAIN_ID, any(), "/test", null) }
        sendGate.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun btw_reusesOpenSideChatWithoutCreating() = runTest {
        val repository = newRepository(
            listOf(mainDto(), sideChatDto("side-open", updatedAt = 100L)),
        )
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)

        vm.updateInput("/btw")
        assertTrue(vm.sendMessage())
        advanceUntilIdle()

        assertEquals(listOf("side-open"), requests)
        coVerify(exactly = 0) { api.createSession(any(), any(), any()) }
        assertFalse(vm.uiState.value.isSending)
    }

    @Test
    fun btw_ignoresHiddenSideChatAndCreatesNewOne() = runTest {
        val repository = newRepository(
            listOf(mainDto(), sideChatDto("side-hidden", updatedAt = 100L)),
        )
        coEvery { api.createSession("/test", null, any()) } returns
            sideChatDto("side-new", updatedAt = 200L)
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)
        vm.closeSideChat("side-hidden")
        advanceUntilIdle()

        vm.updateInput("/btw")
        assertTrue(vm.sendMessage())
        advanceUntilIdle()

        assertEquals(listOf("side-new"), requests)
        coVerify(exactly = 1) { api.createSession("/test", null, any()) }
        val infos = vm.sideChats.value.associateBy { it.sessionId }
        assertFalse(infos.getValue("side-hidden").isOpen)
        assertTrue(infos.getValue("side-new").isOpen)
    }

    @Test
    fun btw_builtinCommand_isListedWithDescription() = runTest {
        val repository = newRepository(listOf(mainDto()))
        coEvery { api.listCommands(any(), null) } throws IOException("offline")
        val vm = createViewModel(repository = repository)

        vm.loadCommands()
        advanceUntilIdle()

        val btw = vm.uiState.value.commands.single { it.name == "btw" }
        assertEquals(
            "Continue a side chat without adding to the main conversation",
            btw.description,
        )
        assertEquals(CommandSource.BuiltIn, btw.source)
    }

    @Test
    fun btw_openFailure_showsReadableErrorAndRestoresDraft() = runTest {
        val repository = newRepository(listOf(mainDto()))
        coEvery { api.createSession("/test", null, any()) } throws IOException("raw protocol failure")
        val vm = createViewModel(repository = repository)
        val draft = " \t/btw keep draft \n"
        vm.updateInput(draft)

        assertTrue(vm.sendMessage())
        runCurrent()
        vm.updateInput("")
        advanceUntilIdle()

        assertEquals(draft, vm.uiState.value.inputText)
        assertFalse(vm.uiState.value.isSending)
        assertEquals("Could not open a side chat. Try again.", vm.uiState.value.error)
        coVerify(exactly = 1) { api.createSession("/test", null, any()) }
        coVerify(exactly = 0) { api.sendMessageAsync(any(), any(), any(), any()) }
    }

    @Test
    fun btw_sendFailure_staysOnMain_showsReadableErrorAndRestoresDraft_withoutPhantomSideChat() = runTest {
        val repository = newRepository(listOf(mainDto()))
        coEvery { api.createSession("/test", null, any()) } returns sideChatDto("side-new")
        coEvery { api.sendMessageAsync("side-new", any(), "/test", null) } throws
            IOException("raw protocol failure")
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)
        val draft = "/btw failed message"
        vm.updateInput(draft)

        assertTrue(vm.sendMessage())
        runCurrent()
        vm.updateInput("")
        advanceUntilIdle()

        assertTrue(requests.isEmpty())
        assertEquals(draft, vm.uiState.value.inputText)
        assertFalse(vm.uiState.value.isSending)
        assertEquals("Could not send the side chat message. Try again.", vm.uiState.value.error)
        assertTrue(sideChatState.isHidden(endpoint, "side-new"))
        val created = vm.sideChats.value.firstOrNull { it.sessionId == "side-new" }
        assertTrue(created != null && !created.isOpen)
        assertTrue(pinnedSideChats(vm.sideChats.value).first.isEmpty())
    }

    @Test
    fun btw_sendFailure_existingOpenSideChat_staysOpenAndDoesNotNavigate() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-open", updatedAt = 100L)))
        coEvery { api.sendMessageAsync("side-open", any(), "/test", null) } throws
            IOException("raw protocol failure")
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)
        val draft = "/btw failed existing"
        vm.updateInput(draft)

        assertTrue(vm.sendMessage())
        runCurrent()
        vm.updateInput("")
        advanceUntilIdle()

        assertTrue(requests.isEmpty())
        assertEquals(draft, vm.uiState.value.inputText)
        assertEquals("Could not send the side chat message. Try again.", vm.uiState.value.error)
        assertFalse(sideChatState.isHidden(endpoint, "side-open"))
        assertTrue(vm.sideChats.value.first { it.sessionId == "side-open" }.isOpen)
    }

    // ── Quote actions ───────────────────────────────────────────────────────

    @Test
    fun quoteInCurrentChat_setsQuoteTextAndRequestsComposerFocus() = runTest {
        val repository = newRepository(listOf(mainDto()))
        val vm = createViewModel(repository = repository)
        val focusBefore = vm.uiState.value.composerFocusRequestId

        vm.quoteInCurrentChat("a\nb")

        assertEquals("a\nb", vm.uiState.value.quoteText)
        assertTrue(vm.uiState.value.composerFocusRequestId > focusBefore)
    }

    @Test
    fun quoteInSideChat_fromMain_createsSideChat_storesPendingQuoteAndEmitsOpenRequest() = runTest {
        val repository = newRepository(listOf(mainDto()))
        coEvery { api.createSession("/test", null, any()) } returns sideChatDto("side-new")
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)

        vm.quoteInSideChat("quoted text")
        advanceUntilIdle()

        assertEquals(listOf("side-new"), requests)
        coVerify(exactly = 1) { api.createSession("/test", null, any()) }
        assertEquals("quoted text", sideChatState.consumePendingQuote(endpoint, "side-new"))
        assertEquals("", vm.uiState.value.quoteText)
        coVerify(exactly = 0) { api.sendMessageAsync(any(), any(), any(), any()) }
    }

    @Test
    fun quoteInSideChat_oversizedSelection_pendingQuoteCarriesTruncationFlag() = runTest {
        val repository = newRepository(listOf(mainDto()))
        coEvery { api.createSession("/test", null, any()) } returns sideChatDto("side-new")
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)
        val overlong = "x".repeat(MAX_QUOTE_CHARS + 120)

        vm.quoteInSideChat(overlong)
        advanceUntilIdle()

        assertEquals(listOf("side-new"), requests)
        val entry = sideChatState.consumePendingQuoteEntry(endpoint, "side-new")
        assertEquals(MAX_QUOTE_CHARS, entry?.text?.length)
        assertTrue(entry?.truncated == true)
    }

    @Test
    fun quoteInSideChat_fromSideChat_setsOwnQuoteWithoutCreatingOrOpeningAnother() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val vm = createViewModel(sessionId = "side-a", repository = repository)
        val requests = collectOpenRequests(vm)
        val focusBefore = vm.uiState.value.composerFocusRequestId

        vm.quoteInSideChat("quoted line")

        assertEquals("quoted line", vm.uiState.value.quoteText)
        assertTrue(vm.uiState.value.composerFocusRequestId > focusBefore)
        advanceUntilIdle()
        assertTrue(requests.isEmpty())
        coVerify(exactly = 0) { api.createSession(any(), any(), any()) }
        assertNull(sideChatState.consumePendingQuote(endpoint, "side-a"))
        coVerify(exactly = 0) { api.sendMessageAsync(any(), any(), any(), any()) }
    }

    // ── Side-chat session state ─────────────────────────────────────────────

    @Test
    fun sideChatSessionLoad_isWritableAndRegisteredOpen_withMainChatResolved() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val vm = createViewModel(sessionId = "side-a", repository = repository)

        val session = vm.uiState.value.session
        assertTrue(session?.isSidechat == true)
        assertFalse(session?.isSubagent == true)
        assertTrue(sideChatState.isSideChat(endpoint, "side-a"))
        assertFalse(sideChatState.isHidden(endpoint, "side-a"))
        assertEquals(MAIN_ID, sideChatState.mainIdFor(endpoint, "side-a"))
        assertEquals("side-a", sideChatState.activeFor(endpoint, MAIN_ID))
        assertEquals(MAIN_ID, vm.mainChat.value?.sessionId)
    }

    @Test
    fun sideChatSessionUpdate_registersSideChatFromRepositoryState() = runTest {
        val plainChild = sessionDto(id = "side-a", parentID = MAIN_ID, title = "Side chat")
        val repository = newRepository(listOf(mainDto(), plainChild))
        val vm = createViewModel(sessionId = "side-a", repository = repository)
        assertFalse(sideChatState.isSideChat(endpoint, "side-a"))

        repository.acceptEvent(
            OpenCodeEvent.SessionUpdated(SessionMapper.mapToDomain(sideChatDto("side-a"))),
        )
        advanceUntilIdle()

        assertTrue(vm.uiState.value.session?.isSidechat == true)
        assertTrue(sideChatState.isSideChat(endpoint, "side-a"))
        assertFalse(sideChatState.isHidden(endpoint, "side-a"))
        assertEquals(MAIN_ID, sideChatState.mainIdFor(endpoint, "side-a"))
    }

    @Test
    fun subagentsFlow_excludesSideChatChild() = runTest {
        val repository = newRepository(
            listOf(
                mainDto(),
                sideChatDto("side-a"),
                sessionDto(id = "sub-1", parentID = MAIN_ID, title = "Subagent", metadata = null),
            ),
        )
        val vm = createViewModel(repository = repository)
        val emissions = mutableListOf<List<ChatViewModel.SubagentStatus>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.subagents.collect { emissions += it }
        }
        advanceUntilIdle()

        val latest = emissions.lastOrNull().orEmpty()
        assertEquals(listOf("sub-1"), latest.map { it.sessionId })
    }

    @Test
    fun sendMessage_inSideChatTab_requestsTitleOnce() = runTest {
        val repository = newRepository(
            listOf(mainDto(), sideChatDto("side-a", title = "Side chat")),
        )
        coEvery { api.sendMessageAsync("side-a", any(), "/test", null) } returns Unit
        coEvery { api.getMessages("side-a", 1, null, "/test", null) } returns
            listOf(messageWrapper("m1", "side-a"))
        coEvery { api.updateSession("side-a", any(), "/test", null) } returns
            sideChatDto("side-a", title = "Side chat")
        val vm = createViewModel(sessionId = "side-a", repository = repository)

        vm.updateInput("first")
        assertTrue(vm.sendMessage())
        runCurrent()
        vm.updateInput("")
        advanceUntilIdle()

        assertEquals("", vm.uiState.value.inputText)
        coVerify(exactly = 1) { api.sendMessageAsync("side-a", any(), "/test", null) }
        coVerify(exactly = 1) {
            api.updateSession("side-a", UpdateSessionRequest(title = ""), "/test", null)
        }

        repository.acceptEvent(OpenCodeEvent.SessionStatusChanged("side-a", SessionStatus.Idle))
        advanceUntilIdle()
        vm.updateInput("second")
        assertTrue(vm.sendMessage())
        runCurrent()
        vm.updateInput("")
        advanceUntilIdle()

        coVerify(exactly = 1) {
            api.updateSession("side-a", UpdateSessionRequest(title = ""), "/test", null)
        }
    }

    @Test
    fun pendingQuoteForSideChat_isConsumedOnInit_intoQuoteTextWithFocusRequest() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val state = newSideChatState()
        state.putPendingQuote(endpoint, "side-a", "pending quote")
        val vm = createViewModel(sessionId = "side-a", repository = repository, sideChatState = state)

        assertEquals("pending quote", vm.uiState.value.quoteText)
        assertTrue(vm.uiState.value.composerFocusRequestId > 0)
        assertNull(state.consumePendingQuote(endpoint, "side-a"))
    }

    @Test
    fun pendingQuoteForSideChat_isConsumedWhenSideChatTabBecomesActive() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val vm = createViewModel(sessionId = "side-a", repository = repository)
        val focusBefore = vm.uiState.value.composerFocusRequestId
        sideChatState.putPendingQuote(endpoint, "side-a", "late quote")

        vm.markAsRead()

        assertEquals("late quote", vm.uiState.value.quoteText)
        assertTrue(vm.uiState.value.composerFocusRequestId > focusBefore)
        assertNull(sideChatState.consumePendingQuote(endpoint, "side-a"))
    }

    @Test
    fun pendingQuoteForSideChat_truncated_restoresTruncationIndicatorAndFocus() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val state = newSideChatState()
        state.putPendingQuote(endpoint, "side-a", "bounded", truncated = true)

        val vm = createViewModel(sessionId = "side-a", repository = repository, sideChatState = state)

        assertEquals("bounded", vm.uiState.value.quoteText)
        assertTrue(vm.uiState.value.quoteTruncated)
        assertTrue(vm.uiState.value.composerFocusRequestId > 0)
    }

    @Test
    fun pendingFocusForSideChat_isConsumedWhenExistingTabBecomesActive() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val vm = createViewModel(sessionId = "side-a", repository = repository)
        val focusBefore = vm.uiState.value.composerFocusRequestId
        sideChatState.requestPendingInputFocus(endpoint, "side-a")

        vm.markAsRead()

        assertEquals(focusBefore + 1, vm.uiState.value.composerFocusRequestId)
        assertFalse(sideChatState.consumePendingInputFocus(endpoint, "side-a"))
    }

    @Test
    fun pendingFocusForRecreatedSideChatTab_isConsumedOnInit() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val state = newSideChatState()
        state.requestPendingInputFocus(endpoint, "side-a")

        val vm = createViewModel(sessionId = "side-a", repository = repository, sideChatState = state)

        assertTrue(vm.uiState.value.composerFocusRequestId > 0)
        assertFalse(state.consumePendingInputFocus(endpoint, "side-a"))
    }

    @Test
    fun closeAndReopenSideChat_updatesOpenStateAndEmitsOpenRequest() = runTest {
        val repository = newRepository(listOf(mainDto(), sideChatDto("side-a")))
        val vm = createViewModel(repository = repository)
        val requests = collectOpenRequests(vm)

        vm.closeSideChat("side-a")
        advanceUntilIdle()
        assertTrue(sideChatState.isHidden(endpoint, "side-a"))
        assertFalse(vm.sideChats.value.first { it.sessionId == "side-a" }.isOpen)
        assertTrue(requests.isEmpty())

        vm.reopenSideChat("side-a")
        advanceUntilIdle()
        assertFalse(sideChatState.isHidden(endpoint, "side-a"))
        assertEquals("side-a", sideChatState.activeFor(endpoint, MAIN_ID))
        assertEquals(listOf("side-a"), requests)
        assertTrue(vm.sideChats.value.first { it.sessionId == "side-a" }.isOpen)
    }

    // ── Helpers ─────────────────────────────────────────────────────────────

    private suspend fun TestScope.newRepository(
        sessions: List<SessionDto>,
        statuses: Map<String, SessionStatusDto> = emptyMap(),
    ): SessionRepositoryImpl {
        sessions.forEach { sessionDtos[it.id] = it }
        coEvery { api.listSessions(any(), any(), any(), any(), any(), any(), any(), any()) } returns sessions
        coEvery { api.getSessionStatuses(any(), any()) } returns statuses
        val repository = SessionRepositoryImpl(
            workspaceClient,
            MessageMapper(),
            dispatcher = StandardTestDispatcher(testScheduler),
        )
        repository.refresh()
        advanceUntilIdle()
        return repository
    }

    private fun TestScope.newSideChatState(): SideChatState = SideChatState(
        settingsDataStore,
        CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
    )

    private fun TestScope.createViewModel(
        sessionId: String = MAIN_ID,
        repository: SessionRepositoryImpl,
        sideChatState: SideChatState = newSideChatState(),
    ): ChatViewModel {
        this@ChatViewModelSideChatTest.sideChatState = sideChatState
        val fileRepository = FileRepositoryFactory.create(workspaceClient)
        val vm = ChatViewModel(
            savedStateHandle = SavedStateHandle(mapOf(Screen.Chat.ARG_SESSION_ID to sessionId)),
            workspaceClient = workspaceClient,
            sessionRepository = repository,
            uploadCoordinator = UploadCoordinator(
                scope = CoroutineScope(Dispatchers.Main),
                repositoryFactory = { fileRepository },
            ),
            settingsDataStore = settingsDataStore,
            hapticFeedback = hapticFeedback,
            sideChatState = sideChatState,
        )
        advanceUntilIdle()
        return vm
    }

    private fun TestScope.collectOpenRequests(vm: ChatViewModel): MutableList<String> {
        val requests = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.openSideChatRequests.collect { requests += it }
        }
        return requests
    }

    private fun sessionDto(
        id: String,
        title: String = id,
        parentID: String? = null,
        updatedAt: Long = 1L,
        metadata: JsonObject? = null,
    ): SessionDto = SessionDto(
        id = id,
        projectID = "project-1",
        directory = "/test",
        parentID = parentID,
        title = title,
        version = "1.0",
        time = TimeDto(created = 1L, updated = updatedAt),
        metadata = metadata,
    )

    private fun mainDto(id: String = MAIN_ID): SessionDto = sessionDto(
        id = id,
        title = "Main chat",
        updatedAt = 10L,
    )

    private fun sideChatDto(
        id: String,
        parentID: String = MAIN_ID,
        title: String = "Side chat",
        updatedAt: Long = 100L,
    ): SessionDto = sessionDto(
        id = id,
        title = title,
        parentID = parentID,
        updatedAt = updatedAt,
        metadata = JsonObject(mapOf("sidechat" to JsonPrimitive(true))),
    )

    private fun messageWrapper(id: String, sessionId: String): MessageWrapperDto = MessageWrapperDto(
        info = MessageInfoDto(
            id = id,
            sessionID = sessionId,
            time = MessageTimeDto(created = 1L),
            role = "user",
            model = ModelRefDto(providerID = "p", modelID = "m"),
            agent = "build",
        ),
        parts = listOf(
            PartDto(
                id = "part-$id",
                sessionID = sessionId,
                messageID = id,
                type = "text",
                text = "hello",
            ),
        ),
    )

    private companion object {
        const val MAIN_ID = "session-1"
    }
}

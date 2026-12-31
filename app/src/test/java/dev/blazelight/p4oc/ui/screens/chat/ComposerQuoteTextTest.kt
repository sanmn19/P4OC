package dev.blazelight.p4oc.ui.screens.chat

import androidx.lifecycle.SavedStateHandle
import dev.blazelight.p4oc.core.datastore.ChatSettings
import dev.blazelight.p4oc.core.datastore.NotificationSettings
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.datastore.VisualSettings
import dev.blazelight.p4oc.core.haptic.HapticFeedback
import dev.blazelight.p4oc.core.log.AppLog
import dev.blazelight.p4oc.core.network.ConnectionState
import dev.blazelight.p4oc.core.network.OpenCodeApi
import dev.blazelight.p4oc.data.files.FileRepositoryFactory
import dev.blazelight.p4oc.data.remote.dto.SendMessageRequest
import dev.blazelight.p4oc.data.remote.mapper.MessageMapper
import dev.blazelight.p4oc.data.server.ActiveServerApiProvider
import dev.blazelight.p4oc.data.session.SessionRepositoryImpl
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.IOException

class ComposerQuoteTextTest {

    @Test
    fun formatQuotedPrompt_prefixesEveryQuoteLineAndSeparatesTextWithBlankLine() {
        assertEquals("> a\n> b\n\nhi", formatQuotedPrompt("a\nb", "hi"))
    }

    @Test
    fun formatQuotedPrompt_blankTextReturnsQuotedBlockOnly() {
        assertEquals("> a", formatQuotedPrompt("a", ""))
        assertEquals("> a", formatQuotedPrompt("a", "   "))
    }

    @Test
    fun formatQuotedPrompt_blankQuoteReturnsPlainText() {
        assertEquals("hi", formatQuotedPrompt("", "hi"))
        assertEquals("hi", formatQuotedPrompt("  ", "hi"))
    }

    @Test
    fun normalizeQuoteSelection_trimsOuterWhitespace() {
        assertEquals("hello\nworld", normalizeQuoteSelection("\n  hello\nworld  \n\n"))
        assertEquals("", normalizeQuoteSelection("   \n\n "))
    }

    @Test
    fun normalizeQuoteSelection_boundsToMaxQuoteChars() {
        val overlong = "x".repeat(MAX_QUOTE_CHARS + 250)

        assertEquals(MAX_QUOTE_CHARS, normalizeQuoteSelection(overlong).length)
        assertEquals(MAX_QUOTE_CHARS, normalizeQuoteSelection("  $overlong  ").length)
        assertEquals(MAX_QUOTE_CHARS, MAX_QUOTE_CHARS)
    }

    @Test
    fun isQuoteTruncated_onlyTrueWhenTrimmedSelectionExceedsLimit() {
        assertFalse(isQuoteTruncated("x".repeat(MAX_QUOTE_CHARS)))
        assertFalse(isQuoteTruncated("  " + "x".repeat(MAX_QUOTE_CHARS) + "  "))
        assertTrue(isQuoteTruncated("x".repeat(MAX_QUOTE_CHARS + 1)))
        assertTrue(isQuoteTruncated("  " + "x".repeat(MAX_QUOTE_CHARS + 1) + "  "))
    }

    @Test
    fun composerHasContent_countsTextAttachmentsAndQuote() {
        assertTrue(composerHasContent("", 0, "> a"))
        assertFalse(composerHasContent("", 0, ""))
        assertTrue(composerHasContent("hi", 0, ""))
        assertTrue(composerHasContent("", 1, ""))
        assertFalse(composerHasContent("   ", 0, "   "))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModelComposerQuoteTextTest {

    @get:Rule
    val mainDispatcherRule = ComposerQuoteMainDispatcherRule()

    private lateinit var messageMapper: MessageMapper
    private lateinit var settingsDataStore: SettingsDataStore
    private lateinit var api: OpenCodeApi
    private lateinit var workspaceClient: WorkspaceClient
    private lateinit var hapticFeedback: HapticFeedback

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

        messageMapper = MessageMapper()
        settingsDataStore = mockk()
        api = mockk(relaxed = true)
        workspaceClient = WorkspaceClient(
            workspace = Workspace(
                server = ServerRef.fromEndpointKey("http://test.local"),
                directory = "/test",
            ),
            generation = ServerGeneration(0L),
            apiProvider = ActiveServerApiProvider { _, _ -> api },
            connectionState = MutableStateFlow(ConnectionState.Disconnected),
        )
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
        every { settingsDataStore.hiddenSideChats } returns flowOf(emptySet())
        coEvery { settingsDataStore.setSideChatHidden(any(), any(), any()) } returns Unit
        coEvery { settingsDataStore.getSelectedAgentForSession(any()) } returns null
        coEvery { settingsDataStore.setSelectedAgentForSession(any(), any()) } returns Unit
        coEvery { settingsDataStore.getComposerSelectionForSession(any(), any()) } returns null

        hapticFeedback = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        unmockkObject(AppLog)
    }

    @Test
    fun setQuote_persistsInSavedStateHandleAcrossRecreatedViewModel() = runTest {
        val savedStateHandle = SavedStateHandle(mapOf(Screen.Chat.ARG_SESSION_ID to "session-1"))
        val vm = createViewModel(savedStateHandle)

        vm.setQuote("  quoted line one\nquoted line two  ")

        assertEquals("quoted line one\nquoted line two", vm.uiState.value.quoteText)
        assertEquals("quoted line one\nquoted line two", savedStateHandle.get<String>("chat_quote_text"))

        val recreated = createViewModel(savedStateHandle)

        assertEquals("quoted line one\nquoted line two", recreated.uiState.value.quoteText)
    }

    @Test
    fun removeQuote_clearsStateAndPersistedKey() = runTest {
        val savedStateHandle = SavedStateHandle(mapOf(Screen.Chat.ARG_SESSION_ID to "session-1"))
        val vm = createViewModel(savedStateHandle)
        vm.setQuote("quoted")

        vm.removeQuote()

        assertEquals("", vm.uiState.value.quoteText)
        assertFalse(vm.uiState.value.quoteTruncated)
        assertNull(savedStateHandle.get<String>("chat_quote_text"))
        assertNull(savedStateHandle.get<Boolean>("chat_quote_truncated"))
    }

    @Test
    fun setQuote_oversizedSelection_setsAndPersistsTruncationIndicator() = runTest {
        val savedStateHandle = SavedStateHandle(mapOf(Screen.Chat.ARG_SESSION_ID to "session-1"))
        val vm = createViewModel(savedStateHandle)

        vm.setQuote("  " + "x".repeat(MAX_QUOTE_CHARS + 25) + "  ")

        assertEquals(MAX_QUOTE_CHARS, vm.uiState.value.quoteText.length)
        assertTrue(vm.uiState.value.quoteTruncated)
        assertEquals(true, savedStateHandle.get<Boolean>("chat_quote_truncated"))

        val recreated = createViewModel(savedStateHandle)
        assertTrue(recreated.uiState.value.quoteTruncated)
        assertEquals(MAX_QUOTE_CHARS, recreated.uiState.value.quoteText.length)

        recreated.setQuote("short")
        assertFalse(recreated.uiState.value.quoteTruncated)
        assertNull(savedStateHandle.get<Boolean>("chat_quote_truncated"))
    }

    @Test
    fun sendMessage_quoteOnly_sendsQuotedTextPartAndClearsQuoteOnSuccess() = runTest {
        val request = slot<SendMessageRequest>()
        coEvery { api.sendMessageAsync(any(), capture(request), any(), null) } returns Unit
        val savedStateHandle = SavedStateHandle(mapOf(Screen.Chat.ARG_SESSION_ID to "session-1"))
        val vm = createViewModel(savedStateHandle)
        vm.setQuote("a\nb")

        assertTrue(vm.sendMessage())
        advanceUntilIdle()

        assertEquals("> a\n> b", request.captured.parts.single().text)
        assertEquals("", vm.uiState.value.quoteText)
        assertNull(savedStateHandle.get<String>("chat_quote_text"))
    }

    @Test
    fun sendMessage_quoteWithSlashText_sendsPromptInsteadOfRunningCommand() = runTest {
        val request = slot<SendMessageRequest>()
        coEvery { api.sendMessageAsync(any(), capture(request), any(), null) } returns Unit
        val savedStateHandle = SavedStateHandle(mapOf(Screen.Chat.ARG_SESSION_ID to "session-1"))
        val vm = createViewModel(savedStateHandle)
        vm.setQuote("quoted")
        vm.updateInput("/compact")

        assertTrue(vm.sendMessage())
        advanceUntilIdle()

        assertEquals("> quoted\n\n/compact", request.captured.parts.single().text)
        coVerify(exactly = 0) { api.executeCommand(any(), any(), any(), any()) }
    }

    @Test
    fun sendMessage_failure_retainsQuoteAndPersistedKey() = runTest {
        coEvery { api.sendMessageAsync(any(), any(), any(), null) } throws IOException("boom")
        val savedStateHandle = SavedStateHandle(mapOf(Screen.Chat.ARG_SESSION_ID to "session-4"))
        val vm = createViewModel(savedStateHandle)
        vm.setQuote("quoted")
        vm.updateInput("hi")

        assertTrue(vm.sendMessage())
        advanceUntilIdle()

        assertEquals("quoted", vm.uiState.value.quoteText)
        assertEquals("quoted", savedStateHandle.get<String>("chat_quote_text"))
        assertNotNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.isSending)
    }

    private fun TestScope.createViewModel(savedStateHandle: SavedStateHandle): ChatViewModel {
        val sessionRepository = SessionRepositoryImpl(
            workspaceClient,
            messageMapper,
            dispatcher = StandardTestDispatcher(mainDispatcherRule.dispatcher.scheduler),
        )
        val fileRepository = FileRepositoryFactory.create(workspaceClient)
        return ChatViewModel(
            savedStateHandle = savedStateHandle,
            workspaceClient = workspaceClient,
            sessionRepository = sessionRepository,
            uploadCoordinator = UploadCoordinator(
                scope = CoroutineScope(Dispatchers.Main),
                repositoryFactory = { fileRepository },
            ),
            settingsDataStore = settingsDataStore,
            hapticFeedback = hapticFeedback,
            sideChatState = dev.blazelight.p4oc.data.sidechat.SideChatState(
                settingsDataStore,
                backgroundScope,
            ),
        ).also { advanceUntilIdle() }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ComposerQuoteMainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher()
) : TestWatcher() {
    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}

package dev.blazelight.p4oc.ui.screens.chat.miniagent

import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.MessageInfoDto
import dev.blazelight.p4oc.data.remote.dto.MessageTimeDto
import dev.blazelight.p4oc.data.remote.dto.MessageWrapperDto
import dev.blazelight.p4oc.data.remote.dto.PartDto
import dev.blazelight.p4oc.data.remote.dto.SendMessageRequest
import dev.blazelight.p4oc.data.remote.dto.SessionDto
import dev.blazelight.p4oc.data.remote.dto.SessionModelDto
import dev.blazelight.p4oc.data.remote.dto.TimeDto
import dev.blazelight.p4oc.data.workspace.SessionWorkspaceClient
import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.ui.components.chat.QuoteHighlightRange
import dev.blazelight.p4oc.ui.components.chat.QuoteSelection
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class MiniAgentManagerTest {
    private val key = MiniAgentSessionKey("https://server.example:4096", "parent-1")
    private val testJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private class PersistStore {
        var stored: String? = null
    }

    private fun TestScope.manager(
        store: PersistStore,
        initial: String? = store.stored,
    ): MiniAgentManager {
        val settings = mockk<SettingsDataStore>()
        every { settings.miniAgentStateJson } returns flowOf(initial)
        coEvery { settings.updateMiniAgentStateJson(any()) } answers {
            store.stored = firstArg()
        }
        return MiniAgentManager(
            settingsDataStore = settings,
            json = testJson,
            scope = this,
            clock = { 1000L },
            pollDelay = { },
        )
    }

    @Test
    fun `open compose creates thread, reuses matching selection, and retains state across tab views`() = runTest {
        val store = PersistStore()
        val manager = manager(store)
        advanceUntilIdle()
        val selection = QuoteSelection(text = "  hello world  ", anchorKey = "msg:1:part:p1", start = 10, end = 27)

        manager.openCompose(key, selection)
        val opened = manager.state(key).value.openThread
        assertNotNull(opened)
        assertEquals("hello world", opened!!.quote)
        assertEquals("msg:1:part:p1", opened.anchorKey)
        assertEquals(12, opened.quoteStart)
        assertEquals(23, opened.quoteEnd)
        assertTrue(opened.isFreshCompose)

        manager.updateDraft(key, opened.id, "What does this mean?")
        manager.updateScroll(opened.id, MiniAgentScroll(index = 4, offset = 27))
        manager.close(key)
        assertNull(manager.state(key).value.openThread)

        // A recreated ViewModel/tab calls state(key) and scrollFor(id) on the same app-lifetime manager.
        val recreatedTabState = manager.state(key).value
        val thread = recreatedTabState.threads.single()
        assertEquals("What does this mean?", thread.draft)
        assertEquals(MiniAgentScroll(index = 4, offset = 27), manager.scrollFor(thread.id))
        manager.openThread(key, thread.id)
        assertEquals(thread.id, manager.state(key).value.openThreadId)

        manager.openCompose(key, selection.copy(text = "hello world", start = 12, end = 23))
        val afterReuse = manager.state(key).value
        assertEquals(1, afterReuse.threads.size)
        assertEquals(thread.id, afterReuse.openThreadId)
        assertEquals("What does this mean?", afterReuse.openThread?.draft)
    }

    @Test
    fun `sending creates hidden sidechat ask session and appends the reply`() = runTest {
        val store = PersistStore()
        val manager = manager(store)
        advanceUntilIdle()
        val client = mockAskClient()
        val created = slot<CreateSessionRequest>()
        coEvery { client.createSession(capture(created)) } returns askSessionDto()
        val sent = mutableListOf<SendMessageRequest>()
        val sentSlot = slot<SendMessageRequest>()
        coEvery { client.sendMessageAsync("ask-1", capture(sentSlot)) } answers { sent += sentSlot.captured }

        manager.openCompose(key, QuoteSelection("hello\nworld", "anchor", 0, 11))
        val threadId = manager.state(key).value.openThreadId!!
        manager.updateDraft(key, threadId, "  What is this?  ")
        manager.send(client, key, threadId)
        assertEquals("What is this?", manager.state(key).value.openThread?.pendingQuestion)
        advanceUntilIdle()

        val request = created.captured
        assertEquals("parent-1", request.parentID)
        assertEquals("Ask: hello", request.title)
        assertEquals("build", request.agent)
        assertEquals("prov", request.model?.providerID)
        assertEquals("m1", request.model?.id)
        assertTrue(request.metadata?.get("sidechat")?.jsonPrimitive?.content == "true")
        assertTrue(request.metadata?.get("askThread")?.jsonPrimitive?.content == "true")
        assertEquals("keep", request.metadata?.get("existing")?.jsonPrimitive?.content)

        val firstPrompt = sent.single().parts.single().text.orEmpty()
        assertTrue(firstPrompt.contains("Quoted passage:\n> hello\n> world\n"))
        assertTrue(firstPrompt.contains("Question:\nWhat is this?"))
        assertFalse(firstPrompt.contains("Earlier in this mini thread"))

        val state = manager.state(key).value
        val thread = state.openThread!!
        assertEquals(MiniAgentStatus.Ready, thread.status)
        assertEquals("", thread.draft)
        assertEquals(
            listOf(
                MiniAgentMessage(MiniAgentRole.User, "What is this?"),
                MiniAgentMessage(MiniAgentRole.Assistant, "First answer"),
            ),
            thread.messages,
        )
        coVerify(exactly = 1) { client.getSession("parent-1") }
    }

    @Test
    fun `follow up reuses child session and restores persisted thread and layout`() = runTest {
        val store = PersistStore()
        val manager = manager(store)
        advanceUntilIdle()
        val client = mockAskClient()
        coEvery { client.createSession(any()) } returns askSessionDto()
        val sent = mutableListOf<SendMessageRequest>()
        val sentSlot = slot<SendMessageRequest>()
        coEvery { client.sendMessageAsync("ask-1", capture(sentSlot)) } answers { sent += sentSlot.captured }
        coEvery { client.getMessages("ask-1", null) } returnsMany listOf(
            emptyList(),
            listOf(userDto("u1", "first prompt"), assistantDto("a1", "First answer")),
            listOf(
                userDto("u1", "first prompt"),
                assistantDto("a1", "First answer"),
            ),
            listOf(
                userDto("u1", "first prompt"),
                assistantDto("a1", "First answer"),
                userDto("u2", "second prompt"),
                assistantDto("a2", "Second answer"),
            ),
        )

        manager.openCompose(key, QuoteSelection("hello", "anchor", 0, 5))
        val threadId = manager.state(key).value.openThreadId!!
        manager.updateDraft(key, threadId, "First?")
        manager.send(client, key, threadId)
        advanceUntilIdle()

        manager.updateLayout(key, threadId, MiniAgentLayout(x = 12f, y = 34f, width = 300f, height = 280f))
        manager.updateDraft(key, threadId, "Second?")
        manager.send(client, key, threadId)
        advanceUntilIdle()

        assertEquals(2, sent.size)
        val followUp = sent[1].parts.single().text.orEmpty()
        assertTrue(followUp.contains("Quoted passage:\n> hello\n"))
        assertTrue(followUp.contains("Question:\nSecond?"))
        coVerify(exactly = 1) { client.createSession(any()) }
        val thread = manager.state(key).value.openThread!!
        assertEquals(4, thread.messages.size)
        assertEquals("Second answer", thread.messages.last().text)
        assertEquals(MiniAgentLayout(12f, 34f, 300f, 280f), thread.layout)

        // New manager instance simulates an app restart: persisted messages/layout/open state return.
        val restored = manager(store, initial = store.stored)
        advanceUntilIdle()
        val restoredState = restored.state(key).value
        val restoredThread = restoredState.openThread
        assertNotNull(restoredThread)
        assertEquals(thread.id, restoredThread!!.id)
        assertEquals(4, restoredThread.messages.size)
        assertEquals("Second answer", restoredThread.messages.last().text)
        assertEquals(MiniAgentLayout(12f, 34f, 300f, 280f), restoredThread.layout)
        assertEquals("anchor", restoredThread.anchorKey)
        assertEquals(0, restoredThread.quoteStart)
        assertEquals(5, restoredThread.quoteEnd)
    }

    @Test
    fun `failed turn restores the question in the draft and reports a readable error`() = runTest {
        val store = PersistStore()
        val manager = manager(store)
        advanceUntilIdle()
        val client = mockk<SessionWorkspaceClient>(relaxed = true)
        coEvery { client.getSession("parent-1") } throws IOException("socket down")

        manager.openCompose(key, QuoteSelection("hello", "anchor", 0, 5))
        val threadId = manager.state(key).value.openThreadId!!
        manager.updateDraft(key, threadId, "Will this fail?")
        manager.send(client, key, threadId)
        advanceUntilIdle()

        val thread = manager.state(key).value.openThread!!
        assertFalse(thread.isWaiting)
        assertEquals("Will this fail?", thread.draft)
        val connectionError = "Couldn't reach the mini agent. Check the connection and try again."
        assertEquals(connectionError, thread.errorMessage)
        assertEquals(
            MiniAgentStatus.Failed(connectionError, "Will this fail?"),
            thread.status,
        )

        manager.updateDraft(key, threadId, "Will this fail? Again")
        assertEquals(MiniAgentStatus.Ready, manager.state(key).value.openThread?.status)
        assertEquals("Will this fail? Again", manager.state(key).value.openThread?.draft)
    }

    @Test
    fun `prompt, title, and reply extraction match the desktop contract`() {
        val history = listOf(
            MiniAgentMessage(MiniAgentRole.User, "Earlier question"),
            MiniAgentMessage(MiniAgentRole.Assistant, "Earlier answer"),
        )
        val first = buildMiniAgentPrompt("line1\nline2", history, "  Why?  ", hasChild = false)
        assertTrue(first.contains("> line1\n> line2\n"))
        val historyBlock = "Earlier in this mini thread:\nUser: Earlier question\n\n" +
            "Assistant: Earlier answer\n\n"
        assertTrue(first.contains(historyBlock))
        assertTrue(first.endsWith("Question:\nWhy?"))

        val follow = buildMiniAgentPrompt("line1", history, "More?", hasChild = true, followQuote = "excerpt")
        assertFalse(follow.contains("Earlier in this mini thread"))
        assertTrue(follow.contains("Quoted from this mini thread"))
        assertTrue(follow.contains("> excerpt\n"))

        assertEquals("Ask: " + "x".repeat(60) + "…", miniAgentTitle("x".repeat(80)))
        assertEquals("Ask", miniAgentTitle("   "))

        val wrappers = listOf(
            MessageWithParts(
                assistantMessage(id = "a1", created = 1, completed = 2),
                listOf(
                    Part.Text("t1", "ask-1", "a1", "First"),
                    Part.Text("t2", "ask-1", "a1", "ignored", synthetic = true),
                    Part.Reasoning("r1", "ask-1", "a1", "hidden"),
                ),
            ),
            MessageWithParts(
                assistantMessage(id = "a2", created = 3, completed = 4),
                listOf(Part.Text("t3", "ask-1", "a2", "Second")),
            ),
        )
        assertEquals("First\n\nSecond", extractMiniAgentReply(wrappers))
        val noReply = wrappers.take(1).map { it.copy(parts = it.parts.drop(1)) }
        assertNull(extractMiniAgentReply(noReply))
    }

    @Test
    fun `imported server threads keep all highlight ranges, dedupe, and survive restart`() = runTest {
        val store = PersistStore()
        val manager = manager(store)
        advanceUntilIdle()
        val imported = MiniAgentImportedThread(
            sourceKey = "desktop:4:123",
            quote = "Heads vs head size expressivity",
            askSessionId = "ask-4",
            createdAt = 123L,
            messages = listOf(
                MiniAgentMessage(MiniAgentRole.User, "What does this mean?"),
                MiniAgentMessage(MiniAgentRole.Assistant, "It compares head count and head size."),
            ),
            highlights = listOf(
                QuoteHighlightRange("anchor-heading", 3, 34),
                QuoteHighlightRange("anchor-paragraph", 0, 52),
            ),
            revision = "rev-1",
        )

        manager.importServerThreads(key, listOf(imported))
        advanceUntilIdle()

        val state = manager.state(key).value
        assertNull(state.openThreadId)
        val thread = state.threads.single()
        assertEquals("Heads vs head size expressivity", thread.quote)
        assertEquals("anchor-heading", thread.anchorKey)
        assertEquals(3, thread.quoteStart)
        assertEquals(34, thread.quoteEnd)
        assertEquals(
            listOf(
                PersistedMiniAgentHighlight("anchor-heading", 3, 34),
                PersistedMiniAgentHighlight("anchor-paragraph", 0, 52),
            ),
            thread.highlights,
        )
        assertEquals(
            listOf(
                MiniAgentMessage(MiniAgentRole.User, "What does this mean?"),
                MiniAgentMessage(MiniAgentRole.Assistant, "It compares head count and head size."),
            ),
            thread.messages,
        )
        val saved = store.stored.orEmpty()
        assertTrue(saved.contains("desktop:4:123"))
        assertTrue(saved.contains("ask-4"))

        manager.importServerThreads(key, listOf(imported))
        advanceUntilIdle()
        assertEquals(1, manager.state(key).value.threads.size)

        val restored = manager(store, initial = store.stored)
        advanceUntilIdle()
        val restoredThread = restored.state(key).value.threads.single()
        assertEquals(2, restoredThread.highlights.size)
        assertEquals("anchor-paragraph", restoredThread.highlights[1].anchorKey)
        assertEquals(2, restoredThread.messages.size)
    }

    @Test
    fun `updated server thread refreshes messages and highlights while preserving local state`() = runTest {
        val store = PersistStore()
        val manager = manager(store)
        advanceUntilIdle()
        val first = MiniAgentImportedThread(
            sourceKey = "desktop:4:123",
            quote = "Heads vs head size expressivity",
            askSessionId = "ask-4",
            createdAt = 123L,
            messages = listOf(
                MiniAgentMessage(MiniAgentRole.User, "Old question"),
                MiniAgentMessage(MiniAgentRole.Assistant, "Old answer"),
            ),
            highlights = listOf(
                QuoteHighlightRange("anchor-heading", 3, 34),
                QuoteHighlightRange("anchor-paragraph", 0, 52),
            ),
            revision = "rev-1",
        )
        manager.importServerThreads(key, listOf(first))
        advanceUntilIdle()
        val threadId = manager.state(key).value.threads.single().id
        manager.openThread(key, threadId)
        manager.updateDraft(key, threadId, "local draft")
        manager.updateLayout(key, threadId, MiniAgentLayout(12f, 34f, 300f, 280f))

        val changed = first.copy(
            messages = first.messages + listOf(
                MiniAgentMessage(MiniAgentRole.User, "New question"),
                MiniAgentMessage(MiniAgentRole.Assistant, "New answer"),
            ),
            highlights = listOf(QuoteHighlightRange("anchor-heading", 3, 34)),
            revision = "rev-2",
        )
        assertEquals(
            setOf("desktop:4:123"),
            manager.pendingServerRevisions(key, mapOf("desktop:4:123" to "rev-2")),
        )
        manager.importServerThreads(key, listOf(changed))
        advanceUntilIdle()

        val state = manager.state(key).value
        val updated = state.openThread!!
        assertEquals(1, state.threads.size)
        assertEquals(threadId, updated.id)
        assertEquals(4, updated.messages.size)
        assertEquals("New answer", updated.messages.last().text)
        assertEquals(listOf(PersistedMiniAgentHighlight("anchor-heading", 3, 34)), updated.highlights)
        assertEquals("local draft", updated.draft)
        assertEquals(MiniAgentLayout(12f, 34f, 300f, 280f), updated.layout)
        assertTrue(store.stored.orEmpty().contains("\"serverRevision\":\"rev-2\""))
    }

    private fun assistantMessage(id: String, created: Long, completed: Long): Message.Assistant =
        Message.Assistant(
            id = id,
            sessionID = "ask-1",
            createdAt = created,
            completedAt = completed,
            parentID = "u1",
            providerID = "p",
            modelID = "m",
            mode = "",
            agent = "",
            cost = 0.0,
            tokens = dev.blazelight.p4oc.domain.model.TokenUsage(0, 0),
        )

    private fun TestScope.mockAskClient(): SessionWorkspaceClient {
        val client = mockk<SessionWorkspaceClient>(relaxed = true)
        coEvery { client.getSession("parent-1") } returns SessionDto(
            id = "parent-1",
            projectID = "project-1",
            directory = "/workspace",
            title = "Parent",
            time = TimeDto(created = 1),
            agent = "build",
            model = SessionModelDto(id = "m1", providerID = "prov"),
            metadata = buildJsonObject {
                put("existing", JsonPrimitive("keep"))
                put("sidechat", JsonPrimitive(false))
            },
        )
        coEvery { client.getSessionStatuses(null) } returns emptyMap()
        coEvery { client.getMessages("ask-1", null) } returnsMany listOf(
            emptyList(),
            listOf(userDto("u1", "first prompt"), assistantDto("a1", "First answer")),
        )
        return client
    }

    private fun askSessionDto(): SessionDto = SessionDto(
        id = "ask-1",
        projectID = "project-1",
        directory = "/workspace",
        parentID = "parent-1",
        title = "Ask: hello",
        time = TimeDto(created = 2),
        metadata = buildJsonObject {
            put("sidechat", JsonPrimitive(true))
            put("askThread", JsonPrimitive(true))
        },
    )

    private fun userDto(id: String, text: String): MessageWrapperDto = MessageWrapperDto(
        info = MessageInfoDto(
            id = id,
            sessionID = "ask-1",
            time = MessageTimeDto(created = 10),
            role = "user",
            agent = "build",
        ),
        parts = listOf(textPart(id, text)),
    )

    private fun assistantDto(id: String, text: String): MessageWrapperDto = MessageWrapperDto(
        info = MessageInfoDto(
            id = id,
            sessionID = "ask-1",
            time = MessageTimeDto(created = 11, completed = 12),
            role = "assistant",
            parentID = "u1",
            providerID = "prov",
            modelID = "m1",
            agent = "build",
            finish = "stop",
        ),
        parts = listOf(textPart(id, text)),
    )

    private fun textPart(messageId: String, text: String): PartDto = PartDto(
        id = "part-$messageId",
        sessionID = "ask-1",
        messageID = messageId,
        type = "text",
        text = text,
    )
}

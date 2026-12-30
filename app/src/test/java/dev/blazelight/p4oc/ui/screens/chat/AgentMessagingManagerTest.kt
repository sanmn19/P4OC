package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.data.remote.dto.AgentDeliveryDto
import dev.blazelight.p4oc.data.remote.dto.AgentSessionDto
import dev.blazelight.p4oc.data.remote.dto.SendAgentMessageRequest
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AgentMessagingManagerTest {
    @Test
    fun `open loads recipients excluding self sorted by recent activity`() = runTest {
        val client = client()
        val manager = manager(client)
        coEvery { client.listAgentSessions() } returns listOf(
            session("ses_sender", "build", lastActive = 1L),
            session("ses_old", "plan", lastActive = 10L),
            session("ses_new", "review", status = "busy", lastActive = 20L),
        )

        manager.open()
        advanceUntilIdle()

        val state = manager.state.value
        assertFalse(state.isLoading)
        assertFalse(state.loadFailed)
        assertEquals(listOf("ses_new", "ses_old"), state.recipients.map { it.sessionId })
        assertEquals("busy", state.recipients.first().status)
    }

    @Test
    fun `send posts sender identity trimmed text and urgency then marks sent`() = runTest {
        val client = client()
        val manager = manager(client)
        val target = session("ses_target", "build")
        coEvery { client.listAgentSessions() } returns listOf(target)
        coEvery { client.sendAgentMessage("ses_target", any()) } returns
            AgentDeliveryDto(target = "ses_target", delivery = "queued")
        manager.open()
        advanceUntilIdle()
        manager.select(manager.state.value.recipients.single())

        manager.send("  Tests are green.  ", urgent = true)
        advanceUntilIdle()

        val request = slot<SendAgentMessageRequest>()
        coVerify(exactly = 1) { client.sendAgentMessage("ses_target", capture(request)) }
        assertEquals(
            SendAgentMessageRequest(
                from = "ses_sender",
                agent = "build",
                text = "Tests are green.",
                urgent = true,
            ),
            request.captured,
        )
        val state = manager.state.value
        assertFalse(state.isSending)
        assertFalse(state.sendFailed)
        assertEquals("ses_target", state.sentTo?.sessionId)
    }

    @Test
    fun `blank text is rejected locally and send failure keeps the dialog open`() = runTest {
        val client = client()
        val manager = manager(client)
        coEvery { client.listAgentSessions() } returns listOf(session("ses_target", "build"))
        coEvery { client.sendAgentMessage(any(), any()) } throws IOException("network")
        manager.open()
        advanceUntilIdle()
        manager.select(manager.state.value.recipients.single())

        manager.send("   ", urgent = false)
        advanceUntilIdle()
        assertTrue(manager.state.value.sendFailed)
        coVerify(exactly = 0) { client.sendAgentMessage(any(), any()) }

        manager.send("hello", urgent = false)
        advanceUntilIdle()
        val state = manager.state.value
        assertFalse(state.isSending)
        assertTrue(state.sendFailed)
        assertTrue(state.sentTo == null)
        assertEquals("ses_target", state.selected?.sessionId)
    }

    @Test
    fun `load failure reports error and retry reloads`() = runTest {
        val client = client()
        val manager = manager(client)
        coEvery { client.listAgentSessions() } throws IOException("offline")
        manager.open()
        advanceUntilIdle()
        assertTrue(manager.state.value.loadFailed)

        coEvery { client.listAgentSessions() } returns listOf(session("ses_target", "build"))
        manager.retry()
        advanceUntilIdle()
        assertFalse(manager.state.value.loadFailed)
        assertEquals(listOf("ses_target"), manager.state.value.recipients.map { it.sessionId })
    }

    private fun TestScope.manager(client: WorkspaceClient) = AgentMessagingManager(
        workspaceClient = client,
        scope = this,
        fromSessionId = "ses_sender",
        senderAgent = { "build" },
    )

    private fun client(): WorkspaceClient = mockk<WorkspaceClient> {
        every { supportsAgentMessaging } returns true
    }

    private fun session(
        id: String,
        agent: String,
        status: String = "idle",
        lastActive: Long = 1L,
    ) = AgentSessionDto(
        sessionID = id,
        agent = agent,
        directory = "/repo",
        title = agent.replaceFirstChar { it.uppercase() },
        status = status,
        lastActive = lastActive,
    )
}

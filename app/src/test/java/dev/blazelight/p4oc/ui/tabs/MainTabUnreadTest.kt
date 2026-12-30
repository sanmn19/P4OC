package dev.blazelight.p4oc.ui.tabs

import dev.blazelight.p4oc.domain.model.SessionStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainTabUnreadTest {
    @Test
    fun `agent message token marks unread and clears once its read token catches up`() {
        assertTrue(
            hasUnreadSessionAttention(
                responseCompletedToken = 0,
                readResponseToken = 0,
                agentMessageToken = 1,
                readAgentMessageToken = 0,
                status = SessionStatus.Idle,
            ),
        )
        assertFalse(
            hasUnreadSessionAttention(
                responseCompletedToken = 0,
                readResponseToken = 0,
                agentMessageToken = 1,
                readAgentMessageToken = 1,
                status = SessionStatus.Idle,
            ),
        )
    }

    @Test
    fun `agent message unread survives busy status while response completion stays suppressed`() {
        assertFalse(
            hasUnreadSessionAttention(
                responseCompletedToken = 2,
                readResponseToken = 0,
                agentMessageToken = 0,
                readAgentMessageToken = 0,
                status = SessionStatus.Busy,
            ),
        )
        assertTrue(
            hasUnreadSessionAttention(
                responseCompletedToken = 0,
                readResponseToken = 0,
                agentMessageToken = 1,
                readAgentMessageToken = 0,
                status = SessionStatus.Busy,
            ),
        )
    }

    @Test
    fun `response completion unread is preserved when idle`() {
        assertTrue(
            hasUnreadSessionAttention(
                responseCompletedToken = 1,
                readResponseToken = 0,
                agentMessageToken = 0,
                readAgentMessageToken = 0,
                status = SessionStatus.Idle,
            ),
        )
    }
}

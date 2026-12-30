package dev.blazelight.p4oc.ui.tabs

import dev.blazelight.p4oc.data.sidechat.SideChatState
import dev.blazelight.p4oc.domain.server.ServerRef
import dev.blazelight.p4oc.domain.server.WorkspaceKey
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TabManagerSideChatCloseTest {
    private val server = ServerRef.fromEndpointKey("http://localhost:4096")
    private val sideChatState = mockk<SideChatState>(relaxed = true)

    private fun TabManager.createChatTab(): TabInstance = createTab(
        workspaceKey = WorkspaceKey.Global,
        serverRef = server,
        focus = true,
    )

    @Test
    fun `closing registered side chat tab hides it`() {
        every { sideChatState.isSideChat(server.endpointKey, "side-1") } returns true
        val manager = TabManager(sideChatState)
        val tab = manager.createChatTab()
        manager.updateTabSession(tab.id, "side-1", "Side chat")

        manager.closeTab(tab.id)

        verify(exactly = 1) { sideChatState.hide(server.endpointKey, "side-1") }
    }

    @Test
    fun `closing flagged side chat tab hides it`() {
        every { sideChatState.isSideChat(server.endpointKey, "side-1") } returns false
        val manager = TabManager(sideChatState)
        val tab = manager.createChatTab()
        manager.updateTabSession(tab.id, "side-1", "Side chat", isSidechat = true)

        manager.closeTab(tab.id)

        verify(exactly = 1) { sideChatState.hide(server.endpointKey, "side-1") }
    }

    @Test
    fun `closing main chat tab does not hide it`() {
        every { sideChatState.isSideChat(server.endpointKey, "main-1") } returns false
        val manager = TabManager(sideChatState)
        val tab = manager.createChatTab()
        manager.updateTabSession(tab.id, "main-1", "Main chat")

        manager.closeTab(tab.id)

        verify(exactly = 0) { sideChatState.hide(any(), any()) }
    }

    @Test
    fun `updateTabSession persists side chat flag through withSessionId`() {
        val manager = TabManager()
        val tab = manager.createChatTab()

        manager.updateTabSession(tab.id, "side-1", "Side chat", isSidechat = true)

        val updated = manager.tabs.value.single { it.id == tab.id }
        assertEquals("side-1", updated.sessionId)
        assertEquals("Side chat", updated.sessionTitle)
        assertTrue(updated.state.sessionIsSidechat)

        val cleared = updated.withSessionId("main-1", "Main chat")
        assertFalse(cleared.state.sessionIsSidechat)
    }
}

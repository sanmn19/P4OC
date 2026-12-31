package dev.blazelight.p4oc.ui.tabs

import dev.blazelight.p4oc.domain.server.ServerRef
import dev.blazelight.p4oc.domain.server.WorkspaceKey
import dev.blazelight.p4oc.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabManagerSideChatNavigationTest {
    private val server = ServerRef.fromEndpointKey("http://localhost:4096")
    private val workspace = WorkspaceKey.Directory("/repo")

    private fun TabManager.createChatTab(
        route: String,
        sessionId: String? = null,
        title: String? = null,
        isSidechat: Boolean = false,
        focus: Boolean = true,
    ): TabInstance {
        val tab = createTab(
            startRoute = route,
            workspaceKey = workspace,
            serverRef = server,
            focus = focus,
        )
        if (sessionId != null) {
            updateTabSession(tab.id, sessionId, title, isSidechat)
        }
        return tab
    }

    @Test
    fun `focuses existing side chat tab`() {
        val manager = TabManager()
        val main = manager.createChatTab(
            route = Screen.Chat.createRoute("main-1"),
            sessionId = "main-1",
            title = "Main",
        )
        val side = manager.createChatTab(
            route = Screen.Chat.createRoute("side-1", focusInput = true),
            sessionId = "side-1",
            title = "Side",
            isSidechat = true,
            focus = false,
        )
        manager.focusTab(main.id)
        val tabsBefore = manager.tabs.value.size

        manager.focusOrOpenSessionTab(server, workspace, "side-1", focusInput = true)

        assertEquals(side.id, manager.activeTabId.value)
        assertEquals(tabsBefore, manager.tabs.value.size)
    }

    @Test
    fun `focuses existing main chat tab`() {
        val manager = TabManager()
        val main = manager.createChatTab(
            route = Screen.Chat.createRoute("main-1"),
            sessionId = "main-1",
            title = "Main",
        )
        val other = manager.createChatTab(route = Screen.Sessions.route, focus = true)
        manager.focusTab(other.id)
        val tabsBefore = manager.tabs.value.size

        manager.focusOrOpenSessionTab(server, workspace, "main-1")

        assertEquals(main.id, manager.activeTabId.value)
        assertEquals(tabsBefore, manager.tabs.value.size)
    }

    @Test
    fun `creates new tab with focusInput route when absent`() {
        val manager = TabManager()

        val created = manager.focusOrOpenSessionTab(
            serverRef = server,
            workspaceKey = workspace,
            sessionId = "side-new",
            focusInput = true,
        )

        assertEquals(Screen.Chat.createRoute("side-new", focusInput = true), created.startRoute)
        assertEquals(created.id, manager.activeTabId.value)
        assertEquals(workspace, created.workspaceKey)
        assertEquals(server.endpointKey, created.serverRef?.endpointKey)
    }

    @Test
    fun `creates new tab without focusInput by default`() {
        val manager = TabManager()

        val created = manager.focusOrOpenSessionTab(
            serverRef = server,
            workspaceKey = workspace,
            sessionId = "main-new",
        )

        assertEquals(Screen.Chat.createRoute("main-new"), created.startRoute)
        assertEquals(created.id, manager.activeTabId.value)
    }

    @Test
    fun `main chat tab remains open when side chat tab is created`() {
        val manager = TabManager()
        val main = manager.createChatTab(
            route = Screen.Chat.createRoute("main-1"),
            sessionId = "main-1",
            title = "Main",
        )

        val side = manager.focusOrOpenSessionTab(
            serverRef = server,
            workspaceKey = workspace,
            sessionId = "side-1",
            focusInput = true,
        )

        assertTrue(manager.tabs.value.any { it.id == main.id })
        assertEquals("main-1", manager.tabs.value.first { it.id == main.id }.sessionId)
        assertEquals(side.id, manager.activeTabId.value)
        assertNotEquals(main.id, manager.activeTabId.value)
    }
}

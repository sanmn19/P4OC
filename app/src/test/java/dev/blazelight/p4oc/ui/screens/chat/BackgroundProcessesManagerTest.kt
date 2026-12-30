package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.core.network.V2ShellInfo
import dev.blazelight.p4oc.core.network.V2ShellTime
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class BackgroundProcessesManagerTest {
    @Test
    fun `refresh keeps only running shells owned by this chat`() = runTest {
        val client = client()
        coEvery { client.listRunningShells("ses_chat") } returns listOf(
            shell("sh_mine", session = "ses_chat", startedAt = 10L),
            shell("sh_other", session = "ses_other", startedAt = 11L),
            shell("sh_done", session = "ses_chat", status = "exited", startedAt = 12L),
        )
        val manager = manager(client)

        assertTrue(manager.refreshNow())

        assertEquals(listOf("sh_mine"), manager.shells.value.map { it.id })
    }

    @Test
    fun `stop shows stopping while delete is in flight and removes row only after confirmation`() = runTest {
        val client = client()
        val deleteStarted = CompletableDeferred<Unit>()
        val deleteGate = CompletableDeferred<Unit>()
        var listed = listOf(shell("sh_bg", session = "ses_chat", startedAt = 10L))
        coEvery { client.listRunningShells("ses_chat") } answers { listed }
        coEvery { client.stopRunningShell("sh_bg") } coAnswers {
            deleteStarted.complete(Unit)
            deleteGate.await()
        }
        val manager = manager(client)
        manager.refreshNow()

        manager.stop("sh_bg")
        runCurrent()
        deleteStarted.await()

        assertEquals(setOf("sh_bg"), manager.stoppingIds.value)
        assertEquals(listOf("sh_bg"), manager.shells.value.map { it.id })

        listed = emptyList()
        deleteGate.complete(Unit)
        advanceUntilIdle()

        assertTrue(manager.stoppingIds.value.isEmpty())
        assertTrue(manager.shells.value.isEmpty())
    }

    @Test
    fun `stop keeps stopping while server still reports shell running then removes it when gone`() = runTest {
        val client = client()
        var listed = listOf(shell("sh_bg", session = "ses_chat", startedAt = 10L))
        coEvery { client.listRunningShells("ses_chat") } answers { listed }
        coEvery { client.stopRunningShell("sh_bg") } returns Unit
        val manager = manager(client)
        manager.refreshNow()

        manager.stop("sh_bg")
        runCurrent()

        assertEquals(setOf("sh_bg"), manager.stoppingIds.value)
        assertEquals(listOf("sh_bg"), manager.shells.value.map { it.id })

        listed = emptyList()
        advanceTimeBy(500L)
        runCurrent()
        advanceUntilIdle()

        assertTrue(manager.stoppingIds.value.isEmpty())
        assertTrue(manager.shells.value.isEmpty())
    }

    @Test
    fun `failed stop reverts to running when server still lists the shell`() = runTest {
        val client = client()
        coEvery { client.listRunningShells("ses_chat") } returns
            listOf(shell("sh_bg", session = "ses_chat", startedAt = 10L))
        coEvery { client.stopRunningShell("sh_bg") } throws IOException("offline")
        val manager = manager(client)
        manager.refreshNow()

        manager.stop("sh_bg")
        advanceUntilIdle()

        assertTrue(manager.stoppingIds.value.isEmpty())
        assertEquals(listOf("sh_bg"), manager.shells.value.map { it.id })
    }

    @Test
    fun `failed stop still clears row when refresh shows the shell already gone`() = runTest {
        val client = client()
        var listed = listOf(shell("sh_bg", session = "ses_chat", startedAt = 10L))
        coEvery { client.listRunningShells("ses_chat") } answers { listed }
        coEvery { client.stopRunningShell("sh_bg") } throws IOException("already gone")
        val manager = manager(client)
        manager.refreshNow()

        listed = emptyList()
        manager.stop("sh_bg")
        advanceUntilIdle()

        assertTrue(manager.stoppingIds.value.isEmpty())
        assertTrue(manager.shells.value.isEmpty())
    }

    @Test
    fun `visible processes list running shell jobs oldest first and mark stopping ones`() {
        val shells = listOf(
            shell("sh_b", session = "ses_chat", startedAt = 20L),
            shell("sh_early", session = "ses_chat", startedAt = 10L),
            shell("sh_stopping", session = "ses_chat", startedAt = 30L),
        )

        val visible = buildBackgroundProcesses(shells, setOf("sh_stopping"))

        assertEquals(listOf("sh_early", "sh_b", "sh_stopping"), visible.map { it.id })
        assertEquals(listOf(false, false, true), visible.map { it.stopping })
        assertEquals(listOf(10L, 20L, 30L), visible.map { it.startedAt })
    }

    @Test
    fun `elapsed label formats seconds minutes and hours`() {
        assertNull(formatBackgroundProcessElapsed(null, 1_000L))
        assertEquals("42s", formatBackgroundProcessElapsed(1_000L, 43_000L))
        assertEquals("5m", formatBackgroundProcessElapsed(0L, 5 * 60_000L + 59_000L))
        assertEquals("2h 7m", formatBackgroundProcessElapsed(0L, (2 * 3600 + 7 * 60) * 1000L))
        assertEquals("0s", formatBackgroundProcessElapsed(10_000L, 1_000L))
    }

    @Suppress("LongParameterList")
    private fun shell(
        id: String,
        session: String?,
        status: String = "running",
        command: String = "python -u -m research_agent run",
        startedAt: Long? = 10L,
    ): V2ShellInfo = V2ShellInfo(
        id = id,
        shellId = id,
        sessionId = session,
        kind = "shell",
        status = status,
        command = command,
        title = command,
        time = V2ShellTime(started = startedAt),
    )

    private fun TestScope.manager(client: WorkspaceClient) = BackgroundProcessesManager(
        workspaceClient = client,
        scope = this,
        sessionId = "ses_chat",
    )

    private fun client(): WorkspaceClient = mockk(relaxed = true)
}

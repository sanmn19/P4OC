package dev.blazelight.p4oc.data.session

import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.SessionDto
import dev.blazelight.p4oc.data.remote.dto.SessionModelDto
import dev.blazelight.p4oc.data.remote.dto.TimeDto
import dev.blazelight.p4oc.data.workspace.SessionWorkspaceClient
import dev.blazelight.p4oc.domain.server.ServerRef
import dev.blazelight.p4oc.domain.workspace.Workspace
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SessionRepositorySideChatTest {
    private val workspace = Workspace(ServerRef.fromEndpointKey("http://test.local"), "/workspace")

    private fun sessionDto(
        id: String = "side-1",
        title: String = "",
        parentID: String? = "main-1",
        metadata: JsonObject? = null,
    ): SessionDto = SessionDto(
        id = id,
        projectID = "project-1",
        directory = "/workspace",
        parentID = parentID,
        title = title,
        version = "1",
        time = TimeDto(created = 10L, updated = 20L),
        metadata = metadata,
        agent = "build",
        model = SessionModelDto(id = "m1", providerID = "p1", variant = "high"),
    )

    @Test
    fun `createSession request calls api once and upserts returned session`() = runTest {
        val client = mockk<SessionWorkspaceClient>()
        every { client.workspace } returns workspace
        val metadata = JsonObject(
            mapOf(
                "sidechat" to JsonPrimitive(true),
                "origin" to JsonPrimitive("p4oc"),
            ),
        )
        val request = CreateSessionRequest(
            parentID = "main-1",
            metadata = metadata,
            agent = "build",
            model = SessionModelDto(id = "m1", providerID = "p1", variant = "high"),
        )
        val dto = sessionDto(metadata = metadata)
        coEvery { client.createSession(request) } returns dto
        val repository = SessionRepositoryImpl(
            client,
            dispatcher = StandardTestDispatcher(testScheduler),
        )

        val created = repository.createSession(request)

        coVerify(exactly = 1) { client.createSession(request) }
        assertEquals("side-1", created.id.value)
        assertEquals(dto.id, created.session.id)
        assertEquals("main-1", created.session.parentID)
        assertTrue(created.session.isSidechat)
        val stored = repository.state.value.snapshot.sessions.getValue("side-1")
        assertEquals("side-1", stored.id.value)
        assertEquals("main-1", stored.session.parentID)
        assertTrue(stored.session.isSidechat)
        assertEquals(metadata, stored.session.metadata)
        assertEquals(workspace, stored.workspace)
    }

    @Test
    fun `createSession title delegates to request overload`() = runTest {
        val client = mockk<SessionWorkspaceClient>()
        every { client.workspace } returns workspace
        val request = CreateSessionRequest(title = "Hello")
        val dto = sessionDto(id = "created-1", title = "Hello", parentID = null)
        coEvery { client.createSession(request) } returns dto
        val repository = SessionRepositoryImpl(
            client,
            dispatcher = StandardTestDispatcher(testScheduler),
        )

        val created = repository.createSession("Hello")

        coVerify(exactly = 1) { client.createSession(request) }
        assertEquals("created-1", created.id.value)
        assertEquals("Hello", repository.state.value.snapshot.sessions.getValue("created-1").session.title)
    }
}

package dev.blazelight.p4oc.ui.workspace

import dev.blazelight.p4oc.domain.server.ServerRef
import dev.blazelight.p4oc.domain.workspace.ServerPath
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AddWorkspaceAutoCreateTest {
    private val server = ServerRef.fromEndpointKey("http://server.test", "Test")
    private val parent = "/Users/alice/Code"
    private val missingPath = "/Users/alice/Code/NewProject"

    @Test
    fun `adding a missing folder creates it on the server and adds the workspace`() = runTest {
        var created = false
        val createdPaths = mutableListOf<String>()
        val addedPaths = mutableListOf<String>()
        var dismissed = false
        var added: ServerPath? = null
        val option = AddWorkspaceServerOption(server, connected = true)
        val dependencies = AddWorkspaceDependencies(
            browserFor = {
                ServerDirectoryBrowser { path ->
                    if (path.value == parent) {
                        BrowseResult.Listed(
                            path = path,
                            folders = if (created) listOf("NewProject") else emptyList(),
                            totalFolders = if (created) 1 else 0,
                        )
                    } else if (path.value == missingPath && created) {
                        BrowseResult.Listed(path, emptyList(), 0)
                    } else {
                        BrowseResult.NotReadable
                    }
                }
            },
            rootsFor = { emptyList() },
            generatedNameFor = { _, _ -> "NewProject" },
            browseStartFor = { null },
            addRoot = { _, path, _ ->
                addedPaths += path.value
                AddRootOutcome.Added
            },
            createFolder = { _, path ->
                createdPaths += path.value
                created = true
                null
            },
        )
        val state = AddWorkspaceState(
            AddWorkspaceRequest(
                servers = listOf(option),
                preselectedEndpointKey = server.endpointKey,
                prefilledPath = missingPath,
            ),
        )

        state.validateAndAdd(
            scope = this,
            option = option,
            dependencies = dependencies,
            onDismiss = { dismissed = true },
            onAdded = { _, path -> added = path },
        )
        advanceUntilIdle()

        assertEquals(listOf(missingPath), createdPaths)
        assertEquals(listOf(missingPath), addedPaths)
        assertEquals(missingPath, added?.value)
        assertTrue(dismissed)
        assertNull(state.pathProblem)
    }

    @Test
    fun `failed folder creation does not add the workspace`() = runTest {
        val addedPaths = mutableListOf<String>()
        var dismissed = false
        var createProblem: String? = null
        val option = AddWorkspaceServerOption(server, connected = true)
        val dependencies = AddWorkspaceDependencies(
            browserFor = {
                ServerDirectoryBrowser { path ->
                    if (path.value == parent) {
                        BrowseResult.Listed(path, emptyList(), 0)
                    } else {
                        BrowseResult.NotReadable
                    }
                }
            },
            rootsFor = { emptyList() },
            generatedNameFor = { _, _ -> "NewProject" },
            browseStartFor = { null },
            addRoot = { _, path, _ ->
                addedPaths += path.value
                AddRootOutcome.Added
            },
            createFolder = { _, _ ->
                createProblem = "Folder creation is not available on this server"
                createProblem
            },
        )
        val state = AddWorkspaceState(
            AddWorkspaceRequest(
                servers = listOf(option),
                preselectedEndpointKey = server.endpointKey,
                prefilledPath = missingPath,
            ),
        )

        state.validateAndAdd(
            scope = this,
            option = option,
            dependencies = dependencies,
            onDismiss = { dismissed = true },
            onAdded = { _, _ -> },
        )
        advanceUntilIdle()

        assertTrue(addedPaths.isEmpty())
        assertFalse(dismissed)
        assertEquals(createProblem, state.createProblem)
        assertTrue(state.pathProblem is WorkspacePathProblem.Missing)
    }

    @Test
    fun `editing the path while folder creation is in flight clears creating state`() = runTest {
        val gate = CompletableDeferred<Unit>()
        var added = false
        var createStarted = false
        val option = AddWorkspaceServerOption(server, connected = true)
        val dependencies = AddWorkspaceDependencies(
            browserFor = {
                ServerDirectoryBrowser { path ->
                    if (path.value == parent) {
                        BrowseResult.Listed(path, emptyList(), totalFolders = 0)
                    } else {
                        BrowseResult.NotReadable
                    }
                }
            },
            rootsFor = { emptyList() },
            generatedNameFor = { _, _ -> "NewProject" },
            browseStartFor = { null },
            addRoot = { _, _, _ ->
                added = true
                AddRootOutcome.Added
            },
            createFolder = { _, _ ->
                createStarted = true
                gate.await()
                null
            },
        )
        val state = AddWorkspaceState(
            AddWorkspaceRequest(
                servers = listOf(option),
                preselectedEndpointKey = server.endpointKey,
                prefilledPath = missingPath,
            ),
        )

        state.validateAndAdd(this, option, dependencies, onDismiss = {}, onAdded = { _, _ -> })
        runCurrent()
        assertTrue(createStarted)
        assertTrue(state.isCreating)

        state.updatePath("/Users/alice/Code/Other")
        advanceUntilIdle()

        assertFalse(state.isCreating)
        assertFalse(added)
    }
}

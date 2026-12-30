package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.core.log.AppLog
import dev.blazelight.p4oc.core.network.V2ShellInfo
import dev.blazelight.p4oc.data.workspace.WorkspaceClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Tracks the background shell commands a chat still has running on the server, and stops them
 * through the v2 shell routes. A shell stays in [stoppingIds] — and therefore visible as
 * "Stopping…" — until the server reports it gone from the running shell list.
 */
class BackgroundProcessesManager(
    private val workspaceClient: WorkspaceClient,
    private val scope: CoroutineScope,
    private val sessionId: String,
) {
    private val refreshMutex = Mutex()
    private val _shells = MutableStateFlow<List<V2ShellInfo>>(emptyList())
    val shells: StateFlow<List<V2ShellInfo>> = _shells.asStateFlow()
    private val _stoppingIds = MutableStateFlow<Set<String>>(emptySet())
    val stoppingIds: StateFlow<Set<String>> = _stoppingIds.asStateFlow()

    fun refresh() {
        scope.launch { refreshNow() }
    }

    @Suppress("TooGenericExceptionCaught")
    suspend fun refreshNow(): Boolean = refreshMutex.withLock {
        try {
            val listed = workspaceClient.listRunningShells(sessionId) ?: emptyList()
            _shells.value = listed.filter { shell ->
                shell.status == "running" && shell.sessionId == sessionId
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed to refresh background processes: ${e.message}")
            false
        }
    }

    fun stop(shellId: String) {
        if (shellId in _stoppingIds.value) return
        _stoppingIds.update { it + shellId }
        scope.launch {
            try {
                if (stopAndConfirm(shellId)) {
                    _shells.update { shells -> shells.filterNot { it.shellID == shellId } }
                }
            } finally {
                _stoppingIds.update { it - shellId }
            }
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun stopAndConfirm(shellId: String): Boolean {
        val stopped = try {
            workspaceClient.stopRunningShell(shellId)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed to stop background process $shellId: ${e.message}")
            false
        }
        if (!stopped) {
            return refreshNow() && _shells.value.none { it.shellID == shellId }
        }
        var confirmed = refreshNow() && _shells.value.none { it.shellID == shellId }
        var attempts = 0
        while (!confirmed && attempts < STOP_CONFIRM_ATTEMPTS) {
            delay(STOP_CONFIRM_INTERVAL_MS)
            confirmed = refreshNow() && _shells.value.none { it.shellID == shellId }
            attempts++
        }
        return confirmed
    }

    private companion object {
        const val TAG = "BackgroundProcesses"
        const val STOP_CONFIRM_ATTEMPTS = 30
        const val STOP_CONFIRM_INTERVAL_MS = 500L
    }
}

/** Background shell jobs for the strip, oldest first, with Stop-in-flight rows marked stopping. */
internal fun buildBackgroundProcesses(
    shells: List<V2ShellInfo>,
    stoppingIds: Set<String>,
): List<ChatViewModel.BackgroundProcess> = shells
    .asSequence()
    .sortedWith(compareBy({ it.startedAt ?: Long.MAX_VALUE }, { it.shellID }))
    .map { shell ->
        ChatViewModel.BackgroundProcess(
            id = shell.shellID,
            command = shell.displayCommand,
            startedAt = shell.startedAt,
            stopping = shell.shellID in stoppingIds,
        )
    }
    .toList()

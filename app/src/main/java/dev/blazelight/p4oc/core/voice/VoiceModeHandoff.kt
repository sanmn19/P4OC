package dev.blazelight.p4oc.core.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Carries "start voice mode in this chat" from the Home voice controller to the chat that opens
 * next, so a spoken "open <chat>" continues hands-free instead of stopping at the tab switch.
 *
 * A request is consumed once and expires, so a stale hand-off can never surprise a later visit.
 */
object VoiceModeHandoff {
    private const val MAX_AGE_MS = 60_000L

    private data class Request(val sessionId: String, val createdAt: Long)

    private val _requested = MutableStateFlow<String?>(null)

    /** Session id waiting to start voice mode, or null. */
    val requested: StateFlow<String?> = _requested.asStateFlow()

    private var pending: Request? = null

    fun request(sessionId: String) {
        pending = Request(sessionId, System.currentTimeMillis())
        _requested.value = sessionId
    }

    fun consume(sessionId: String): Boolean {
        val request = pending ?: return false
        val matched = request.sessionId == sessionId &&
            System.currentTimeMillis() - request.createdAt <= MAX_AGE_MS
        if (matched) {
            pending = null
            _requested.value = null
        }
        return matched
    }

    fun clear() {
        pending = null
        _requested.value = null
    }
}

package dev.blazelight.p4oc.core.voice

/**
 * Sessions voice mode creates for its side conversation. They are real server sessions (forked from
 * the chat that started voice mode), but they are temporary workspace, so the app hides them from the
 * session lists while they exist and deletes them when voice mode ends.
 */
object VoiceForkRegistry {
    private val hidden = LinkedHashSet<String>()

    private fun key(endpointKey: String, sessionId: String) = "$endpointKey|$sessionId"

    fun mark(endpointKey: String, sessionId: String) {
        synchronized(hidden) { hidden += key(endpointKey, sessionId) }
    }

    fun unmark(endpointKey: String, sessionId: String) {
        synchronized(hidden) { hidden -= key(endpointKey, sessionId) }
    }

    fun isHidden(endpointKey: String, sessionId: String): Boolean =
        synchronized(hidden) { key(endpointKey, sessionId) in hidden }
}

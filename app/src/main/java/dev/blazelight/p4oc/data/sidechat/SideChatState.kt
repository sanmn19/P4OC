package dev.blazelight.p4oc.data.sidechat

import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.datastore.sideChatStateKey
import dev.blazelight.p4oc.core.log.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Tracks side-chat relationships and hidden state for this app session.
 *
 * Hidden ids are persisted per server endpoint in [SettingsDataStore]; the visible
 * [hidden] flow updates optimistically before the background write completes.
 */
class SideChatState(
    private val settingsDataStore: SettingsDataStore,
    scope: CoroutineScope,
) {
    private val _hidden = MutableStateFlow<Set<String>>(emptySet())
    val hidden: StateFlow<Set<String>> = _hidden.asStateFlow()

    private val mainIdsBySideChat = ConcurrentHashMap<String, String>()
    private val pendingQuotes = ConcurrentHashMap<String, PendingQuote>()
    private val pendingInputFocus = ConcurrentHashMap.newKeySet<String>()
    private val _active = MutableStateFlow<Map<String, String>>(emptyMap())
    val active: StateFlow<Map<String, String>> = _active.asStateFlow()

    // Keys with a local hide/open decision not yet confirmed by persisted state.
    private val pendingHidden = ConcurrentHashMap<String, Boolean>()
    private var lastPersistedHidden: Set<String> = emptySet()
    private val persistRequests = Channel<HiddenUpdate>(Channel.UNLIMITED)

    init {
        scope.launch {
            for (update in persistRequests) {
                persistHidden(update)
            }
        }
        scope.launch {
            settingsDataStore.hiddenSideChats.collect { persisted ->
                applyPersistedHidden(persisted)
            }
        }
    }

    fun register(endpointKey: String, sideChatId: String, mainId: String) {
        mainIdsBySideChat[sideChatStateKey(endpointKey, sideChatId)] = mainId
    }

    fun mainIdFor(endpointKey: String, sideChatId: String): String? =
        mainIdsBySideChat[sideChatStateKey(endpointKey, sideChatId)]

    fun isSideChat(endpointKey: String, sideChatId: String): Boolean =
        mainIdsBySideChat.containsKey(sideChatStateKey(endpointKey, sideChatId))

    fun isHidden(endpointKey: String, sideChatId: String): Boolean =
        sideChatStateKey(endpointKey, sideChatId) in _hidden.value

    fun hide(endpointKey: String, sideChatId: String) {
        updateHidden(endpointKey, sideChatId, hidden = true)
    }

    fun open(endpointKey: String, sideChatId: String) {
        updateHidden(endpointKey, sideChatId, hidden = false)
    }

    private fun updateHidden(endpointKey: String, sideChatId: String, hidden: Boolean) {
        val key = sideChatStateKey(endpointKey, sideChatId)
        synchronized(pendingHidden) {
            pendingHidden[key] = hidden
            _hidden.update { current -> if (hidden) current + key else current - key }
        }
        persistRequests.trySend(HiddenUpdate(endpointKey, sideChatId, hidden))
    }

    private fun applyPersistedHidden(persisted: Set<String>) {
        synchronized(pendingHidden) {
            lastPersistedHidden = persisted
            val pending = pendingHidden.entries.iterator()
            while (pending.hasNext()) {
                val (key, hidden) = pending.next()
                if ((key in persisted) == hidden) pending.remove()
            }
            _hidden.value = hiddenWithPending(persisted)
        }
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun persistHidden(update: HiddenUpdate) {
        try {
            settingsDataStore.setSideChatHidden(update.endpointKey, update.sideChatId, update.hidden)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed to persist side chat hidden state (${e::class.simpleName})")
            dropFailedPendingHidden(update)
        }
    }

    private fun dropFailedPendingHidden(update: HiddenUpdate) {
        val key = sideChatStateKey(update.endpointKey, update.sideChatId)
        synchronized(pendingHidden) {
            if (pendingHidden[key] != update.hidden) return
            pendingHidden.remove(key)
            _hidden.value = hiddenWithPending(lastPersistedHidden)
        }
    }

    private fun hiddenWithPending(persisted: Set<String>): Set<String> = buildSet {
        addAll(persisted)
        pendingHidden.forEach { (key, hidden) -> if (hidden) add(key) else remove(key) }
    }

    fun markActive(endpointKey: String, mainSessionId: String, sideChatId: String) {
        val key = sideChatStateKey(endpointKey, mainSessionId)
        _active.update { it + (key to sideChatId) }
    }

    fun activeFor(endpointKey: String, mainSessionId: String): String? =
        _active.value[sideChatStateKey(endpointKey, mainSessionId)]

    fun putPendingQuote(
        endpointKey: String,
        sideChatId: String,
        quote: String,
        truncated: Boolean = false,
    ) {
        pendingQuotes[sideChatStateKey(endpointKey, sideChatId)] = PendingQuote(quote, truncated)
    }

    fun consumePendingQuoteEntry(endpointKey: String, sideChatId: String): PendingQuote? =
        pendingQuotes.remove(sideChatStateKey(endpointKey, sideChatId))

    fun consumePendingQuote(endpointKey: String, sideChatId: String): String? =
        consumePendingQuoteEntry(endpointKey, sideChatId)?.text

    /** Marks a chat session as needing composer focus the next time its tab becomes active. */
    fun requestPendingInputFocus(endpointKey: String, sessionId: String) {
        pendingInputFocus.add(sideChatStateKey(endpointKey, sessionId))
    }

    fun consumePendingInputFocus(endpointKey: String, sessionId: String): Boolean =
        pendingInputFocus.remove(sideChatStateKey(endpointKey, sessionId))

    data class PendingQuote(
        val text: String,
        val truncated: Boolean = false,
    )

    private data class HiddenUpdate(
        val endpointKey: String,
        val sideChatId: String,
        val hidden: Boolean,
    )

    private companion object {
        const val TAG = "SideChatState"
    }
}

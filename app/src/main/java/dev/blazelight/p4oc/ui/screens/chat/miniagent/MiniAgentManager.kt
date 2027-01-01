@file:Suppress("TooGenericExceptionCaught")

package dev.blazelight.p4oc.ui.screens.chat.miniagent

import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.log.AppLog
import dev.blazelight.p4oc.data.remote.dto.CreateSessionRequest
import dev.blazelight.p4oc.data.remote.dto.PartInputDto
import dev.blazelight.p4oc.data.remote.dto.SendMessageRequest
import dev.blazelight.p4oc.data.remote.dto.SessionModelDto
import dev.blazelight.p4oc.data.remote.dto.SessionStatusDto
import dev.blazelight.p4oc.data.remote.mapper.MessageMapper
import dev.blazelight.p4oc.data.workspace.SessionWorkspaceClient
import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageError
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.ui.components.chat.QuoteSelection
import dev.blazelight.p4oc.ui.screens.chat.MAX_QUOTE_CHARS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import retrofit2.HttpException
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

private const val TAG = "MiniAgentManager"
private const val POLL_INTERVAL_MS = 350L
private const val MAX_POLLS = 1200
private const val IDLE_ACCEPT_POLLS = 3
private const val IDLE_EMPTY_POLLS = 15
private const val MAX_TITLE_CHARS = 60
private const val MAX_PROMPT_HISTORY_CHARS = 48_000
private const val PROMPT_BUFFER_CHARS = 320
private const val HISTORY_MESSAGE_OVERHEAD_CHARS = 12
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_NOT_FOUND = 404
private const val HTTP_TOO_MANY_REQUESTS = 429
private const val FALLBACK_ERROR = "Couldn't get an answer. Try again."
private const val NO_REPLY_ERROR = "The mini agent finished without a text reply."
private const val TIMEOUT_ERROR = "The mini agent timed out."

/**
 * Owns all mini-agent ("Ask") threads for the app lifetime, keyed by server + parent chat session.
 *
 * Threads are backed by hidden child sessions (`metadata.sidechat` + `metadata.askThread`), persist
 * messages/layout/open state through [SettingsDataStore], and keep draft/scroll/open state across
 * tab switches in memory even when the tab's composition and ViewModel are torn down.
 */
@Suppress("TooManyFunctions", "LargeClass")
class MiniAgentManager(
    private val settingsDataStore: SettingsDataStore,
    private val json: Json,
    private val messageMapper: MessageMapper = MessageMapper(),
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
    private val clock: () -> Long = System::currentTimeMillis,
    private val pollDelay: suspend (Long) -> Unit = { delay(it) },
) {
    private class SessionData {
        val threads = LinkedHashMap<Long, RuntimeThread>()
        var openThreadId: Long? = null
    }

    private data class RuntimeThread(
        var persisted: PersistedMiniAgentThread,
        var status: MiniAgentStatus = MiniAgentStatus.Ready,
        var draft: String = "",
    )

    private data class NormalizedQuote(
        val quote: String,
        val anchorKey: String?,
        val start: Int?,
        val end: Int?,
    )

    private data class SendTurn(
        val question: String,
        val quote: String,
        val history: List<MiniAgentMessage>,
        val existingAskSessionId: String?,
    )

    private sealed interface TurnOutcome {
        data class Success(val text: String) : TurnOutcome
        data class Failure(val error: String) : TurnOutcome
    }

    private sealed interface PollStep {
        data object Continue : PollStep
        data class Done(val reply: String) : PollStep
    }

    private class TurnException(message: String) : Exception(message)

    private val lock = Any()
    private val sessions = mutableMapOf<String, SessionData>()
    private val flows = mutableMapOf<String, MutableStateFlow<MiniAgentSessionUi>>()
    private val scrolls = ConcurrentHashMap<Long, MiniAgentScroll>()
    private val persistMutex = Mutex()
    private var nextThreadId = 0L

    init {
        scope.launch { restorePersisted() }
    }

    fun state(key: MiniAgentSessionKey): StateFlow<MiniAgentSessionUi> = flowFor(key.storageKey).asStateFlow()

    fun scrollFor(threadId: Long): MiniAgentScroll = scrolls[threadId] ?: MiniAgentScroll()

    fun openCompose(key: MiniAgentSessionKey, selection: QuoteSelection) {
        val quote = normalizeQuote(selection) ?: return
        synchronized(lock) {
            val data = sessionData(key.storageKey)
            val existing = data.threads.values.firstOrNull { it.persisted.matches(quote) }
            if (existing != null) {
                data.openThreadId = existing.persisted.id
            } else {
                val id = ++nextThreadId
                val highlight = quote.anchorKey?.let { anchorKey ->
                    val start = quote.start ?: return@let null
                    val end = quote.end ?: return@let null
                    PersistedMiniAgentHighlight(anchorKey, start, end)
                }
                data.threads[id] = RuntimeThread(
                    persisted = PersistedMiniAgentThread(
                        id = id,
                        quote = quote.quote,
                        anchorKey = quote.anchorKey,
                        quoteStart = quote.start,
                        quoteEnd = quote.end,
                        highlights = listOfNotNull(highlight),
                        createdAt = clock(),
                    ),
                )
                data.openThreadId = id
            }
            publishLocked(key.storageKey)
        }
        persistSoon()
    }

    fun openThread(key: MiniAgentSessionKey, threadId: Long) {
        val changed = synchronized(lock) {
            val data = sessions[key.storageKey] ?: return
            if (data.threads[threadId] == null || data.openThreadId == threadId) return
            data.openThreadId = threadId
            publishLocked(key.storageKey)
            true
        }
        if (changed) persistSoon()
    }

    fun close(key: MiniAgentSessionKey) {
        val changed = synchronized(lock) {
            val data = sessions[key.storageKey] ?: return
            if (data.openThreadId == null) return
            data.openThreadId = null
            publishLocked(key.storageKey)
            true
        }
        if (changed) persistSoon()
    }

    /** Server source keys whose records are new or changed relative to local persisted state. */
    internal fun pendingServerRevisions(key: MiniAgentSessionKey, revisions: Map<String, String>): Set<String> =
        synchronized(lock) {
            val existing = sessions[key.storageKey]?.threads?.values
                ?.associate { it.persisted.sourceKey to it.persisted.serverRevision }
                .orEmpty()
            revisions.filter { (sourceKey, revision) -> existing[sourceKey] != revision }.keys.toSet()
        }

    /**
     * Imports ask threads stored in server session metadata. New threads are added once and
     * existing threads with the same [MiniAgentImportedThread.sourceKey] refresh their content
     * when [MiniAgentImportedThread.revision] changes, preserving local id/draft/layout/status.
     */
    @Suppress("CyclomaticComplexMethod")
    internal fun importServerThreads(key: MiniAgentSessionKey, threads: List<MiniAgentImportedThread>) {
        if (threads.isEmpty()) return
        val changed = synchronized(lock) {
            val data = sessionData(key.storageKey)
            var imported = false
            for (thread in threads) {
                val valid = thread.highlights.isNotEmpty() && thread.sourceKey.isNotBlank()
                if (valid) {
                    val existing = data.threads.values.firstOrNull { it.persisted.sourceKey == thread.sourceKey }
                    if (existing == null) {
                        val id = ++nextThreadId
                        data.threads[id] = RuntimeThread(persisted = newPersistedThread(id, thread))
                        imported = true
                    } else if (existing.persisted.serverRevision != thread.revision) {
                        existing.persisted = existing.persisted.refreshedFrom(thread)
                        imported = true
                    }
                }
            }
            if (imported) publishLocked(key.storageKey)
            imported
        }
        if (changed) persistSoon()
    }

    private fun newPersistedThread(id: Long, thread: MiniAgentImportedThread): PersistedMiniAgentThread {
        val first = thread.highlights.first()
        return PersistedMiniAgentThread(
            id = id,
            askSessionId = thread.askSessionId,
            quote = thread.quote,
            anchorKey = first.anchorKey,
            quoteStart = first.start,
            quoteEnd = first.end,
            highlights = thread.highlightModels(),
            messages = thread.messages,
            createdAt = thread.createdAt,
            sourceKey = thread.sourceKey,
            serverRevision = thread.revision,
        )
    }

    private fun PersistedMiniAgentThread.refreshedFrom(thread: MiniAgentImportedThread): PersistedMiniAgentThread {
        val first = thread.highlights.first()
        return copy(
            askSessionId = thread.askSessionId,
            quote = thread.quote,
            anchorKey = first.anchorKey,
            quoteStart = first.start,
            quoteEnd = first.end,
            highlights = thread.highlightModels(),
            messages = thread.messages,
            serverRevision = thread.revision,
        )
    }

    private fun MiniAgentImportedThread.highlightModels(): List<PersistedMiniAgentHighlight> =
        highlights.map { PersistedMiniAgentHighlight(it.anchorKey, it.start, it.end) }

    fun updateDraft(key: MiniAgentSessionKey, threadId: Long, text: String) {
        synchronized(lock) {
            val thread = sessions[key.storageKey]?.threads?.get(threadId) ?: return
            if (thread.draft == text) return
            thread.draft = text
            if (thread.status is MiniAgentStatus.Failed) {
                thread.status = MiniAgentStatus.Ready
            }
            publishLocked(key.storageKey)
        }
    }

    fun updateLayout(key: MiniAgentSessionKey, threadId: Long, layout: MiniAgentLayout) {
        val changed = synchronized(lock) {
            val thread = sessions[key.storageKey]?.threads?.get(threadId) ?: return
            if (thread.persisted.layout == layout) return
            thread.persisted = thread.persisted.copy(layout = layout)
            publishLocked(key.storageKey)
            true
        }
        if (changed) persistSoon()
    }

    fun updateScroll(threadId: Long, scroll: MiniAgentScroll) {
        scrolls[threadId] = scroll
    }

    fun send(client: SessionWorkspaceClient, key: MiniAgentSessionKey, threadId: Long) {
        val turn = synchronized(lock) { prepareSend(key, threadId) } ?: return
        persistSoon()
        scope.launch { runTurn(client, key, threadId, turn) }
    }

    private fun prepareSend(key: MiniAgentSessionKey, threadId: Long): SendTurn? {
        val thread = sessions[key.storageKey]?.threads?.get(threadId)
        val question = thread?.draft?.trim().orEmpty()
        if (thread == null || thread.status is MiniAgentStatus.Waiting || question.isEmpty()) return null
        val turn = SendTurn(
            question = question,
            quote = thread.persisted.quote,
            history = thread.persisted.messages,
            existingAskSessionId = thread.persisted.askSessionId,
        )
        thread.draft = ""
        thread.status = MiniAgentStatus.Waiting(question)
        publishLocked(key.storageKey)
        return turn
    }

    private suspend fun runTurn(
        client: SessionWorkspaceClient,
        key: MiniAgentSessionKey,
        threadId: Long,
        turn: SendTurn,
    ) {
        val outcome = try {
            val hadChild = turn.existingAskSessionId != null
            val askSessionId = turn.existingAskSessionId
                ?: createAskSession(client, key.sessionId, turn.quote).also { id ->
                    updateAskSessionId(key, threadId, id)
                }
            val prompt = buildMiniAgentPrompt(
                quote = turn.quote,
                history = turn.history,
                question = turn.question,
                hasChild = hadChild,
            )
            TurnOutcome.Success(runAskTurn(client, askSessionId, prompt))
        } catch (e: CancellationException) {
            throw e
        } catch (e: TurnException) {
            TurnOutcome.Failure(e.message ?: FALLBACK_ERROR)
        } catch (e: Exception) {
            TurnOutcome.Failure(userFacingError(e))
        }
        applyOutcome(key, threadId, turn.question, outcome)
    }

    private suspend fun createAskSession(
        client: SessionWorkspaceClient,
        parentSessionId: String,
        quote: String,
    ): String {
        val parent = client.getSession(parentSessionId)
        val metadata = buildJsonObject {
            parent.metadata?.forEach { (key, value) -> put(key, value) }
            put("sidechat", JsonPrimitive(true))
            put("askThread", JsonPrimitive(true))
        }
        val model = parent.model?.let { SessionModelDto(id = it.id, providerID = it.providerID, variant = it.variant) }
        val created = client.createSession(
            CreateSessionRequest(
                parentID = parentSessionId,
                title = miniAgentTitle(quote),
                metadata = metadata,
                agent = parent.agent,
                model = model,
            ),
        )
        return created.id
    }

    private suspend fun runAskTurn(
        client: SessionWorkspaceClient,
        askSessionId: String,
        prompt: String,
    ): String {
        val baseline = client.getMessages(askSessionId).map { it.info.id }.toSet()
        client.sendMessageAsync(
            askSessionId,
            SendMessageRequest(parts = listOf(PartInputDto(type = "text", text = prompt))),
        )
        return pollAskReply(client, askSessionId, baseline)
    }

    private suspend fun pollAskReply(
        client: SessionWorkspaceClient,
        askSessionId: String,
        baseline: Set<String>,
    ): String {
        var idlePolls = 0
        var polls = 0
        while (polls < MAX_POLLS) {
            val (step, nextIdlePolls) = pollOnce(client, askSessionId, baseline, idlePolls)
            idlePolls = nextIdlePolls
            if (step is PollStep.Done) return step.reply
            polls++
            if (polls < MAX_POLLS) pollDelay(POLL_INTERVAL_MS)
        }
        return turnFailure(TIMEOUT_ERROR)
    }

    @Suppress("CyclomaticComplexMethod")
    private suspend fun pollOnce(
        client: SessionWorkspaceClient,
        askSessionId: String,
        baseline: Set<String>,
        idlePolls: Int,
    ): Pair<PollStep, Int> {
        val fresh = client.getMessages(askSessionId)
            .filter { it.info.id !in baseline }
            .map(messageMapper::mapWrapperToDomain)
        val assistants = fresh.mapNotNull { it.message as? Message.Assistant }
        assistants.lastOrNull()?.error?.let { error ->
            turnFailure(miniAgentErrorMessage(error))
        }
        val done = assistants.lastOrNull { it.completedAt != null || it.finish != null }
        val statuses = if (done == null) statusLookup(client) else null
        val sawUser = fresh.any { it.message is Message.User }
        val idle = statuses != null && sawUser && !isBusy(statuses[askSessionId])
        val nextIdlePolls = if (idle) idlePolls + 1 else 0
        return when {
            done != null -> {
                val reply = extractMiniAgentReply(fresh) ?: turnFailure(emptyReplyMessage(done.finish))
                PollStep.Done(reply) to idlePolls
            }
            !idle -> PollStep.Continue to 0
            assistants.isNotEmpty() && nextIdlePolls >= IDLE_ACCEPT_POLLS -> {
                val reply = extractMiniAgentReply(fresh)
                    ?: turnFailure(emptyReplyMessage(assistants.last().finish))
                PollStep.Done(reply) to nextIdlePolls
            }
            assistants.isEmpty() && nextIdlePolls >= IDLE_EMPTY_POLLS -> turnFailure(NO_REPLY_ERROR)
            else -> PollStep.Continue to nextIdlePolls
        }
    }

    private fun turnFailure(message: String): Nothing = throw TurnException(message)

    private suspend fun statusLookup(client: SessionWorkspaceClient) = try {
        client.getSessionStatuses(null)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun isBusy(status: SessionStatusDto?): Boolean =
        status != null && status.type != "idle"

    private fun updateAskSessionId(key: MiniAgentSessionKey, threadId: Long, askSessionId: String) {
        synchronized(lock) {
            val thread = sessions[key.storageKey]?.threads?.get(threadId) ?: return
            thread.persisted = thread.persisted.copy(askSessionId = askSessionId)
            publishLocked(key.storageKey)
        }
        persistSoon()
    }

    private fun applyOutcome(
        key: MiniAgentSessionKey,
        threadId: Long,
        question: String,
        outcome: TurnOutcome,
    ) {
        synchronized(lock) {
            val thread = sessions[key.storageKey]?.threads?.get(threadId) ?: return
            if (thread.status !is MiniAgentStatus.Waiting) return
            when (outcome) {
                is TurnOutcome.Success -> {
                    thread.persisted = thread.persisted.copy(
                        messages = thread.persisted.messages + listOf(
                            MiniAgentMessage(MiniAgentRole.User, question),
                            MiniAgentMessage(MiniAgentRole.Assistant, outcome.text),
                        ),
                    )
                    thread.status = MiniAgentStatus.Ready
                }
                is TurnOutcome.Failure -> {
                    thread.status = MiniAgentStatus.Failed(outcome.error, question)
                    if (thread.draft.isBlank()) thread.draft = question
                }
            }
            publishLocked(key.storageKey)
        }
        persistSoon()
    }

    private suspend fun restorePersisted() {
        val raw = try {
            settingsDataStore.miniAgentStateJson.first()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.w(TAG, "Failed to read mini agent state (${e::class.simpleName})")
            null
        } ?: return
        val saved = try {
            json.decodeFromString<Map<String, PersistedMiniAgentSession>>(raw)
        } catch (e: Exception) {
            AppLog.w(TAG, "Ignoring corrupt mini agent state (${e::class.simpleName})")
            return
        }
        synchronized(lock) {
            saved.forEach { (storageKey, session) ->
                val data = sessionData(storageKey)
                session.threads.forEach { persisted ->
                    if (persisted.id > nextThreadId) nextThreadId = persisted.id
                    if (!data.threads.containsKey(persisted.id)) {
                        data.threads[persisted.id] = RuntimeThread(persisted = persisted)
                    }
                }
                if (data.openThreadId == null) {
                    data.openThreadId = session.openThreadId?.takeIf { data.threads.containsKey(it) }
                }
                publishLocked(storageKey)
            }
        }
    }

    private fun persistSoon() {
        scope.launch {
            persistMutex.withLock {
                val snapshot = synchronized(lock) {
                    sessions.mapValues { (_, data) ->
                        PersistedMiniAgentSession(
                            threads = data.threads.values.map { it.persisted },
                            openThreadId = data.openThreadId,
                        )
                    }
                }
                val encoded = try {
                    json.encodeToString(snapshot)
                } catch (e: Exception) {
                    AppLog.w(TAG, "Failed to encode mini agent state (${e::class.simpleName})")
                    return@withLock
                }
                try {
                    settingsDataStore.updateMiniAgentStateJson(encoded)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    AppLog.w(TAG, "Failed to persist mini agent state (${e::class.simpleName})")
                }
            }
        }
    }

    private fun flowFor(storageKey: String): MutableStateFlow<MiniAgentSessionUi> = synchronized(lock) {
        flows.getOrPut(storageKey) {
            MutableStateFlow(sessions[storageKey]?.toUi() ?: MiniAgentSessionUi())
        }
    }

    private fun sessionData(storageKey: String): SessionData = synchronized(lock) {
        sessions.getOrPut(storageKey) { SessionData() }
    }

    private fun publishLocked(storageKey: String) {
        val flow = flows.getOrPut(storageKey) { MutableStateFlow(MiniAgentSessionUi()) }
        flow.value = sessions[storageKey]?.toUi() ?: MiniAgentSessionUi()
    }

    private fun SessionData.toUi(): MiniAgentSessionUi = MiniAgentSessionUi(
        openThreadId = openThreadId?.takeIf { threads.containsKey(it) },
        threads = threads.values.map { runtime ->
            val persisted = runtime.persisted
            MiniAgentThreadUi(
                id = persisted.id,
                quote = persisted.quote,
                anchorKey = persisted.anchorKey,
                quoteStart = persisted.quoteStart,
                quoteEnd = persisted.quoteEnd,
                messages = persisted.messages,
                draft = runtime.draft,
                status = runtime.status,
                layout = persisted.layout,
                highlights = persisted.highlights,
            )
        },
    )

    private fun normalizeQuote(selection: QuoteSelection): NormalizedQuote? {
        val raw = selection.text
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        val leading = raw.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
        val quote = trimmed.take(MAX_QUOTE_CHARS)
        val anchorKey = selection.anchorKey?.takeIf(String::isNotBlank)
        val start = if (anchorKey != null) (selection.start + leading).coerceAtLeast(0) else null
        val end = start?.let { it + quote.length }
        return NormalizedQuote(quote = quote, anchorKey = anchorKey, start = start, end = end)
    }

    private fun PersistedMiniAgentThread.matches(quote: NormalizedQuote): Boolean = when {
        quote.anchorKey != null ->
            anchorKey == quote.anchorKey && quoteStart == quote.start && quoteEnd == quote.end
        anchorKey == null -> this.quote == quote.quote
        else -> false
    }

    private fun userFacingError(error: Exception): String = when (error) {
        is HttpException -> when (error.code()) {
            HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> "Not authorized to use the mini agent."
            HTTP_NOT_FOUND -> "The mini agent session was not found."
            HTTP_TOO_MANY_REQUESTS -> "Rate limited. Try again shortly."
            else -> "Couldn't reach the mini agent. Try again."
        }
        is IOException -> "Couldn't reach the mini agent. Check the connection and try again."
        else -> FALLBACK_ERROR
    }

    private fun miniAgentErrorMessage(error: MessageError): String =
        error.message?.takeIf(String::isNotBlank) ?: FALLBACK_ERROR

    private fun emptyReplyMessage(finish: String?): String {
        val outcome = finish?.takeIf { it.isNotBlank() && it != "stop" }
        return if (outcome == null) NO_REPLY_ERROR else "The mini agent stopped ($outcome) without a text reply."
    }
}

/** Builds the hidden Ask agent's prompt, matching Desktop's mini-agent prompt. */
internal fun buildMiniAgentPrompt(
    quote: String,
    history: List<MiniAgentMessage>,
    question: String,
    hasChild: Boolean,
    followQuote: String? = null,
): String {
    val out = StringBuilder(quote.length + question.length + PROMPT_BUFFER_CHARS)
    out.append(
        "You are a mini Ask agent answering a question about the quoted passage below. " +
            "The parent conversation is available above as context; use it when relevant. " +
            "You may use tools, including agent_lookup and agent_message, to communicate with " +
            "other agents when needed. Reply concisely in Markdown.\n\nQuoted passage:\n",
    )
    appendQuoted(out, quote)
    if (!hasChild && history.isNotEmpty()) {
        appendPromptHistory(out, history)
    }
    if (!followQuote.isNullOrBlank()) {
        out.append("\nQuoted from this mini thread (the user selected this excerpt to ask about):\n")
        appendQuoted(out, followQuote)
    }
    out.append("\nQuestion:\n")
    out.append(question.trim())
    return out.toString()
}

internal fun miniAgentTitle(quote: String): String {
    val line = quote.lineSequence().firstOrNull().orEmpty().trim()
    if (line.isEmpty()) return "Ask"
    val snippet = if (line.length > MAX_TITLE_CHARS) line.take(MAX_TITLE_CHARS) + "…" else line
    return "Ask: $snippet"
}

internal fun extractMiniAgentReply(fresh: List<MessageWithParts>): String? = fresh
    .filter { it.message is Message.Assistant }
    .flatMap { it.parts }
    .filterIsInstance<Part.Text>()
    .filter { !it.synthetic && !it.ignored && it.text.isNotBlank() }
    .joinToString("\n\n") { it.text.trim() }
    .trim()
    .takeIf(String::isNotBlank)

private fun appendQuoted(out: StringBuilder, text: String) {
    text.split('\n').forEach { line ->
        out.append("> ")
        out.append(line)
        out.append('\n')
    }
}

private fun appendPromptHistory(out: StringBuilder, history: List<MiniAgentMessage>) {
    var start = history.size
    var used = 0
    for (index in history.indices.reversed()) {
        val length = history[index].text.length + HISTORY_MESSAGE_OVERHEAD_CHARS
        if (used > 0 && used + length > MAX_PROMPT_HISTORY_CHARS) break
        used += length
        start = index
    }
    out.append("\nEarlier in this mini thread:\n")
    for (message in history.subList(start, history.size)) {
        out.append(if (message.role == MiniAgentRole.User) "User: " else "Assistant: ")
        out.append(message.text.trim())
        out.append("\n\n")
    }
}

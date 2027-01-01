package dev.blazelight.p4oc.ui.screens.chat.miniagent

import dev.blazelight.p4oc.ui.components.chat.AnchorTextBlock
import dev.blazelight.p4oc.ui.components.chat.MiniAgentHighlight
import dev.blazelight.p4oc.ui.components.chat.QuoteHighlightRange
import dev.blazelight.p4oc.ui.components.chat.resolveMiniAgentHighlights
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

/** Session metadata key holding ask threads migrated from another device (e.g. Desktop). */
internal const val MINI_AGENT_THREADS_METADATA_KEY = "miniAgentThreads"

@Serializable
internal data class ServerMiniAgentMessage(
    val role: String,
    val text: String,
)

@Serializable
internal data class ServerMiniAgentThread(
    val sourceKey: String,
    val quote: String,
    val askSessionId: String? = null,
    val createdAt: Long = 0L,
    val messages: List<ServerMiniAgentMessage> = emptyList(),
    val marks: List<String> = emptyList(),
)

internal data class MiniAgentImportedThread(
    val sourceKey: String,
    val quote: String,
    val askSessionId: String?,
    val createdAt: Long,
    val messages: List<MiniAgentMessage>,
    val highlights: List<QuoteHighlightRange>,
    val revision: String = "",
)

/** Content fingerprint used to refresh an already-imported thread when Desktop updates it. */
internal fun ServerMiniAgentThread.revision(): String = listOf(
    quote,
    askSessionId.orEmpty(),
    createdAt.toString(),
    marks.joinToString("\u0000"),
    messages.joinToString("\u0000") { "${it.role}\u0001${it.text}" },
).joinToString("\u0002").hashCode().toString()

private val serverThreadJson = Json { ignoreUnknownKeys = true }

/** Parses migrated threads from session metadata; malformed entries are skipped. */
internal fun parseServerMiniAgentThreads(metadata: JsonObject?): List<ServerMiniAgentThread> {
    val items = metadata?.get(MINI_AGENT_THREADS_METADATA_KEY) as? JsonArray ?: return emptyList()
    return items.mapNotNull { element ->
        runCatching { serverThreadJson.decodeFromJsonElement<ServerMiniAgentThread>(element) }.getOrNull()
    }
}

/** Resolves server thread marks into mobile display ranges, dropping threads with no match. */
internal fun resolveServerMiniAgentThreads(
    records: List<ServerMiniAgentThread>,
    blocks: List<AnchorTextBlock>,
): List<MiniAgentImportedThread> = records.mapNotNull { record ->
    val highlights = resolveMiniAgentHighlights(blocks, record.marks)
    if (highlights.isEmpty() || record.quote.isBlank()) return@mapNotNull null
    MiniAgentImportedThread(
        sourceKey = record.sourceKey,
        quote = record.quote,
        askSessionId = record.askSessionId,
        createdAt = record.createdAt,
        messages = record.messages.map { message ->
            MiniAgentMessage(
                role = if (message.role.equals("assistant", ignoreCase = true)) {
                    MiniAgentRole.Assistant
                } else {
                    MiniAgentRole.User
                },
                text = message.text,
            )
        },
        highlights = highlights,
        revision = record.revision(),
    )
}

/** Flattens every persisted highlight range of every thread into UI highlight entries. */
internal fun miniAgentHighlightsFrom(state: MiniAgentSessionUi): List<MiniAgentHighlight> =
    state.threads.flatMap { thread ->
        val ranges = thread.highlights
            .map { QuoteHighlightRange(it.anchorKey, it.start, it.end) }
            .ifEmpty { legacyHighlightRanges(thread) }
        ranges
            .filter { it.start >= 0 && it.end > it.start }
            .map { range ->
                MiniAgentHighlight(
                    threadId = thread.id,
                    anchorKey = range.anchorKey,
                    start = range.start,
                    end = range.end,
                    isOpen = thread.id == state.openThreadId,
                )
            }
    }

private fun legacyHighlightRanges(thread: MiniAgentThreadUi): List<QuoteHighlightRange> {
    val anchorKey = thread.anchorKey
    val start = thread.quoteStart
    val end = thread.quoteEnd
    return if (anchorKey != null && start != null && end != null) {
        listOf(QuoteHighlightRange(anchorKey, start, end))
    } else {
        emptyList()
    }
}

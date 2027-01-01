package dev.blazelight.p4oc.ui.screens.chat.miniagent

import kotlinx.serialization.Serializable

/** Saved card geometry in dp, relative to the chat body viewport. Null fields use the live default. */
@Serializable
data class MiniAgentLayout(
    val x: Float? = null,
    val y: Float? = null,
    val width: Float? = null,
    val height: Float? = null,
)

@Serializable
enum class MiniAgentRole {
    User,
    Assistant,
}

@Serializable
data class MiniAgentMessage(
    val role: MiniAgentRole,
    val text: String,
)

@Serializable
data class PersistedMiniAgentHighlight(
    val anchorKey: String,
    val start: Int,
    val end: Int,
)

@Serializable
internal data class PersistedMiniAgentThread(
    val id: Long,
    val askSessionId: String? = null,
    val quote: String,
    val anchorKey: String? = null,
    val quoteStart: Int? = null,
    val quoteEnd: Int? = null,
    val messages: List<MiniAgentMessage> = emptyList(),
    val layout: MiniAgentLayout = MiniAgentLayout(),
    val createdAt: Long = 0L,
    val sourceKey: String? = null,
    val highlights: List<PersistedMiniAgentHighlight> = emptyList(),
    val serverRevision: String? = null,
)

@Serializable
internal data class PersistedMiniAgentSession(
    val threads: List<PersistedMiniAgentThread> = emptyList(),
    val openThreadId: Long? = null,
)

data class MiniAgentSessionKey(
    val endpointKey: String,
    val sessionId: String,
) {
    val storageKey: String get() = "$endpointKey|$sessionId"
}

/** In-memory message-list position, retained while a thread's card is hidden by a tab switch. */
data class MiniAgentScroll(
    val index: Int = 0,
    val offset: Int = 0,
    val atBottom: Boolean = false,
)

sealed interface MiniAgentStatus {
    data object Ready : MiniAgentStatus
    data class Waiting(val question: String) : MiniAgentStatus
    data class Failed(val error: String, val question: String) : MiniAgentStatus
}

data class MiniAgentThreadUi(
    val id: Long,
    val quote: String,
    val anchorKey: String?,
    val quoteStart: Int?,
    val quoteEnd: Int?,
    val messages: List<MiniAgentMessage>,
    val draft: String,
    val status: MiniAgentStatus,
    val layout: MiniAgentLayout,
    val highlights: List<PersistedMiniAgentHighlight> = emptyList(),
) {
    val isWaiting: Boolean get() = status is MiniAgentStatus.Waiting
    val pendingQuestion: String? get() = (status as? MiniAgentStatus.Waiting)?.question
    val errorMessage: String? get() = (status as? MiniAgentStatus.Failed)?.error
    val isFreshCompose: Boolean get() = messages.isEmpty() && status is MiniAgentStatus.Ready
    val hasTranscript: Boolean
        get() = messages.isNotEmpty() || status is MiniAgentStatus.Waiting || status is MiniAgentStatus.Failed
    val canSend: Boolean get() = !isWaiting && draft.isNotBlank()
}

data class MiniAgentSessionUi(
    val openThreadId: Long? = null,
    val threads: List<MiniAgentThreadUi> = emptyList(),
) {
    val openThread: MiniAgentThreadUi? get() = threads.firstOrNull { it.id == openThreadId }
}

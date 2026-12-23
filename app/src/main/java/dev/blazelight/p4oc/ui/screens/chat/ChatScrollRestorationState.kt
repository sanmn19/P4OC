package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import dev.blazelight.p4oc.ui.components.chat.hasVisibleUserText

internal enum class InitialTailDecision {
    ScrollToTail,
    KeepRestoredPosition,
    NoContent
}

internal data class MessageAnchor(
    val blockIndex: Int,
    val partId: String? = null,
    val offsetPx: Int = 0,
)

/** User messages and every normal assistant text part, in reading order. */
internal fun navigationAnchors(
    blocks: List<MessageBlock>,
    partOffsets: Map<String, Int>,
): List<MessageAnchor> = buildList {
    blocks.forEachIndexed { blockIndex, block ->
        when (block) {
            is MessageBlock.UserBlock -> if (block.message.hasVisibleUserText()) {
                add(MessageAnchor(blockIndex = blockIndex))
            }
            is MessageBlock.AssistantBlock -> block.messages.forEach { message ->
                message.parts.forEach { part ->
                    if (part.isVisibleAssistantText()) {
                        add(
                            MessageAnchor(
                                blockIndex = blockIndex,
                                partId = part.id,
                                offsetPx = partOffsets[part.id] ?: 0,
                            )
                        )
                    }
                }
            }
        }
    }
}

private const val ANCHOR_TOLERANCE_PX = 2

internal fun previousMessageAnchor(
    anchors: List<MessageAnchor>,
    firstVisibleBlockIndex: Int,
    firstVisibleItemScrollOffset: Int,
): MessageAnchor? {
    if (anchors.isEmpty() || firstVisibleBlockIndex < 0) return null
    return anchors.lastOrNull { anchor ->
        val earlierBlock = anchor.blockIndex < firstVisibleBlockIndex
        val earlierInBlock = anchor.blockIndex == firstVisibleBlockIndex &&
            anchor.offsetPx < firstVisibleItemScrollOffset - ANCHOR_TOLERANCE_PX
        earlierBlock || earlierInBlock
    }
}

internal fun nextMessageAnchor(
    anchors: List<MessageAnchor>,
    firstVisibleBlockIndex: Int,
    firstVisibleItemScrollOffset: Int,
): MessageAnchor? = anchors.firstOrNull { anchor ->
    val laterBlock = anchor.blockIndex > firstVisibleBlockIndex
    val laterInBlock = anchor.blockIndex == firstVisibleBlockIndex &&
        anchor.offsetPx > firstVisibleItemScrollOffset + ANCHOR_TOLERANCE_PX
    laterBlock || laterInBlock
}

internal class ChatScrollRestorationState(
    shouldFollowTail: Boolean = true,
    didInitialTailScroll: Boolean = false,
    hasNewContentWhileAway: Boolean = false,
    showSearch: Boolean = false,
    searchQuery: String = "",
    currentMatchIndex: Int = 0,
) {
    var shouldFollowTail by mutableStateOf(shouldFollowTail)
    var didInitialTailScroll by mutableStateOf(didInitialTailScroll)
    var hasNewContentWhileAway by mutableStateOf(hasNewContentWhileAway)
    var showSearch by mutableStateOf(showSearch)
    var searchQuery by mutableStateOf(searchQuery)
    var currentMatchIndex by mutableIntStateOf(currentMatchIndex)

    fun onScrollSettled(isAtBottom: Boolean) {
        shouldFollowTail = isAtBottom
        if (isAtBottom) {
            hasNewContentWhileAway = false
        }
    }

    /** A user drag has begun; stop following the tail so IME pinning cannot fight the gesture. */
    fun onUserScrollStarted() {
        shouldFollowTail = false
    }

    fun onTailContentChanged(hasRenderableTail: Boolean): Boolean {
        val shouldScrollToTail = didInitialTailScroll && hasRenderableTail && shouldFollowTail
        if (didInitialTailScroll && hasRenderableTail && !shouldFollowTail) {
            hasNewContentWhileAway = true
        }
        return shouldScrollToTail
    }

    fun onJumpToBottom() {
        shouldFollowTail = true
        hasNewContentWhileAway = false
    }

    fun onJumpToMessage() {
        shouldFollowTail = false
    }

    fun shouldPinTailForIme(composerFocused: Boolean, hasRenderableTail: Boolean): Boolean =
        composerFocused && hasRenderableTail && shouldFollowTail

    fun onContentReady(hasRenderableTail: Boolean): InitialTailDecision {
        val decision = when {
            !hasRenderableTail -> InitialTailDecision.NoContent
            didInitialTailScroll -> InitialTailDecision.KeepRestoredPosition
            shouldFollowTail -> InitialTailDecision.ScrollToTail
            else -> InitialTailDecision.KeepRestoredPosition
        }
        if (hasRenderableTail && !didInitialTailScroll) {
            didInitialTailScroll = true
        }
        return decision
    }

    companion object {
        val Saver: Saver<ChatScrollRestorationState, Any> = listSaver(
            save = {
                listOf(
                    it.shouldFollowTail,
                    it.didInitialTailScroll,
                    it.hasNewContentWhileAway,
                    it.showSearch,
                    it.searchQuery,
                    it.currentMatchIndex,
                )
            },
            restore = {
                ChatScrollRestorationState(
                    shouldFollowTail = it[0] as Boolean,
                    didInitialTailScroll = it[1] as Boolean,
                    hasNewContentWhileAway = it[2] as Boolean,
                    showSearch = it[3] as Boolean,
                    searchQuery = it[4] as String,
                    currentMatchIndex = it[5] as Int,
                )
            }
        )
    }
}

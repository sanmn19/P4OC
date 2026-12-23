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

internal fun MessageBlock.isNavigationTarget(): Boolean = when (this) {
    is MessageBlock.UserBlock -> message.hasVisibleUserText()
    is MessageBlock.AssistantBlock -> messages.isNotEmpty()
}

/** Current message when partially scrolled, otherwise the previous one; null at the top. */
internal fun previousMessageBlockIndex(
    blocks: List<MessageBlock>,
    firstVisibleBlockIndex: Int,
    firstVisibleItemScrollOffset: Int,
): Int? {
    val fallback = blocks.indices.lastOrNull { blocks[it].isNavigationTarget() }
    val currentIsTarget = blocks.getOrNull(firstVisibleBlockIndex)?.isNavigationTarget() == true
    val candidate = when {
        blocks.isEmpty() || firstVisibleBlockIndex < 0 -> null
        firstVisibleBlockIndex >= blocks.size -> fallback
        firstVisibleItemScrollOffset > 0 && currentIsTarget -> firstVisibleBlockIndex
        else -> firstVisibleBlockIndex - 1
    }
    var index = candidate
    while (index != null && index >= 0 && !blocks[index].isNavigationTarget()) index--
    return index?.takeIf { it >= 0 }
}

internal sealed class NextMessageNavigation {
    data class Message(val blockIndex: Int) : NextMessageNavigation()
    object EndOfLastMessage : NextMessageNavigation()
    object None : NextMessageNavigation()
}

/** Start of the next message, or the end of the last message when none follows. */
internal fun nextMessageNavigation(
    blocks: List<MessageBlock>,
    firstVisibleBlockIndex: Int,
): NextMessageNavigation {
    if (blocks.isEmpty()) return NextMessageNavigation.None
    val start = if (firstVisibleBlockIndex < 0) 0 else firstVisibleBlockIndex + 1
    val next = (start until blocks.size).firstOrNull { blocks[it].isNavigationTarget() }
    return if (next != null) NextMessageNavigation.Message(next) else NextMessageNavigation.EndOfLastMessage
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

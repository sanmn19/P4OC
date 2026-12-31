package dev.blazelight.p4oc.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SideChatStripLogicTest {

    @Test
    fun pinnedSideChats_returnsFirstThreeOpenByMostRecentlyUpdated_andOverflowCount() {
        val chats = listOf(
            sideChat("a", updatedAt = 10L),
            sideChat("closed-new", updatedAt = 999L, isOpen = false),
            sideChat("b", updatedAt = 30L),
            sideChat("c", updatedAt = 20L),
            sideChat("d", updatedAt = 40L),
            sideChat("e", updatedAt = 5L),
        )

        val (pinned, overflow) = pinnedSideChats(chats)

        assertEquals(listOf("d", "b", "c"), pinned.map { it.sessionId })
        assertEquals(2, overflow)
    }

    @Test
    fun pinnedSideChats_fewerThanLimit_returnsAllOpenWithoutOverflow() {
        val chats = listOf(
            sideChat("old", updatedAt = 1L),
            sideChat("new", updatedAt = 2L),
            sideChat("closed", updatedAt = 3L, isOpen = false),
        )

        val (pinned, overflow) = pinnedSideChats(chats)

        assertEquals(listOf("new", "old"), pinned.map { it.sessionId })
        assertEquals(0, overflow)
    }

    @Test
    fun pinnedSideChats_activeChatComesFirstEvenWhenOlder() {
        val chats = listOf(
            sideChat("newer-inactive", updatedAt = 100L),
            sideChat("older-active", updatedAt = 10L, isActive = true),
            sideChat("newest-inactive", updatedAt = 200L),
        )

        val (pinned, overflow) = pinnedSideChats(chats)

        assertEquals(listOf("older-active", "newest-inactive", "newer-inactive"), pinned.map { it.sessionId })
        assertEquals(0, overflow)
    }

    @Test
    fun pinnedSideChats_activeClosedChatIsNotPinned() {
        val chats = listOf(
            sideChat("active-closed", updatedAt = 100L, isOpen = false, isActive = true),
            sideChat("open", updatedAt = 10L),
        )

        val (pinned, overflow) = pinnedSideChats(chats)

        assertEquals(listOf("open"), pinned.map { it.sessionId })
        assertEquals(0, overflow)
    }

    @Test
    fun pinnedSideChats_exactlyLimit_hasNoOverflow() {
        val chats = (1..MAX_PINNED_SIDE_CHATS).map { sideChat("s$it", updatedAt = it.toLong()) }

        val (pinned, overflow) = pinnedSideChats(chats)

        assertEquals(MAX_PINNED_SIDE_CHATS, pinned.size)
        assertEquals(0, overflow)
    }

    @Test
    fun pinnedSideChats_allClosedOrEmpty_returnsEmpty() {
        val (closedPinned, closedOverflow) = pinnedSideChats(
            listOf(sideChat("a", updatedAt = 1L, isOpen = false)),
        )
        val (emptyPinned, emptyOverflow) = pinnedSideChats(emptyList())

        assertTrue(closedPinned.isEmpty())
        assertEquals(0, closedOverflow)
        assertTrue(emptyPinned.isEmpty())
        assertEquals(0, emptyOverflow)
    }

    @Test
    fun maxPinnedSideChats_isThree() {
        assertEquals(3, MAX_PINNED_SIDE_CHATS)
    }

    @Test
    fun pickerSideChats_listsAllIncludingClosedNewestUpdatedFirst() {
        val chats = listOf(
            sideChat("old", updatedAt = 1L),
            sideChat("closed-new", updatedAt = 100L, isOpen = false),
            sideChat("mid", updatedAt = 50L),
        )

        assertEquals(
            listOf("closed-new", "mid", "old"),
            pickerSideChats(chats).map { it.sessionId },
        )
    }

    private fun sideChat(
        id: String,
        updatedAt: Long,
        isOpen: Boolean = true,
        isActive: Boolean = false,
    ) = SideChatInfo(
        sessionId = id,
        mainSessionId = "ses_main",
        title = "Side $id",
        updatedAt = updatedAt,
        status = null,
        lastLine = null,
        isOpen = isOpen,
        isActive = isActive,
    )
}

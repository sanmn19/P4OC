package dev.blazelight.p4oc.ui.screens.chat

import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.ModelRef
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.domain.model.TokenUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatScrollRestorationTest {

    @Test
    fun sameSessionRestoresAwayFromTailWithNewContentInsteadOfForcingTail() {
        val state = ChatScrollRestorationState()

        state.onContentReady(hasRenderableTail = true)
        state.onScrollSettled(isAtBottom = false)
        state.onTailContentChanged(hasRenderableTail = true)

        assertFalse(state.shouldFollowTail)
        assertTrue(state.didInitialTailScroll)
        assertTrue(state.hasNewContentWhileAway)
    }

    @Test
    fun differentSessionsDoNotShareScrollRestorationState() {
        val sessionA = ChatScrollRestorationState()
        val sessionB = ChatScrollRestorationState()

        sessionA.onContentReady(hasRenderableTail = true)
        sessionA.onScrollSettled(isAtBottom = false)
        sessionA.onTailContentChanged(hasRenderableTail = true)

        assertTrue(sessionB.shouldFollowTail)
        assertFalse(sessionB.didInitialTailScroll)
        assertFalse(sessionB.hasNewContentWhileAway)
    }

    @Test
    fun searchNavigationDisablesFollowTailAndRestoresForSameSessionOnly() {
        val state = ChatScrollRestorationState()
        val otherSession = ChatScrollRestorationState()

        state.onContentReady(hasRenderableTail = true)
        state.shouldFollowTail = false
        state.onTailContentChanged(hasRenderableTail = true)

        assertFalse(state.shouldFollowTail)
        assertTrue(state.hasNewContentWhileAway)
        assertTrue(otherSession.shouldFollowTail)
        assertFalse(otherSession.hasNewContentWhileAway)
    }

    @Test
    fun returningToOlderPositionDoesNotForceTailOnNextContentChange() {
        val state = ChatScrollRestorationState()

        state.onContentReady(hasRenderableTail = true)
        state.onScrollSettled(isAtBottom = false)
        state.onTailContentChanged(hasRenderableTail = true)

        assertFalse(state.shouldFollowTail)
        assertTrue(state.hasNewContentWhileAway)
    }

    @Test
    fun jumpToBottomResumesFollowTailAndClearsNewContentAffordance() {
        val state = ChatScrollRestorationState()

        state.onContentReady(hasRenderableTail = true)
        state.onScrollSettled(isAtBottom = false)
        state.onTailContentChanged(hasRenderableTail = true)
        state.onJumpToBottom()

        assertTrue(state.shouldFollowTail)
        assertFalse(state.hasNewContentWhileAway)
    }

    @Test
    fun previousJumpsToPreviousMessageOfEitherRole() {
        val blocks = listOf(
            userBlock("user-1"),
            assistantBlock("assistant-1"),
            userBlock("user-2"),
            assistantBlock("assistant-2"),
        )

        assertEquals(2, previousMessageBlockIndex(blocks, firstVisibleBlockIndex = 3, firstVisibleItemScrollOffset = 0))
        assertEquals(1, previousMessageBlockIndex(blocks, firstVisibleBlockIndex = 2, firstVisibleItemScrollOffset = 0))
        assertEquals(0, previousMessageBlockIndex(blocks, firstVisibleBlockIndex = 1, firstVisibleItemScrollOffset = 0))
        assertNull(previousMessageBlockIndex(blocks, firstVisibleBlockIndex = 0, firstVisibleItemScrollOffset = 0))
    }

    @Test
    fun partiallyScrolledMessageSnapsToItsStartThenPrevious() {
        val blocks = listOf(userBlock("user-1"), assistantBlock("assistant-1"), userBlock("user-2"))

        assertEquals(2, previousMessageBlockIndex(blocks, 2, 1))
        assertEquals(1, previousMessageBlockIndex(blocks, 2, 0))
        assertEquals(1, previousMessageBlockIndex(blocks, 1, 50))
    }

    @Test
    fun previousFromTrailingRowsTargetsLastMessage() {
        val blocks = listOf(userBlock("user-1"), assistantBlock("assistant-1"))

        assertEquals(1, previousMessageBlockIndex(blocks, blocks.size, 37))
        assertNull(previousMessageBlockIndex(blocks, -1, 0))
        assertNull(previousMessageBlockIndex(emptyList(), 0, 0))
    }

    @Test
    fun previousSkipsInvisibleUserRecords() {
        val blocks = listOf(
            userBlock("user-1"),
            assistantBlock("assistant-1"),
            userBlock("blank-user", text = " \n\t"),
            userBlock("ignored-user", ignored = true),
            userBlock("synthetic-user", synthetic = true),
        )

        assertEquals(1, previousMessageBlockIndex(blocks, 4, 1))
        assertEquals(1, previousMessageBlockIndex(blocks, blocks.size, 0))
    }

    @Test
    fun nextMovesToNextMessageStartOfEitherRole() {
        val blocks = listOf(
            userBlock("user-1"),
            assistantBlock("assistant-1"),
            userBlock("user-2"),
            assistantBlock("assistant-2"),
        )

        assertEquals(NextMessageNavigation.Message(1), nextMessageNavigation(blocks, 0))
        assertEquals(NextMessageNavigation.Message(2), nextMessageNavigation(blocks, 1))
        assertEquals(NextMessageNavigation.Message(3), nextMessageNavigation(blocks, 2))
        assertEquals(NextMessageNavigation.EndOfLastMessage, nextMessageNavigation(blocks, 3))
    }

    @Test
    fun nextFromOlderMessagesHeaderTargetsFirstMessage() {
        val blocks = listOf(userBlock("user-1"), assistantBlock("assistant-1"))

        assertEquals(NextMessageNavigation.Message(0), nextMessageNavigation(blocks, -1))
    }

    @Test
    fun nextAtLastMessageOrAfterMessagesScrollsToTheEnd() {
        val blocks = listOf(userBlock("user-1"), assistantBlock("assistant-1"))

        assertEquals(NextMessageNavigation.EndOfLastMessage, nextMessageNavigation(blocks, 1))
        assertEquals(NextMessageNavigation.EndOfLastMessage, nextMessageNavigation(blocks, blocks.size))
        assertEquals(NextMessageNavigation.None, nextMessageNavigation(emptyList(), 0))
    }

    @Test
    fun jumpToMessageDisablesTailFollowingWithoutClearingNewContent() {
        val state = ChatScrollRestorationState(
            shouldFollowTail = true,
            hasNewContentWhileAway = true,
        )

        state.onJumpToMessage()

        assertFalse(state.shouldFollowTail)
        assertTrue(state.hasNewContentWhileAway)
    }

    @Test
    fun followingTailPinsWhenComposerFocusedAndContentPresent() {
        val state = ChatScrollRestorationState()
        state.onContentReady(hasRenderableTail = true)

        assertTrue(state.shouldPinTailForIme(composerFocused = true, hasRenderableTail = true))
    }

    @Test
    fun scrolledAwayReaderIsNeverPinnedByIme() {
        val state = ChatScrollRestorationState()
        state.onContentReady(hasRenderableTail = true)
        state.onScrollSettled(isAtBottom = false)

        assertFalse(state.shouldPinTailForIme(composerFocused = true, hasRenderableTail = true))
    }

    @Test
    fun userDragStartDisablesImePinAndSettledAtBottomResumesFollowing() {
        val state = ChatScrollRestorationState()
        state.onContentReady(hasRenderableTail = true)

        assertTrue(state.shouldPinTailForIme(composerFocused = true, hasRenderableTail = true))

        state.onUserScrollStarted()
        assertFalse(state.shouldPinTailForIme(composerFocused = true, hasRenderableTail = true))

        state.onScrollSettled(isAtBottom = true)
        assertTrue(state.shouldPinTailForIme(composerFocused = true, hasRenderableTail = true))
    }

    @Test
    fun nonComposerFocusDoesNotPinTail() {
        val state = ChatScrollRestorationState()
        state.onContentReady(hasRenderableTail = true)

        assertFalse(state.shouldPinTailForIme(composerFocused = false, hasRenderableTail = true))
    }

    @Test
    fun freshFollowingTailWithEmptyTranscriptIsNeverPinnedByIme() {
        val state = ChatScrollRestorationState()

        assertFalse(state.shouldPinTailForIme(composerFocused = true, hasRenderableTail = false))
    }

    @Test
    fun contentNotReadyDoesNotConsumeInitialTailRestoration() {
        val state = ChatScrollRestorationState()

        assertEquals(InitialTailDecision.NoContent, state.onContentReady(hasRenderableTail = false))
        assertFalse(state.didInitialTailScroll)

        assertEquals(InitialTailDecision.ScrollToTail, state.onContentReady(hasRenderableTail = true))
        assertTrue(state.didInitialTailScroll)
    }

    @Test
    fun initialTailRestorationHappensOnceAndDoesNotOverrideRestoredAwayPosition() {
        val state = ChatScrollRestorationState()

        assertEquals(InitialTailDecision.ScrollToTail, state.onContentReady(hasRenderableTail = true))
        state.onScrollSettled(isAtBottom = false)

        assertEquals(InitialTailDecision.KeepRestoredPosition, state.onContentReady(hasRenderableTail = true))
        assertFalse(state.shouldFollowTail)
    }

    private fun userBlock(
        id: String,
        text: String = id,
        synthetic: Boolean = false,
        ignored: Boolean = false,
    ): MessageBlock.UserBlock = MessageBlock.UserBlock(
        message = MessageWithParts(
            message = Message.User(
                id = id,
                sessionID = "session-1",
                createdAt = 1L,
                agent = "general",
                model = ModelRef(providerID = "provider-1", modelID = "model-1"),
            ),
            parts = listOf(
                Part.Text(
                    id = "part-$id",
                    sessionID = "session-1",
                    messageID = id,
                    text = text,
                    synthetic = synthetic,
                    ignored = ignored,
                ),
            ),
        ),
    )

    private fun assistantBlock(id: String = "assistant"): MessageBlock.AssistantBlock =
        MessageBlock.AssistantBlock(
            messages = listOf(
                MessageWithParts(
                    message = Message.Assistant(
                        id = id,
                        sessionID = "session-1",
                        createdAt = 1L,
                        parentID = "user-1",
                        providerID = "provider-1",
                        modelID = "model-1",
                        mode = "build",
                        agent = "general",
                        cost = 0.0,
                        tokens = TokenUsage(input = 0, output = 0),
                    ),
                    parts = listOf(
                        Part.Text(
                            id = "part-$id",
                            sessionID = "session-1",
                            messageID = id,
                            text = id,
                        ),
                    ),
                ),
            ),
        )
}

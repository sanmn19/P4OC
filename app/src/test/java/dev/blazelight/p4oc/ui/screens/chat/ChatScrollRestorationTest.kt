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
    fun tailItemIndexCountsOlderRowBlocksAndTrailingCards() {
        assertEquals(4, chatListTailItemIndex(olderItemCount = 1, messageBlockCount = 2, trailingItemCount = 2))
        assertEquals(0, chatListTailItemIndex(olderItemCount = 0, messageBlockCount = 1, trailingItemCount = 0))
        assertEquals(-1, chatListTailItemIndex(olderItemCount = 0, messageBlockCount = 0, trailingItemCount = 0))
    }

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

    @Test
    fun navigationAnchorsIncludeUserMessagesAndNormalAssistantText() {
        val mixed = assistantBlockWithParts(
            id = "assistant-mixed",
            parts = listOf(
                Part.Reasoning(id = "r", sessionID = "session-1", messageID = "assistant-mixed", text = "thinking"),
                Part.Text(id = "text-1", sessionID = "session-1", messageID = "assistant-mixed", text = "answer"),
                Part.Text(id = "text-blank", sessionID = "session-1", messageID = "assistant-mixed", text = " "),
                Part.Text(
                    id = "text-ignored",
                    sessionID = "session-1",
                    messageID = "assistant-mixed",
                    text = "hidden",
                    ignored = true,
                ),
                Part.Text(id = "text-2", sessionID = "session-1", messageID = "assistant-mixed", text = "more"),
            ),
        )
        val blocks = listOf(userBlock("user-1"), assistantReasoningBlock("assistant-reasoning"), mixed)

        assertEquals(
            listOf(
                MessageAnchor(0),
                MessageAnchor(2, "text-1", 120),
                MessageAnchor(2, "text-2", 240),
            ),
            navigationAnchors(blocks, mapOf("text-1" to 120, "text-2" to 240)),
        )
    }

    @Test
    fun previousAndNextStepBetweenAnchors() {
        val anchors = listOf(
            MessageAnchor(0),
            MessageAnchor(1, "a1", 100),
            MessageAnchor(2, "a2", 80),
            MessageAnchor(4, "a4", 50),
        )

        // Aligned at a1: previous is the user message, next is the following AI text.
        assertEquals(MessageAnchor(0), previousMessageAnchor(anchors, 1, 100))
        assertEquals(MessageAnchor(2, "a2", 80), nextMessageAnchor(anchors, 1, 100))
        // Scrolled past a1's text: previous snaps back to it; next continues forward.
        assertEquals(MessageAnchor(1, "a1", 100), previousMessageAnchor(anchors, 1, 400))
        assertEquals(MessageAnchor(2, "a2", 80), nextMessageAnchor(anchors, 1, 400))
        // Before a2's text (reasoning/header at the top): next targets a2, previous is a1.
        assertEquals(MessageAnchor(1, "a1", 100), previousMessageAnchor(anchors, 2, 10))
        assertEquals(MessageAnchor(2, "a2", 80), nextMessageAnchor(anchors, 2, 10))
        // At the last anchor: next is null (scroll to the end); previous is the one before.
        assertEquals(MessageAnchor(2, "a2", 80), previousMessageAnchor(anchors, 4, 50))
        assertNull(nextMessageAnchor(anchors, 4, 50))
        // After all messages: previous is the last anchor, next is null.
        assertEquals(MessageAnchor(4, "a4", 50), previousMessageAnchor(anchors, 5, 0))
        assertNull(nextMessageAnchor(anchors, 5, 0))
        // Before the first message: no previous; next is the first anchor.
        assertNull(previousMessageAnchor(anchors, -1, 0))
        assertEquals(MessageAnchor(0), nextMessageAnchor(anchors, -1, 0))
    }

    @Test
    fun navigationAnchorsIgnoreReasoningOnlyAndInvisibleUserBlocks() {
        val blocks = listOf(
            assistantReasoningBlock("r1"),
            assistantReasoningBlock("r2"),
            userBlock("blank", text = " "),
            userBlock("synthetic", synthetic = true),
            userBlock("ignored", ignored = true),
        )

        val anchors = navigationAnchors(blocks, emptyMap())

        assertTrue(anchors.isEmpty())
        assertNull(previousMessageAnchor(anchors, blocks.size, 0))
        assertNull(nextMessageAnchor(anchors, 0, 0))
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

    private fun assistantReasoningBlock(id: String): MessageBlock.AssistantBlock =
        assistantBlockWithParts(
            id = id,
            parts = listOf(
                Part.Reasoning(
                    id = "part-$id",
                    sessionID = "session-1",
                    messageID = id,
                    text = "thinking",
                ),
            ),
        )

    private fun assistantBlockWithParts(id: String, parts: List<Part>): MessageBlock.AssistantBlock =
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
                    parts = parts,
                ),
            ),
        )
}

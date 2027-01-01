package dev.blazelight.p4oc.ui.screens.chat.miniagent

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MiniAgentWindowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun miniAgentWindow_showsQuoteTranscript_dismisses_sends_andDrafts() {
        val thread = mutableStateOf(thread(draft = ""))
        var closed = 0
        var sent = 0
        setWindow(thread, onClose = { closed++ }, onSend = { sent++ })

        composeRule.onNodeWithTag("mini_agent_window").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_agent_quote").assertIsDisplayed()
        composeRule.onNodeWithText("quoted line").assertIsDisplayed()
        composeRule.onNodeWithText("First question").assertIsDisplayed()
        composeRule.onNodeWithText("First answer").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_agent_send").assertIsNotEnabled()

        composeRule.onNodeWithTag("mini_agent_input").performClick()
        composeRule.onNodeWithTag("mini_agent_input").performTextInput("follow up")
        composeRule.waitForIdle()
        assertEquals("follow up", thread.value.draft)
        composeRule.onNodeWithTag("mini_agent_send").assertIsEnabled().performClick()
        composeRule.runOnIdle { assertEquals(1, sent) }

        composeRule.onNodeWithTag("mini_agent_close").performClick()
        composeRule.runOnIdle { assertEquals(1, closed) }
    }

    @Test
    fun miniAgentWindow_headerDragMovesAndCornerDragResizesWithinBounds() {
        val thread = mutableStateOf(thread(draft = ""))
        val layouts = mutableListOf<MiniAgentLayout>()
        setWindow(
            thread = thread,
            onLayoutChange = { layout ->
                layouts += layout
                thread.value = thread.value.copy(layout = layout)
            },
        )
        val initialBounds = composeRule.onNodeWithTag("mini_agent_window").fetchSemanticsNode().boundsInRoot
        val rootBounds = composeRule.onRoot().fetchSemanticsNode().boundsInRoot

        composeRule.onNodeWithTag("mini_agent_header").performTouchInput {
            swipe(
                start = center,
                end = center + Offset(-80f, 50f),
                durationMillis = 250,
            )
        }
        composeRule.waitForIdle()
        val movedBounds = composeRule.onNodeWithTag("mini_agent_window").fetchSemanticsNode().boundsInRoot
        assertTrue("window should move left", movedBounds.left < initialBounds.left)
        assertTrue("window should move down", movedBounds.top > initialBounds.top)
        assertEquals(1, layouts.size)

        composeRule.onNodeWithTag("mini_agent_resize_corner").performTouchInput {
            swipe(
                start = center,
                end = center + Offset(90f, 90f),
                durationMillis = 250,
            )
        }
        composeRule.waitForIdle()
        val resizedBounds = composeRule.onNodeWithTag("mini_agent_window").fetchSemanticsNode().boundsInRoot
        assertTrue("corner drag should widen the window", resizedBounds.width > movedBounds.width)
        assertTrue("corner drag should heighten the window", resizedBounds.height > movedBounds.height)
        assertTrue("resize must stay inside the viewport", resizedBounds.right <= rootBounds.right)
        assertTrue("resize must remain above the viewport bottom", resizedBounds.bottom <= rootBounds.bottom)
        assertTrue(layouts.size >= 2)
    }

    @Test
    fun miniAgentWindow_waitingStateShowsPendingQuestionAndThinking() {
        val thread = mutableStateOf(
            thread(draft = "next", status = MiniAgentStatus.Waiting("Follow-up question")),
        )
        setWindow(thread)

        composeRule.onNodeWithText("Follow-up question").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_agent_thinking").assertIsDisplayed()
        composeRule.onNodeWithText("Thinking…").assertIsDisplayed()
        composeRule.onNodeWithTag("mini_agent_send").assertIsNotEnabled()
    }

    @Test
    fun miniAgentWindow_failedStateShowsReadableError() {
        val connectionError = "Couldn’t reach the mini agent. Check the connection and try again."
        val thread = mutableStateOf(
            thread(
                draft = "Retry me",
                status = MiniAgentStatus.Failed(connectionError, "Retry me"),
            ),
        )
        setWindow(thread)

        composeRule.onNodeWithTag("mini_agent_error").assertIsDisplayed()
        composeRule.onNodeWithText("Couldn’t get an answer. Try again.").assertIsDisplayed()
        composeRule.onNodeWithText(connectionError).assertIsDisplayed()
        composeRule.onNodeWithTag("mini_agent_send").assertIsEnabled()
    }

    private fun setWindow(
        thread: androidx.compose.runtime.MutableState<MiniAgentThreadUi>,
        onClose: () -> Unit = {},
        onSend: () -> Unit = {},
        onLayoutChange: (MiniAgentLayout) -> Unit = {},
    ) {
        composeRule.setContent {
            PocketCodeTheme {
                Box(modifier = Modifier.requiredSize(400.dp, 700.dp)) {
                    MiniAgentWindow(
                        thread = thread.value,
                        initialScroll = MiniAgentScroll(),
                        actions = MiniAgentWindowActions(
                            onClose = onClose,
                            onDraftChange = { text -> thread.value = thread.value.copy(draft = text) },
                            onSend = onSend,
                            onLayoutChange = onLayoutChange,
                            onScroll = {},
                        ),
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }

    private fun thread(
        draft: String,
        status: MiniAgentStatus = MiniAgentStatus.Ready,
    ): MiniAgentThreadUi = MiniAgentThreadUi(
        id = 1L,
        quote = "quoted line",
        anchorKey = "anchor-1",
        quoteStart = 0,
        quoteEnd = 11,
        messages = listOf(
            MiniAgentMessage(MiniAgentRole.User, "First question"),
            MiniAgentMessage(MiniAgentRole.Assistant, "First answer"),
        ),
        draft = draft,
        status = status,
        layout = MiniAgentLayout(),
    )
}

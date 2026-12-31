package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatInputBarDictationScrollTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun dictatedTextBeyondFieldHeight_keepsLatestWordsScrolledIntoView() {
        val value = mutableStateOf("")
        val scrollState = ScrollState(0)
        composeRule.setContent {
            PocketCodeTheme {
                ChatInputBar(
                    value = value.value,
                    onValueChange = { value.value = it },
                    onSend = { true },
                    isLoading = false,
                    enabled = true,
                    inputScrollState = scrollState,
                )
            }
        }

        val longDictation = (1..90).joinToString(" ") { "word$it" }
        composeRule.runOnIdle { value.value = longDictation }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chat_input").assertTextContains(longDictation)
        composeRule.runOnIdle {
            assertTrue("field should overflow its max height", scrollState.maxValue > 0)
            assertEquals(scrollState.maxValue, scrollState.value)
        }

        val longerDictation = "$longDictation and the newest words"
        composeRule.runOnIdle { value.value = longerDictation }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(scrollState.maxValue, scrollState.value)
        }
    }
}

package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatInputBarActiveFocusTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun initialFocusRequest_waitsUntilTabBecomesActive() {
        val active = mutableStateOf(false)
        composeRule.setContent {
            PocketCodeTheme {
                ChatInputBar(
                    value = "",
                    onValueChange = {},
                    onSend = { true },
                    isLoading = false,
                    enabled = true,
                    requestFocus = true,
                    isActiveTab = { active.value },
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input").assertIsNotFocused()

        composeRule.runOnIdle { active.value = true }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("chat_input").assertIsFocused()
    }
}

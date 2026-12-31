package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.ui.screens.chat.MAX_QUOTE_CHARS
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ChatInputBarQuoteTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun quoteCard_showsQuoteText_andRemoveButtonInvokesCallback() {
        var removeCalls = 0
        composeRule.setContent {
            PocketCodeTheme {
                ChatInputBar(
                    value = "",
                    onValueChange = {},
                    onSend = { true },
                    isLoading = false,
                    enabled = true,
                    quoteText = "quoted line one\nquoted line two",
                    onRemoveQuote = { removeCalls++ },
                )
            }
        }

        composeRule.onNodeWithTag("composer_quote").assertIsDisplayed()
        composeRule.onNodeWithText("quoted line one", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_quote_truncated").assertDoesNotExist()

        composeRule.onNodeWithTag("composer_quote_remove").performClick()

        composeRule.runOnIdle { assertEquals(1, removeCalls) }
    }

    @Test
    fun quoteCard_showsTruncationIndicatorWhenQuoteWasBounded() {
        composeRule.setContent {
            PocketCodeTheme {
                ChatInputBar(
                    value = "",
                    onValueChange = {},
                    onSend = { true },
                    isLoading = false,
                    enabled = true,
                    quoteText = "x".repeat(MAX_QUOTE_CHARS),
                    quoteTruncated = true,
                )
            }
        }

        composeRule.onNodeWithTag("composer_quote").assertIsDisplayed()
        composeRule.onNodeWithTag("composer_quote_truncated")
            .assertIsDisplayed()
            .assertTextEquals(context.getString(R.string.composer_quote_truncated, MAX_QUOTE_CHARS))
    }

    @Test
    fun sendButton_enabledWhenOnlyQuotePresent() {
        var sendCalls = 0
        composeRule.setContent {
            PocketCodeTheme {
                ChatInputBar(
                    value = "",
                    onValueChange = {},
                    onSend = {
                        sendCalls++
                        true
                    },
                    isLoading = false,
                    enabled = true,
                    quoteText = "quoted only",
                )
            }
        }

        composeRule.onNodeWithTag("send_button").assertIsEnabled().performClick()

        composeRule.runOnIdle { assertEquals(1, sendCalls) }
    }

    @Test
    fun quoteCard_hiddenWithoutQuote_andSendDisabledWhenEmpty() {
        composeRule.setContent {
            PocketCodeTheme {
                ChatInputBar(
                    value = "",
                    onValueChange = {},
                    onSend = { true },
                    isLoading = false,
                    enabled = true,
                )
            }
        }

        composeRule.onNodeWithTag("composer_quote").assertDoesNotExist()
        composeRule.onNodeWithTag("send_button").assertIsNotEnabled()
    }
}

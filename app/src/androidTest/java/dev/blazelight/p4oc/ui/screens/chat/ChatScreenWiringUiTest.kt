package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.ui.components.chat.ChatInputBar
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * Exercises the ChatScreen wiring helpers that cannot be mounted through the full screen without
 * Koin/voice dependencies: side-chat picker/open/close routing and composer quote/focus wiring.
 */
@RunWith(AndroidJUnit4::class)
class ChatScreenWiringUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pickerSelection_reopensOnce_andOpensExactlyOnceViaOpenRequestFlow() {
        val requests = MutableSharedFlow<String>(extraBufferCapacity = 16)
        val reopened = CopyOnWriteArrayList<String>()
        val opened = CopyOnWriteArrayList<String>()
        val pickerVisible = mutableStateOf(true)
        composeRule.setContent {
            PocketCodeTheme {
                ChatSideChatWiring(
                    isSubAgent = false,
                    sideChats = listOf(
                        sideChatInfo("closed-side", title = "Closed side", updatedAt = 10L, isOpen = false),
                        sideChatInfo("open-side", title = "Open side", updatedAt = 20L, isOpen = true),
                    ),
                    mainChat = null,
                    openSideChatRequests = requests,
                    closeSideChat = {},
                    reopenSideChat = { sideChatId ->
                        reopened += sideChatId
                        requests.tryEmit(sideChatId)
                    },
                    onOpenSideChat = { opened += it },
                    onOpenMainChat = {},
                    onCloseSideChatTab = {},
                    showPicker = pickerVisible.value,
                    onShowPickerChange = { pickerVisible.value = it },
                ) { }
            }
        }

        composeRule.onNodeWithTag("side_chat_picker_row_closed-side")
            .assertExists()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 2_000L) { opened.size == 1 }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(listOf("closed-side"), reopened.toList())
            assertEquals(listOf("closed-side"), opened.toList())
            assertFalse(pickerVisible.value)
        }
        composeRule.onNodeWithTag("side_chat_picker").assertDoesNotExist()
    }

    @Test
    fun closingPinnedRow_closesSideChatAndTab_andRowTapRoutesThroughViewModelThenOpens() {
        val closed = mutableListOf<String>()
        val closedTabs = mutableListOf<String>()
        val reopened = mutableListOf<String>()
        val opened = CopyOnWriteArrayList<String>()
        val events = CopyOnWriteArrayList<String>()
        val requests = MutableSharedFlow<String>(extraBufferCapacity = 16)
        composeRule.setContent {
            PocketCodeTheme {
                ChatSideChatWiring(
                    isSubAgent = false,
                    sideChats = listOf(sideChatInfo("s1", title = "One", updatedAt = 5L)),
                    mainChat = null,
                    openSideChatRequests = requests,
                    closeSideChat = { closed += it },
                    reopenSideChat = { sideChatId ->
                        reopened += sideChatId
                        events += "reopen:$sideChatId"
                        requests.tryEmit(sideChatId)
                    },
                    onOpenSideChat = {
                        events += "open:$it"
                        opened += it
                    },
                    onOpenMainChat = {},
                    onCloseSideChatTab = { closedTabs += it },
                    showPicker = false,
                    onShowPickerChange = {},
                ) { }
            }
        }

        composeRule.onNodeWithTag("side_chat_close_s1").performClick()
        composeRule.onNodeWithTag("side_chat_row_s1").performClick()
        composeRule.waitUntil(timeoutMillis = 2_000L) { opened.size == 1 }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(listOf("s1"), closed)
            assertEquals(listOf("s1"), closedTabs)
            assertEquals(listOf("s1"), reopened)
            assertEquals(listOf("s1"), opened.toList())
            assertEquals(listOf("reopen:s1", "open:s1"), events.toList())
        }
    }

    @Test
    fun mainChatBranch_showsMainChatRowInsteadOfStrip_andOpensMainChat() {
        val openedMain = mutableListOf<String>()
        composeRule.setContent {
            PocketCodeTheme {
                ChatSideChatWiring(
                    isSubAgent = false,
                    sideChats = listOf(sideChatInfo("s1", updatedAt = 1L)),
                    mainChat = MainChatRef("ses_main", "Main title", 10L),
                    openSideChatRequests = emptyFlow(),
                    closeSideChat = {},
                    reopenSideChat = {},
                    onOpenSideChat = {},
                    onOpenMainChat = { openedMain += it },
                    onCloseSideChatTab = {},
                    showPicker = false,
                    onShowPickerChange = {},
                ) { }
            }
        }

        composeRule.onNodeWithTag("side_chat_strip").assertDoesNotExist()
        composeRule.onNodeWithTag("main_chat_row").assertIsDisplayed().performClick()
        composeRule.runOnIdle { assertEquals(listOf("ses_main"), openedMain) }
    }

    @Test
    fun openRequestFlow_forwardsEachRequestToOnOpenSideChat() {
        val requests = MutableSharedFlow<String>(extraBufferCapacity = 16)
        val opened = CopyOnWriteArrayList<String>()
        composeRule.setContent {
            PocketCodeTheme {
                ChatSideChatWiring(
                    isSubAgent = false,
                    sideChats = emptyList(),
                    mainChat = null,
                    openSideChatRequests = requests,
                    closeSideChat = {},
                    reopenSideChat = {},
                    onOpenSideChat = { opened += it },
                    onOpenMainChat = {},
                    onCloseSideChatTab = {},
                    showPicker = false,
                    onShowPickerChange = {},
                ) { }
            }
        }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            requests.tryEmit("from-btw")
            requests.tryEmit("from-quote")
        }
        composeRule.waitUntil(timeoutMillis = 2_000L) { opened.size == 2 }
        composeRule.waitForIdle()

        composeRule.runOnIdle {
            assertEquals(listOf("from-btw", "from-quote"), opened.toList())
        }
    }

    @Test
    fun quoteCard_removeCallback_truncationAndFocusToken_wiredFromChatUiState() {
        val state = mutableStateOf(
            ChatUiState(
                quoteText = "quoted line",
                quoteTruncated = true,
                composerFocusRequestId = 0L,
            ),
        )
        val removeCalls = AtomicInteger()
        composeRule.setContent {
            PocketCodeTheme {
                ChatComposerQuoteWiring(
                    uiState = state.value,
                    onRemoveQuote = { removeCalls.incrementAndGet() },
                ) { quoteText, quoteTruncated, onRemoveQuote, focusRequestId ->
                    ChatInputBar(
                        value = "",
                        onValueChange = {},
                        onSend = { true },
                        isLoading = false,
                        enabled = true,
                        quoteText = quoteText,
                        quoteTruncated = quoteTruncated,
                        onRemoveQuote = onRemoveQuote,
                        focusRequestId = focusRequestId,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("composer_quote").assertIsDisplayed()
        composeRule.onNodeWithText("quoted line", substring = true).assertIsDisplayed()
        composeRule.onNodeWithTag("composer_quote_truncated").assertIsDisplayed()
        composeRule.onNodeWithTag("chat_input").assertIsNotFocused()

        composeRule.runOnIdle { state.value = state.value.copy(composerFocusRequestId = 1L) }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input").assertIsFocused()

        composeRule.onNodeWithTag("composer_quote_remove").performClick()
        composeRule.runOnIdle {
            assertEquals(1, removeCalls.get())
            // Mirrors viewModel.removeQuote() clearing ChatUiState quote state.
            state.value = state.value.copy(quoteText = "", quoteTruncated = false)
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("composer_quote").assertDoesNotExist()
    }

    @Suppress("LongParameterList")
    private fun sideChatInfo(
        id: String,
        title: String = "Side $id",
        updatedAt: Long = 0L,
        isOpen: Boolean = true,
    ) = SideChatInfo(
        sessionId = id,
        mainSessionId = "ses_main",
        title = title,
        updatedAt = updatedAt,
        status = null,
        lastLine = null,
        isOpen = isOpen,
    )
}

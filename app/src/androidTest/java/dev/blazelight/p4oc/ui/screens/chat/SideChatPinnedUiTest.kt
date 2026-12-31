package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertContentDescriptionEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.core.network.ConnectionState
import dev.blazelight.p4oc.domain.model.Session
import dev.blazelight.p4oc.domain.model.SessionStatus
import dev.blazelight.p4oc.ui.components.chat.ChatInputBar
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SideChatPinnedUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun mainChatStrip_capsAtThreeOpenRows_showsMoreRow_andHidesClosed() {
        val chats = listOf(
            sideChatInfo("s1", updatedAt = 1L),
            sideChatInfo("s2", updatedAt = 2L),
            sideChatInfo("s3", updatedAt = 3L),
            sideChatInfo("s4", updatedAt = 4L),
            sideChatInfo("s5", updatedAt = 5L),
            sideChatInfo("closed", updatedAt = 99L, isOpen = false),
        )
        var moreCalls = 0
        composeRule.setContent {
            PocketCodeTheme {
                SideChatStrip(
                    sideChats = chats,
                    onOpen = {},
                    onClose = {},
                    onMore = { moreCalls++ },
                )
            }
        }

        composeRule.onNodeWithTag("side_chat_strip").assertIsDisplayed()
        composeRule.onNodeWithTag("side_chat_row_s5").assertIsDisplayed()
        composeRule.onNodeWithTag("side_chat_row_s4").assertIsDisplayed()
        composeRule.onNodeWithTag("side_chat_row_s3").assertIsDisplayed()
        composeRule.onNodeWithTag("side_chat_row_s2").assertDoesNotExist()
        composeRule.onNodeWithTag("side_chat_row_s1").assertDoesNotExist()
        composeRule.onNodeWithTag("side_chat_row_closed").assertDoesNotExist()

        composeRule.onNodeWithText("+2 more side chats").assertIsDisplayed()
        composeRule.onNodeWithTag("side_chat_more")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        composeRule.runOnIdle { assertEquals(1, moreCalls) }
    }

    @Test
    fun mainChatStrip_placesActiveRowFirstEvenWhenOlder() {
        val chats = listOf(
            sideChatInfo("newer-inactive", updatedAt = 20L),
            sideChatInfo("older-active", updatedAt = 10L, isActive = true),
        )
        composeRule.setContent {
            PocketCodeTheme {
                SideChatStrip(
                    sideChats = chats,
                    onOpen = {},
                    onClose = {},
                    onMore = {},
                )
            }
        }

        val activeTop = composeRule.onNodeWithTag("side_chat_row_older-active")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
            .top
        val inactiveTop = composeRule.onNodeWithTag("side_chat_row_newer-inactive")
            .assertIsDisplayed()
            .fetchSemanticsNode()
            .boundsInRoot
            .top
        assertTrue("active row should be above inactive row", activeTop < inactiveTop)
    }

    @Test
    fun sideChatStrip_rowShowsStatusLabelTitleLastLine_andInvokesOpenAndClose() {
        val chat = sideChatInfo(
            "s1",
            title = "Investigate bug",
            updatedAt = 10L,
            status = SessionStatus.Busy,
            lastLine = "Looking at the parser",
        )
        val opened = mutableListOf<String>()
        val closed = mutableListOf<String>()
        composeRule.setContent {
            PocketCodeTheme {
                SideChatStrip(
                    sideChats = listOf(chat),
                    onOpen = { opened += it },
                    onClose = { closed += it },
                    onMore = {},
                )
            }
        }

        composeRule.onNodeWithText("side chat").assertIsDisplayed()
        composeRule.onNodeWithText("Investigate bug").assertIsDisplayed()
        composeRule.onNodeWithText("Looking at the parser").assertIsDisplayed()
        composeRule.onNodeWithTag("session_status_dot_busy", useUnmergedTree = true).assertExists()

        composeRule.onNodeWithTag("side_chat_row_s1")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction()
            .performClick()
        composeRule.onNodeWithTag("side_chat_close_s1")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertContentDescriptionEquals(context.getString(R.string.side_chat_close_description))
            .performClick()

        composeRule.runOnIdle {
            assertEquals(listOf("s1"), opened)
            assertEquals(listOf("s1"), closed)
        }
    }

    @Test
    fun mainChatRow_showsLabelTitle_andInvokesOpen() {
        var opens = 0
        composeRule.setContent {
            PocketCodeTheme {
                MainChatRow(
                    mainChat = MainChatRef("ses_main", "Release plan", 5L),
                    onOpen = { opens++ },
                )
            }
        }

        composeRule.onNodeWithText("main chat").assertIsDisplayed()
        composeRule.onNodeWithText("Release plan").assertIsDisplayed()
        composeRule.onNodeWithTag("main_chat_row")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .assertHasClickAction()
            .performClick()
        composeRule.runOnIdle { assertEquals(1, opens) }
    }

    @Test
    fun sideChatPicker_listsAllIncludingClosed_andSelects() {
        val chats = listOf(
            sideChatInfo("old", title = "Old side", updatedAt = 1L, isOpen = true),
            sideChatInfo("closed-new", title = "Closed side", updatedAt = 99L, isOpen = false),
            sideChatInfo("mid", title = "Mid side", updatedAt = 50L, isOpen = true),
        )
        val selected = mutableListOf<String>()
        composeRule.setContent {
            PocketCodeTheme {
                SideChatPicker(
                    sideChats = chats,
                    onSelect = { selected += it },
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("side_chat_picker").assertExists()
        composeRule.onNodeWithTag("side_chat_picker_row_old").assertExists()
        composeRule.onNodeWithTag("side_chat_picker_row_closed-new").assertExists()
        composeRule.onNodeWithTag("side_chat_picker_row_mid").assertExists()
        composeRule.onNodeWithText("Closed side").assertExists()
        composeRule.onNodeWithText("closed").assertExists()

        composeRule.onNodeWithTag("side_chat_picker_row_closed-new")
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .performClick()
        composeRule.runOnIdle { assertEquals(listOf("closed-new"), selected) }
    }

    @Test
    fun sideChatPicker_showsEmptyState() {
        composeRule.setContent {
            PocketCodeTheme {
                SideChatPicker(
                    sideChats = emptyList(),
                    onSelect = {},
                    onDismiss = {},
                )
            }
        }

        composeRule.onNodeWithTag("side_chat_picker").assertExists()
        composeRule.onNodeWithTag("side_chat_picker_empty").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.side_chats_empty)).assertIsDisplayed()
    }

    @Test
    fun overflowSideChatsAction_opensPicker_andSelectingInvokesOpen() {
        val chats = listOf(
            sideChatInfo("open-side", title = "Open side", updatedAt = 20L, isOpen = true),
            sideChatInfo("closed-side", title = "Closed side", updatedAt = 10L, isOpen = false),
        )
        val opened = mutableListOf<String>()
        composeRule.setContent {
            PocketCodeTheme {
                var showPicker by remember { mutableStateOf(false) }
                Column {
                    ChatTopBar(
                        title = "Main chat",
                        connectionState = ConnectionState.Connected,
                        serverName = "test",
                        onBack = {},
                        onTerminal = {},
                        onFiles = {},
                        onSearch = {},
                        onCommands = {},
                        onViewChanges = {},
                        onSideChats = { showPicker = true },
                    )
                    if (showPicker) {
                        SideChatPicker(
                            sideChats = chats,
                            onSelect = { id ->
                                opened += id
                                showPicker = false
                            },
                            onDismiss = { showPicker = false },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("chat_overflow_button").performClick()
        composeRule.onNodeWithTag("chat_side_chats_action").assertExists().performClick()

        composeRule.onNodeWithTag("side_chat_picker").assertExists()
        composeRule.onNodeWithTag("side_chat_picker_row_open-side").assertExists()
        composeRule.onNodeWithTag("side_chat_picker_row_closed-side")
            .assertExists()
            .performClick()

        composeRule.runOnIdle { assertEquals(listOf("closed-side"), opened) }
        composeRule.onNodeWithTag("side_chat_picker").assertDoesNotExist()
    }

    @Test
    fun overflowSideChatsAction_opensEmptyPickerWhenNoSideChats() {
        composeRule.setContent {
            PocketCodeTheme {
                var showPicker by remember { mutableStateOf(false) }
                Column {
                    ChatTopBar(
                        title = "Main chat",
                        connectionState = ConnectionState.Connected,
                        serverName = "test",
                        onBack = {},
                        onTerminal = {},
                        onFiles = {},
                        onSearch = {},
                        onCommands = {},
                        onViewChanges = {},
                        onSideChats = { showPicker = true },
                    )
                    if (showPicker) {
                        SideChatPicker(
                            sideChats = emptyList(),
                            onSelect = {},
                            onDismiss = { showPicker = false },
                        )
                    }
                }
            }
        }

        composeRule.onNodeWithTag("chat_overflow_button").performClick()
        composeRule.onNodeWithTag("chat_side_chats_action").performClick()

        composeRule.onNodeWithTag("side_chat_picker_empty").assertIsDisplayed()
        composeRule.onNodeWithText(context.getString(R.string.side_chats_empty)).assertIsDisplayed()
    }

    @Test
    fun sideChatTab_showsMainChatRow_andWritableComposer() {
        val main = MainChatRef("ses_main", "Release plan", 10L)
        val sideChatSession = session(
            id = "ses_side",
            parentID = "ses_main",
            metadata = buildJsonObject { put("sidechat", JsonPrimitive(true)) },
        )
        var mainOpened = 0
        var input = ""
        composeRule.setContent {
            var value by remember { mutableStateOf("") }
            PocketCodeTheme {
                ChatComposerPane(
                    isSubAgent = sideChatSession.isSubagent,
                    mainChat = main,
                    sideChats = emptyList(),
                    onOpenSideChat = {},
                    onCloseSideChat = {},
                    onMoreSideChats = {},
                    onOpenMainChat = { mainOpened++ },
                ) {
                    ChatInputBar(
                        value = value,
                        onValueChange = {
                            value = it
                            input = it
                        },
                        onSend = { true },
                        isLoading = false,
                        enabled = true,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("main_chat_row").assertIsDisplayed().performClick()
        composeRule.onNodeWithTag("chat_input").assertIsDisplayed().performTextInput("side hello")
        composeRule.onNodeWithTag("send_button").assertIsEnabled()

        composeRule.runOnIdle {
            assertEquals(1, mainOpened)
            assertEquals("side hello", input)
        }
    }

    @Test
    fun subagentSession_hidesComposerAndStrips() {
        val subagentSession = session(id = "ses_child", parentID = "ses_main", metadata = null)
        assertTrue(subagentSession.isSubagent)
        composeRule.setContent {
            PocketCodeTheme {
                ChatComposerPane(
                    isSubAgent = subagentSession.isSubagent,
                    mainChat = MainChatRef("ses_main", "Main", 1L),
                    sideChats = listOf(sideChatInfo("s1", updatedAt = 1L)),
                    onOpenSideChat = {},
                    onCloseSideChat = {},
                    onMoreSideChats = {},
                    onOpenMainChat = {},
                ) {
                    ChatInputBar(
                        value = "",
                        onValueChange = {},
                        onSend = { true },
                        isLoading = false,
                        enabled = true,
                    )
                }
            }
        }

        composeRule.onNodeWithTag("chat_input").assertDoesNotExist()
        composeRule.onNodeWithTag("main_chat_row").assertDoesNotExist()
        composeRule.onNodeWithTag("side_chat_strip").assertDoesNotExist()
    }

    @Test
    fun composerFocusRequestId_focusesInputOnNewRequest() {
        var focusRequestId by mutableLongStateOf(0L)
        composeRule.setContent {
            PocketCodeTheme {
                ChatInputBar(
                    value = "",
                    onValueChange = {},
                    onSend = { true },
                    isLoading = false,
                    enabled = true,
                    focusRequestId = focusRequestId,
                )
            }
        }

        composeRule.onNodeWithTag("chat_input").assertIsNotFocused()
        composeRule.runOnIdle { focusRequestId = 1L }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("chat_input").assertIsFocused()
    }

    @Suppress("LongParameterList")
    private fun sideChatInfo(
        id: String,
        title: String = "Side $id",
        updatedAt: Long = 0L,
        status: SessionStatus? = null,
        lastLine: String? = null,
        isOpen: Boolean = true,
        isActive: Boolean = false,
    ) = SideChatInfo(
        sessionId = id,
        mainSessionId = "ses_main",
        title = title,
        updatedAt = updatedAt,
        status = status,
        lastLine = lastLine,
        isOpen = isOpen,
        isActive = isActive,
    )

    private fun session(
        id: String,
        parentID: String?,
        metadata: kotlinx.serialization.json.JsonObject?,
    ) = Session(
        id = id,
        projectID = "project",
        directory = "/work",
        parentID = parentID,
        title = "Session $id",
        createdAt = 1L,
        updatedAt = 2L,
        metadata = metadata,
    )
}

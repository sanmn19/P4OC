package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuData
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuItem
import androidx.compose.foundation.text.contextmenu.data.TextContextMenuSession
import androidx.compose.foundation.text.contextmenu.provider.LocalTextContextMenuToolbarProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuDataProvider
import androidx.compose.foundation.text.contextmenu.provider.TextContextMenuProvider
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.domain.model.AgentMessage
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@OptIn(ExperimentalFoundationApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class QuoteSelectionMenuTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun contextMenu_hasQuoteActions_andQuoteInvokesCallbackWithSelection() {
        val provider = CapturingTextContextMenuProvider()
        val quoted = mutableListOf<String>()
        val sideChatQuoted = mutableListOf<String>()

        setSelectableContent(provider, quoted, sideChatQuoted)
        longPressText()
        val items = waitForMenuItems(provider)

        val quote = items.firstOrNull { it.label == "Quote" }
        val quoteInSideChat = items.firstOrNull { it.label == "Quote in side chat" }
        assertTrue("menu should contain Quote", quote != null)
        assertTrue("menu should contain Quote in side chat", quoteInSideChat != null)

        composeRule.runOnIdle {
            quote!!.onClick(provider.session)
        }
        composeRule.waitForIdle()

        assertEquals(1, quoted.size)
        assertTrue(quoted.single().isNotBlank())
        assertTrue("hello world".contains(quoted.single()))
        assertTrue(sideChatQuoted.isEmpty())
    }

    @Test
    fun quoteInSideChatAction_invokesSideChatCallbackWithSelection() {
        val provider = CapturingTextContextMenuProvider()
        val quoted = mutableListOf<String>()
        val sideChatQuoted = mutableListOf<String>()

        setSelectableContent(provider, quoted, sideChatQuoted)
        longPressText()
        val items = waitForMenuItems(provider)

        val quoteInSideChat = items.firstOrNull { it.label == "Quote in side chat" }
        assertTrue("menu should contain Quote in side chat", quoteInSideChat != null)

        composeRule.runOnIdle {
            quoteInSideChat!!.onClick(provider.session)
        }
        composeRule.waitForIdle()

        assertEquals(1, sideChatQuoted.size)
        assertTrue(sideChatQuoted.single().isNotBlank())
        assertTrue("hello world".contains(sideChatQuoted.single()))
        assertTrue(quoted.isEmpty())
    }

    @Test
    fun askAction_invokesAskCallbackWithSelectedTextOffsetsAndAnchor() {
        val provider = CapturingTextContextMenuProvider()
        val asked = mutableListOf<QuoteSelection>()

        setSelectableContent(provider, mutableListOf(), mutableListOf(), asked)
        longPressText()
        val items = waitForMenuItems(provider)

        val ask = items.firstOrNull { it.label == "Ask" }
        assertTrue("menu should contain Ask", ask != null)
        composeRule.runOnIdle {
            ask!!.onClick(provider.session)
        }
        composeRule.waitForIdle()

        val selection = asked.single()
        assertTrue("hello world".contains(selection.text))
        assertEquals("block:1", selection.anchorKey)
        assertTrue(selection.start >= 0 && selection.end > selection.start)
    }

    @Test
    fun agentMessageNotice_longPressShowsQuoteActions() {
        val provider = CapturingTextContextMenuProvider()
        val quoted = mutableListOf<String>()

        composeRule.setContent {
            PocketCodeTheme {
                CompositionLocalProvider(
                    LocalQuoteSelectionActions provides QuoteSelectionActions(
                        onQuote = { quoted += it },
                        onQuoteInSideChat = {},
                    ),
                    LocalTextContextMenuToolbarProvider provides provider,
                ) {
                    AgentMessageNotice(
                        agentMessage = AgentMessage(
                            senderAgent = "build",
                            senderSessionID = "ses_build",
                            urgent = false,
                            text = "Tests are green.",
                            description = "Agent message from build",
                        ),
                        messageId = "msg_agent",
                    )
                }
            }
        }

        composeRule.onNodeWithText("Tests are green.").performTouchInput { longClick() }
        val items = waitForMenuItems(provider)
        val quote = items.firstOrNull { it.label == "Quote" }
        assertTrue("agent notice menu should contain Quote", quote != null)

        composeRule.runOnIdle {
            quote!!.onClick(provider.session)
        }
        composeRule.waitForIdle()

        assertEquals(1, quoted.size)
        assertTrue(quoted.single().isNotBlank())
        assertTrue("Tests are green.".contains(quoted.single()))
    }

    @Test
    fun highlightedPassage_tapOpensItsMiniAgentThread() {
        val opened = mutableListOf<Long>()
        composeRule.setContent {
            PocketCodeTheme {
                CompositionLocalProvider(
                    LocalQuoteSelectionActions provides QuoteSelectionActions({}, {}),
                    LocalMiniAgentHighlights provides MiniAgentHighlightActions(
                        highlights = listOf(
                            MiniAgentHighlight(
                                threadId = 42L,
                                anchorKey = "msg:m1:part:p1:p:0:p",
                                start = 0,
                                end = 11,
                            ),
                        ),
                        onOpen = { opened += it },
                    ),
                    LocalTextContextMenuToolbarProvider provides CapturingTextContextMenuProvider(),
                ) {
                    StreamingMarkdown(
                        text = "hello world",
                        anchorPrefix = "msg:m1:part:p1",
                    )
                }
            }
        }

        composeRule.onNodeWithText("hello world").performTouchInput {
            click(Offset(12f, height / 2f))
        }
        composeRule.runOnIdle { assertEquals(listOf(42L), opened) }
    }

    @Test
    fun askFromStreamingMarkdown_createsHighlightThatReopensThread() {
        val provider = CapturingTextContextMenuProvider()
        val asked = androidx.compose.runtime.mutableStateOf<QuoteSelection?>(null)
        val openedThread = androidx.compose.runtime.mutableStateOf(-1L)
        composeRule.setContent {
            PocketCodeTheme {
                val selection = asked.value
                val highlights = selection?.anchorKey?.let { anchor ->
                    listOf(
                        MiniAgentHighlight(
                            threadId = 9L,
                            anchorKey = anchor,
                            start = selection.start,
                            end = selection.end,
                        ),
                    )
                }.orEmpty()
                CompositionLocalProvider(
                    LocalQuoteSelectionActions provides QuoteSelectionActions(
                        onQuote = {},
                        onQuoteInSideChat = {},
                        onAsk = { asked.value = it },
                    ),
                    LocalMiniAgentHighlights provides MiniAgentHighlightActions(
                        highlights = highlights,
                        onOpen = { openedThread.value = it },
                    ),
                    LocalTextContextMenuToolbarProvider provides provider,
                ) {
                    StreamingMarkdown(
                        text = "hello",
                        modifier = Modifier.fillMaxWidth(),
                        anchorPrefix = "msg:m1:part:p1",
                    )
                }
            }
        }

        composeRule.onNodeWithText("hello").performTouchInput { longClick() }
        val items = waitForMenuItems(provider)
        val ask = items.firstOrNull { it.label == "Ask" }
        assertTrue("menu should contain Ask", ask != null)
        composeRule.runOnIdle {
            ask!!.onClick(provider.session)
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals("hello", asked.value?.text)
            assertEquals("msg:m1:part:p1:p:0:p", asked.value?.anchorKey)
            assertEquals(0, asked.value?.start)
            assertEquals(5, asked.value?.end)
        }

        composeRule.onNodeWithText("hello").performTouchInput {
            click(Offset(8f, height / 2f))
        }
        composeRule.runOnIdle { assertEquals(9L, openedThread.value) }
    }

    @Test
    fun selectableQuoteText_rendersWithoutQuoteActionsProvider() {
        composeRule.setContent {
            PocketCodeTheme {
                SelectableQuoteText(
                    text = AnnotatedString("plain chat text"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalOpenCodeTheme.current.text,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        composeRule.onNodeWithText("plain chat text").assertExists()
    }

    private fun setSelectableContent(
        provider: CapturingTextContextMenuProvider,
        quoted: MutableList<String>,
        sideChatQuoted: MutableList<String>,
        asked: MutableList<QuoteSelection> = mutableListOf(),
    ) {
        composeRule.setContent {
            PocketCodeTheme {
                CompositionLocalProvider(
                    LocalQuoteSelectionActions provides QuoteSelectionActions(
                        onQuote = { quoted += it },
                        onQuoteInSideChat = { sideChatQuoted += it },
                        onAsk = { asked += it },
                    ),
                    LocalTextContextMenuToolbarProvider provides provider,
                ) {
                    SelectableQuoteText(
                        text = AnnotatedString("hello world"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = LocalOpenCodeTheme.current.text,
                        modifier = Modifier.fillMaxWidth(),
                        anchorKey = "block:1",
                    )
                }
            }
        }
    }

    private fun longPressText() {
        composeRule.onNodeWithText("hello world").performTouchInput { longClick() }
    }

    private fun waitForMenuItems(provider: CapturingTextContextMenuProvider): List<TextContextMenuItem> {
        composeRule.waitUntil(timeoutMillis = 3_000L) { provider.hasData }
        var items: List<TextContextMenuItem> = emptyList()
        composeRule.runOnIdle {
            items = provider.data.components.filterIsInstance<TextContextMenuItem>()
        }
        return items
    }
}

@OptIn(ExperimentalFoundationApi::class, kotlinx.coroutines.ExperimentalCoroutinesApi::class)
private class CapturingTextContextMenuProvider : TextContextMenuProvider {
    private val dataDeferred = CompletableDeferred<TextContextMenuData>()
    private val closed = CompletableDeferred<Unit>()

    val hasData: Boolean get() = dataDeferred.isCompleted
    val data: TextContextMenuData get() = dataDeferred.getCompleted()
    val session: TextContextMenuSession = object : TextContextMenuSession {
        override fun close() {
            closed.complete(Unit)
        }
    }

    override suspend fun showTextContextMenu(dataProvider: TextContextMenuDataProvider) {
        dataDeferred.complete(dataProvider.data())
        try {
            closed.await()
        } catch (_: kotlinx.coroutines.CancellationException) {
            // Composition teardown cancels the toolbar coroutine.
        }
    }
}

package dev.blazelight.p4oc.ui.screens.chat.miniagent

import dev.blazelight.p4oc.ui.components.chat.AnchorTextBlock
import dev.blazelight.p4oc.ui.components.chat.MiniAgentHighlight
import dev.blazelight.p4oc.ui.components.chat.QuoteHighlightRange
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniAgentSyncTest {
    @Test
    fun `parses server mini agent threads from session metadata`() {
        val metadata = Json.parseToJsonElement(
            """
            {
              "sidechat": true,
              "miniAgentThreads": [
                {
                  "sourceKey": "desktop:4:1798757212787",
                  "quote": "Heads vs head size expressivity",
                  "askSessionId": "ses_ask",
                  "createdAt": 1798757212787,
                  "messages": [
                    {"role": "user", "text": "What does this mean?"},
                    {"role": "assistant", "text": "It compares head count and head size."}
                  ],
                  "marks": ["Heads vs head size expressivity", "Choice"]
                }
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val parsed = parseServerMiniAgentThreads(metadata)

        assertEquals(
            listOf(
                ServerMiniAgentThread(
                    sourceKey = "desktop:4:1798757212787",
                    quote = "Heads vs head size expressivity",
                    askSessionId = "ses_ask",
                    createdAt = 1798757212787,
                    messages = listOf(
                        ServerMiniAgentMessage("user", "What does this mean?"),
                        ServerMiniAgentMessage("assistant", "It compares head count and head size."),
                    ),
                    marks = listOf("Heads vs head size expressivity", "Choice"),
                ),
            ),
            parsed,
        )
    }

    @Test
    fun `ignores malformed server thread entries and metadata`() {
        val metadata = Json.parseToJsonElement(
            """
            {
              "miniAgentThreads": [
                {"quote": "missing source key"},
                {"sourceKey": "bad-messages", "quote": "x", "messages": "nope"},
                {"sourceKey": "ok", "quote": "valid", "marks": ["valid"]}
              ]
            }
            """.trimIndent(),
        ).jsonObject

        val parsed = parseServerMiniAgentThreads(metadata)

        assertEquals(listOf("ok"), parsed.map { it.sourceKey })
        assertTrue(parseServerMiniAgentThreads(null).isEmpty())
        val notAnArray = Json.parseToJsonElement("""{"miniAgentThreads":"nope"}""").jsonObject
        assertTrue(parseServerMiniAgentThreads(notAnArray).isEmpty())
    }

    @Test
    fun `resolves server threads into importable highlights and skips unresolved ones`() {
        val valid = ServerMiniAgentThread(
            sourceKey = "desktop:4:123",
            quote = "Heads vs head size expressivity",
            askSessionId = "ses_ask",
            createdAt = 123L,
            messages = listOf(
                ServerMiniAgentMessage("user", "Question"),
                ServerMiniAgentMessage("assistant", "Answer"),
            ),
            marks = listOf("Heads vs head size expressivity", "missing mark"),
        )
        val records = listOf(
            valid,
            ServerMiniAgentThread(
                sourceKey = "desktop:9:456",
                quote = "Nothing matches",
                marks = listOf("nothing matches here"),
            ),
        )
        val blocks = listOf(
            AnchorTextBlock("anchor-heading", "2. Heads vs head size expressivity"),
        )

        val imported = resolveServerMiniAgentThreads(records, blocks)

        assertEquals(
            listOf(
                MiniAgentImportedThread(
                    sourceKey = "desktop:4:123",
                    quote = "Heads vs head size expressivity",
                    askSessionId = "ses_ask",
                    createdAt = 123L,
                    messages = listOf(
                        MiniAgentMessage(MiniAgentRole.User, "Question"),
                        MiniAgentMessage(MiniAgentRole.Assistant, "Answer"),
                    ),
                    highlights = listOf(QuoteHighlightRange("anchor-heading", 3, 34)),
                    revision = valid.revision(),
                ),
            ),
            imported,
        )
    }

    @Test
    fun `server thread revision changes only when thread content changes`() {
        val base = ServerMiniAgentThread(
            sourceKey = "desktop:4:123",
            quote = "Heads vs head size expressivity",
            askSessionId = "ses_ask",
            createdAt = 123L,
            messages = listOf(ServerMiniAgentMessage("user", "Question")),
            marks = listOf("Heads vs head size expressivity"),
        )

        assertEquals(base.revision(), base.copy().revision())
        val withMessage = base.copy(
            messages = base.messages + ServerMiniAgentMessage("assistant", "New"),
        )
        assertTrue(base.revision() != withMessage.revision())
        assertTrue(base.revision() != base.copy(marks = base.marks + "Choice").revision())
        assertTrue(base.revision() != base.copy(quote = "Changed quote").revision())
    }

    @Test
    fun `highlights map expands every persisted range for a thread`() {
        val state = MiniAgentSessionUi(
            openThreadId = 7L,
            threads = listOf(
                MiniAgentThreadUi(
                    id = 7L,
                    quote = "Heads vs head size expressivity",
                    anchorKey = "anchor-heading",
                    quoteStart = 3,
                    quoteEnd = 34,
                    messages = emptyList(),
                    draft = "",
                    status = MiniAgentStatus.Ready,
                    layout = MiniAgentLayout(),
                    highlights = listOf(
                        PersistedMiniAgentHighlight("anchor-heading", 3, 34),
                        PersistedMiniAgentHighlight("anchor-paragraph", 0, 52),
                    ),
                ),
                MiniAgentThreadUi(
                    id = 8L,
                    quote = "legacy thread",
                    anchorKey = "anchor-legacy",
                    quoteStart = 1,
                    quoteEnd = 5,
                    messages = emptyList(),
                    draft = "",
                    status = MiniAgentStatus.Ready,
                    layout = MiniAgentLayout(),
                ),
            ),
        )

        val highlights = miniAgentHighlightsFrom(state)

        assertEquals(
            listOf(
                MiniAgentHighlight(7L, "anchor-heading", 3, 34, isOpen = true),
                MiniAgentHighlight(7L, "anchor-paragraph", 0, 52, isOpen = true),
                MiniAgentHighlight(8L, "anchor-legacy", 1, 5, isOpen = false),
            ),
            highlights,
        )
    }
}

package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.ui.graphics.Color
import dev.blazelight.p4oc.domain.model.Message
import dev.blazelight.p4oc.domain.model.MessageWithParts
import dev.blazelight.p4oc.domain.model.Part
import dev.blazelight.p4oc.domain.model.TokenUsage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteAnchorResolverTest {
    private val colors = MarkdownRenderColors(
        text = Color.Black,
        heading = Color.Black,
        strong = Color.Black,
        listMarker = Color.Black,
        listEnumeration = Color.Black,
        muted = Color.Gray,
        border = Color.Gray,
        codeBackground = Color.DarkGray,
        inlineCodeBackground = Color.DarkGray,
        link = Color.Blue,
    )

    @Test
    fun `inline markdown display text matches rendered text`() {
        val samples = listOf(
            "plain text",
            "For a fixed total attention width `h · d_k = d_model`:",
            "**More heads, smaller `d_k`**",
            "**Fewer heads, larger `d_k`**",
            "**bold** and `code` and [docs](https://example.org/guide)",
            "see https://example.com/x now",
        )

        samples.forEach { sample ->
            assertEquals(sample, inlineMarkdown(sample, colors).text, inlineMarkdownDisplayText(sample))
        }
    }

    @Test
    fun `resolves migrated sidechat thread marks against the real assistant reply`() {
        val text = fixture("ask-migration/sidechat-thread4-assistant.txt")
        val messageId = "msg_2c9b003e0001VJ0NvZEMwkzvFy"
        val partId = "p4oc.v2.$messageId.text.0"
        val messages = listOf(
            MessageWithParts(
                message = assistantMessage(messageId),
                parts = listOf(
                    Part.Text(
                        id = partId,
                        sessionID = "ses_d36d8e7b2ffeseWv9JeD39UPLz",
                        messageID = messageId,
                        text = text,
                    ),
                ),
            ),
        )
        val marks = listOf(
            "Heads vs head size expressivity",
            "For a fixed total attention width \u2066\u202f\u202f\u2066h · d_k = d_model\u2069\u202f\u202f\u2069:",
            "Choice",
            "Effect",
            "More heads, smaller \u2066\u202f\u202f\u2066d_k\u2069\u202f\u202f\u2069",
            "More independent attention \u2066patterns/relations\u2069, but each head has a narrower " +
                "subspace; heads become more redundant (many can be pruned)",
            "Fewer heads, larger \u2066\u202f\u202f\u2066d_k\u2069\u202f\u202f\u2069",
            "Each head has more capacity to represent rich \u2066query-key\u2069 matching, but fewer " +
                "distinct attention patterns",
        )
        val prefix = "msg:$messageId:part:$partId"

        val resolved = resolveMiniAgentHighlights(anchorTextBlocks(messages), marks)

        assertEquals(
            listOf(
                QuoteHighlightRange("$prefix:h:27:h", 3, 34),
                QuoteHighlightRange("$prefix:p:29:p", 0, 52),
                QuoteHighlightRange("$prefix:t:31:r0c0", 0, 6),
                QuoteHighlightRange("$prefix:t:31:r0c1", 0, 6),
                QuoteHighlightRange("$prefix:t:31:r1c0", 0, 24),
                QuoteHighlightRange("$prefix:t:31:r1c1", 0, 134),
                QuoteHighlightRange("$prefix:t:31:r2c0", 0, 24),
                QuoteHighlightRange("$prefix:t:31:r2c1", 0, 103),
            ),
            resolved,
        )
    }

    @Test
    fun `resolves thread 3 mark in the opening paragraph`() {
        val text = fixture("ask-migration/sidechat-thread4-assistant.txt")
        val messageId = "msg_2c9b003e0001VJ0NvZEMwkzvFy"
        val partId = "p4oc.v2.$messageId.text.0"
        val messages = listOf(
            MessageWithParts(
                message = assistantMessage(messageId),
                parts = listOf(
                    Part.Text(
                        id = partId,
                        sessionID = "ses_d36d8e7b2ffeseWv9JeD39UPLz",
                        messageID = messageId,
                        text = text,
                    ),
                ),
            ),
        )

        val blocks = anchorTextBlocks(messages)
        val resolved = resolveMiniAgentHighlights(blocks, listOf(" head count,"))

        val range = resolved.single()
        assertEquals("msg:$messageId:part:$partId:p:0:p", range.anchorKey)
        val block = blocks.first { it.anchorKey == range.anchorKey }
        assertEquals("head count,", block.text.substring(range.start, range.end))
    }

    @Test
    fun `unmatched marks are skipped without losing later matches`() {
        val text = fixture("ask-migration/sidechat-thread4-assistant.txt")
        val messageId = "msg_2c9b003e0001VJ0NvZEMwkzvFy"
        val partId = "p4oc.v2.$messageId.text.0"
        val blocks = anchorTextBlocks(
            listOf(
                MessageWithParts(
                    message = assistantMessage(messageId),
                    parts = listOf(
                        Part.Text(
                            id = partId,
                            sessionID = "ses_side",
                            messageID = messageId,
                            text = text,
                        ),
                    ),
                ),
            ),
        )

        val resolved = resolveMiniAgentHighlights(
            blocks,
            listOf("this text does not exist", "Heads vs head size expressivity"),
        )

        assertEquals(
            listOf(QuoteHighlightRange("msg:$messageId:part:$partId:h:27:h", 3, 34)),
            resolved,
        )
        assertTrue(resolved.none { it.start >= it.end })
    }

    @Test
    fun `resolves user message marks under the user anchor prefix`() {
        val messageId = "msg_user"
        val messages = listOf(
            MessageWithParts(
                message = Message.User(
                    id = messageId,
                    sessionID = "ses",
                    createdAt = 0L,
                    agent = "build",
                    model = dev.blazelight.p4oc.domain.model.ModelRef("prov", "model"),
                ),
                parts = listOf(
                    Part.Text(
                        id = "part-user",
                        sessionID = "ses",
                        messageID = messageId,
                        text = "Can you explain `query-key` matching?",
                    ),
                ),
            ),
        )

        val resolved = resolveMiniAgentHighlights(anchorTextBlocks(messages), listOf("query-key matching"))

        val range = resolved.single()
        assertEquals("msg:$messageId:user:p:0:p", range.anchorKey)
        val block = anchorTextBlocks(messages).first { it.anchorKey == range.anchorKey }
        assertEquals("query-key matching", block.text.substring(range.start, range.end))
    }

    private fun fixture(path: String): String =
        checkNotNull(javaClass.classLoader?.getResource(path)) { "missing fixture $path" }
            .readText()

    private fun assistantMessage(id: String) = Message.Assistant(
        id = id,
        sessionID = "ses_d36d8e7b2ffeseWv9JeD39UPLz",
        createdAt = 0L,
        parentID = "msg_user",
        providerID = "vllm",
        modelID = "WARMIND-1214-DUO",
        mode = "build",
        agent = "build",
        cost = 0.0,
        tokens = TokenUsage(input = 0, output = 0),
    )
}

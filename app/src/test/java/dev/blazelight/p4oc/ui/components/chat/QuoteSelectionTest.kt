@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.text.selection.Selection
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.ResolvedTextDirection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class QuoteSelectionTest {
    private fun annotated(text: String): AnnotatedString = AnnotatedString(text)

    private fun selection(
        startOffset: Int,
        endOffset: Int,
        startId: Long = 1L,
        endId: Long = 1L,
        handlesCrossed: Boolean = false,
    ): Selection = Selection(
        start = Selection.AnchorInfo(
            direction = ResolvedTextDirection.Ltr,
            offset = startOffset,
            selectableId = startId,
        ),
        end = Selection.AnchorInfo(
            direction = ResolvedTextDirection.Ltr,
            offset = endOffset,
            selectableId = endId,
        ),
        handlesCrossed = handlesCrossed,
    )

    @Test
    fun `null selection returns empty`() {
        assertEquals("", selectedQuoteText(null, annotated("abc")))
    }

    @Test
    fun `ordered anchors return substring`() {
        assertEquals("bc", selectedQuoteText(selection(1, 3), annotated("abc")))
    }

    @Test
    fun `reversed and crossed handles still return substring`() {
        assertEquals(
            "bc",
            selectedQuoteText(selection(3, 1, handlesCrossed = true), annotated("abc")),
        )
        assertEquals(
            "bc",
            selectedQuoteText(selection(3, 1, handlesCrossed = false), annotated("abc")),
        )
    }

    @Test
    fun `offsets are clamped to text length`() {
        val text = annotated("abc")
        assertEquals("abc", selectedQuoteText(selection(-5, 100), text))
        assertEquals("c", selectedQuoteText(selection(2, 99), text))
        assertEquals("a", selectedQuoteText(selection(-2, 1), text))
        assertEquals("", selectedQuoteText(selection(99, 100), text))
    }

    @Test
    fun `anchors in different selectables return empty`() {
        assertEquals(
            "",
            selectedQuoteText(selection(0, 2, startId = 1L, endId = 2L), annotated("abc")),
        )
    }

    @Test
    fun `empty selection returns empty`() {
        assertEquals("", selectedQuoteText(selection(2, 2), annotated("abc")))
    }

    @Test
    fun `quote selection trims whitespace, keeps offsets, and carries its anchor`() {
        val text = annotated("  hello world  ")

        val selected = selectedQuoteSelection(selection(0, 15), text, anchorKey = "msg:1:p:0")

        assertEquals(QuoteSelection("hello world", "msg:1:p:0", start = 2, end = 13), selected)
    }

    @Test
    fun `quote selection rejects blank and cross-block selections`() {
        assertNull(selectedQuoteSelection(selection(0, 3), annotated("   "), "anchor"))
        assertNull(selectedQuoteSelection(selection(0, 2, startId = 1L, endId = 2L), annotated("abc"), "anchor"))
        assertNull(selectedQuoteSelection(null, annotated("abc"), "anchor"))
    }

    @Test
    fun `mini agent highlight style is a solid accent fill with contrasting text`() {
        val lightAccent = miniAgentHighlightStyle(Color(0xFFF5C2E7))
        assertEquals(SpanStyle(background = Color(0xFFF5C2E7), color = Color.Black), lightAccent)
        assertEquals(1f, lightAccent.background.alpha)

        val darkAccent = miniAgentHighlightStyle(Color(0xFF1E3A8A))
        assertEquals(SpanStyle(background = Color(0xFF1E3A8A), color = Color.White), darkAccent)
        assertEquals(1f, darkAccent.background.alpha)
    }

    @Test
    fun `mini agent highlight adds a clickable range without changing the text`() {
        val original = AnnotatedString("hello world")
        val highlights = listOf(
            MiniAgentHighlight(threadId = 7L, anchorKey = "anchor-1", start = 6, end = 11, isOpen = false),
        )
        val opened = mutableListOf<Long>()

        val style = androidx.compose.ui.text.SpanStyle(
            background = Color.Yellow,
            color = Color.Black,
        )
        val annotated = applyMiniAgentHighlights(
            text = original,
            anchorKey = "anchor-1",
            highlights = highlights,
            style = style,
            onOpen = { opened += it },
        )

        assertEquals("hello world", annotated.text)
        val links = annotated.getLinkAnnotations(6, 11)
        assertEquals(1, links.size)
        val link = links.single().item as LinkAnnotation.Clickable
        assertEquals("mini-agent-7", link.tag)
        assertEquals(style, link.styles?.style)
        link.linkInteractionListener?.onClick(link)
        assertEquals(listOf(7L), opened)
        assertTrue(annotated.getLinkAnnotations(0, 5).isEmpty())
    }

    @Test
    fun `mini agent highlight ignores other anchors and invalid ranges`() {
        val original = AnnotatedString("hello world")
        val highlights = listOf(
            MiniAgentHighlight(threadId = 1L, anchorKey = "other", start = 0, end = 5),
            MiniAgentHighlight(threadId = 2L, anchorKey = "anchor-1", start = 8, end = 99),
        )

        val annotated = applyMiniAgentHighlights(
            text = original,
            anchorKey = "anchor-1",
            highlights = highlights,
            style = androidx.compose.ui.text.SpanStyle(background = Color.Yellow),
            onOpen = {},
        )

        assertSame(original, annotated)
    }
}

@file:Suppress("INVISIBLE_MEMBER", "INVISIBLE_REFERENCE")

package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.text.selection.Selection
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.ResolvedTextDirection
import org.junit.Assert.assertEquals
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
}

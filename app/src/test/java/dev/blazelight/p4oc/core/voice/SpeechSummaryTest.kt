package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechSummaryTest {
    @Test
    fun `markdown and code are removed`() {
        val reply = """
            ## Done
            I updated `ChatScreen.kt` and the **tests** pass.

            ```kotlin
            fun main() = println("hi")
            ```
            See https://example.com for details.
        """.trimIndent()

        val spoken = SpeechSummary.summarize(reply)

        assertFalse(spoken.contains("```"))
        assertFalse(spoken.contains("fun main"))
        assertFalse(spoken.contains("https://"))
        assertFalse(spoken.contains("**"))
        assertTrue(spoken.startsWith("Done"))
    }

    @Test
    fun `only the opening sentences are spoken`() {
        val reply = (1..8).joinToString(" ") { "Sentence number $it." }

        val spoken = SpeechSummary.summarize(reply)

        assertTrue(spoken.contains("Sentence number 1"))
        assertFalse(spoken.contains("Sentence number 5"))
    }

    @Test
    fun `long single sentence is truncated`() {
        val reply = "word ".repeat(200)

        val spoken = SpeechSummary.summarize(reply)

        assertTrue(spoken.length <= 320)
        assertTrue(spoken.endsWith("…"))
    }

    @Test
    fun `blank input yields nothing to say`() {
        assertEquals("", SpeechSummary.summarize(null))
        assertEquals("", SpeechSummary.summarize("   "))
    }
}

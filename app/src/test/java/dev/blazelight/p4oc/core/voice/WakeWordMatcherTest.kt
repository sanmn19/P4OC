package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WakeWordMatcherTest {
    @Test
    fun `recognition spellings of opencode are found`() {
        listOf(
            "opencode run tests",
            "Open Code run tests",
            "open-code run tests",
            "opencod run tests",
            "opten code run tests",
            "often code run tests",
            "optin code run tests",
            "and code run tests",
            "open coat run tests",
            "hey open code run tests",
        ).forEach { transcript ->
            assertNotNull("expected a wake word in: $transcript", WakeWordMatcher.findLast(transcript))
        }
    }

    @Test
    fun `ordinary speech has no wake word`() {
        listOf(
            "runner tests",
            "open the file",
            "code review",
            "and the code builds",
            "",
        ).forEach { transcript ->
            assertNull("unexpected wake word in: $transcript", WakeWordMatcher.findLast(transcript))
        }
    }

    @Test
    fun `the last wake word wins and punctuation is skipped`() {
        val match = WakeWordMatcher.findLast("opencode hello, then Opten code: run the tests")
        assertNotNull(match)
        val rest = "opencode hello, then Opten code: run the tests".substring(match!!.endIndex)
        assertTrue(rest.trim().startsWith("run the tests"))
    }

    @Test
    fun `contains agrees with findLast`() {
        assertTrue(WakeWordMatcher.contains("often code status"))
        assertFalse(WakeWordMatcher.contains("status report"))
    }
}

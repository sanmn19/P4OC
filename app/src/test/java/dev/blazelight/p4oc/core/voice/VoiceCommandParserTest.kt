package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceCommandParserTest {
    @Test
    fun `plain prompt goes to the side chat`() {
        assertEquals(
            VoiceCommand.Side("what is the build status"),
            VoiceCommandParser.parse("opencode what is the build status"),
        )
    }

    @Test
    fun `open code spelling is accepted`() {
        assertEquals(
            VoiceCommand.Side("summarise the readme"),
            VoiceCommandParser.parse("Open code, summarise the readme"),
        )
    }

    @Test
    fun `recognition spellings of the wake word are accepted`() {
        val variants = listOf(
            "Open code, explain the options",
            "open-code explain the options",
            "opencode explain the options",
            "OpenCode: explain the options",
        )
        variants.forEach { text ->
            assertEquals(text, VoiceCommand.Side("explain the options"), VoiceCommandParser.parse(text))
        }
    }

    @Test
    fun `recognition slip and code is accepted as the wake word`() {
        assertEquals(
            VoiceCommand.Side("find chats link tab"),
            VoiceCommandParser.parse("and code find chats link tab"),
        )
        assertEquals(
            VoiceCommand.Side("what is the build status"),
            VoiceCommandParser.parse("Opten code what is the build status"),
        )
    }

    @Test
    fun `main thread prefix targets the open chat`() {
        assertEquals(
            VoiceCommand.Main("add a test for the parser"),
            VoiceCommandParser.parse("opencode main thread add a test for the parser"),
        )
    }

    @Test
    fun `clear and reset drop the side chat`() {
        assertEquals(VoiceCommand.Reset, VoiceCommandParser.parse("opencode clear"))
        assertEquals(VoiceCommand.Reset, VoiceCommandParser.parse("opencode reset."))
    }

    @Test
    fun `wake word in the middle of chatter still routes the rest`() {
        assertEquals(
            VoiceCommand.Side("what broke the build"),
            VoiceCommandParser.parse("so anyway the weather is nice opencode what broke the build"),
        )
    }

    @Test
    fun `the last wake word wins`() {
        assertEquals(
            VoiceCommand.Side("run the tests"),
            VoiceCommandParser.parse("opencode hello again opencode run the tests"),
        )
    }

    @Test
    fun `text before the wake word is dropped and the rest is the request`() {
        val command = VoiceCommandParser.parse("hmm opencode check the logs and then we drove home")

        assertTrue(command is VoiceCommand.Side)
        assertTrue((command as VoiceCommand.Side).prompt.startsWith("check the logs"))
        assertFalse(command.prompt.contains("hmm"))
    }

    @Test
    fun `speech without the wake word is ignored`() {
        assertEquals(VoiceCommand.Ignored, VoiceCommandParser.parse("what is the build status"))
    }

    @Test
    fun `wake word alone is ignored`() {
        assertEquals(VoiceCommand.Ignored, VoiceCommandParser.parse("opencode"))
        assertEquals(VoiceCommand.Ignored, VoiceCommandParser.parse("hey open code"))
    }

    @Test
    fun `main thread without a prompt is ignored`() {
        assertEquals(VoiceCommand.Ignored, VoiceCommandParser.parse("opencode main thread"))
    }

    @Test
    fun `build and plan mode are control commands`() {
        assertEquals(VoiceCommand.Control.Mode(plan = true), VoiceCommandParser.parse("opencode plan mode"))
        assertEquals(VoiceCommand.Control.Mode(plan = false), VoiceCommandParser.parse("opencode build mode"))
        assertEquals(VoiceCommand.Control.Mode(plan = false), VoiceCommandParser.parse("opencode code agent."))
    }

    @Test
    fun `model changes name a model`() {
        assertEquals(
            VoiceCommand.Control.Model("sonnet"),
            VoiceCommandParser.parse("opencode change model sonnet"),
        )
        assertEquals(
            VoiceCommand.Control.Model("gpt"),
            VoiceCommandParser.parse("opencode use model gpt"),
        )
    }

    @Test
    fun `effort levels map off to no effort`() {
        assertEquals(VoiceCommand.Control.Effort("high"), VoiceCommandParser.parse("opencode effort high"))
        assertEquals(VoiceCommand.Control.Effort("low"), VoiceCommandParser.parse("opencode set reasoning effort low"))
        assertEquals(VoiceCommand.Control.Effort(null), VoiceCommandParser.parse("opencode effort off"))
    }

    @Test
    fun `main thread accepts the hyphenated spelling`() {
        assertEquals(
            VoiceCommand.Main("check the tests"),
            VoiceCommandParser.parse("opencode main-thread check the tests"),
        )
    }

    @Test
    fun `prompt keeps its original casing`() {
        val command = VoiceCommandParser.parse("opencode Explain The Build Failure")

        assertTrue(command is VoiceCommand.Side)
        assertEquals("Explain The Build Failure", (command as VoiceCommand.Side).prompt)
    }

    @Test
    fun `clear with extra words is treated as a normal question`() {
        val command = VoiceCommandParser.parse("opencode clear please")

        assertTrue(command is VoiceCommand.Side)
        assertEquals("clear please", (command as VoiceCommand.Side).prompt)
    }

    @Test
    fun `wake word at the very end is still detected`() {
        assertTrue(VoiceCommandParser.hasWakeWord("so anyway, opencode"))
        assertEquals(VoiceCommand.Ignored, VoiceCommandParser.parse("so anyway, opencode"))
    }

    @Test
    fun `wake word detection is separate from parsing`() {
        assertTrue(VoiceCommandParser.hasWakeWord("opencode"))
        assertTrue(VoiceCommandParser.hasWakeWord("Hey open-code, run tests"))
        assertTrue(!VoiceCommandParser.hasWakeWord("run the tests"))
    }
}

package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalVoiceCommandParserTest {
    @Test
    fun `find chats keeps only the spoken description`() {
        assertEquals(
            GlobalVoiceCommand.FindChats("notifications"),
            GlobalVoiceCommandParser.parse("opencode find chats about notifications"),
        )
        assertEquals(
            GlobalVoiceCommand.FindChats("the build failure"),
            GlobalVoiceCommandParser.parse("Open code, search chats for the build failure"),
        )
    }

    @Test
    fun `open and switch resolve to the same routing command`() {
        assertEquals(
            GlobalVoiceCommand.OpenChat("1"),
            GlobalVoiceCommandParser.parse("opencode open 1"),
        )
        assertEquals(
            GlobalVoiceCommand.SwitchChat("notification work"),
            GlobalVoiceCommandParser.parse("opencode switch to chat notification work"),
        )
    }

    @Test
    fun `fork without a target is allowed and uses the single match`() {
        assertEquals(
            GlobalVoiceCommand.ForkChat(null),
            GlobalVoiceCommandParser.parse("opencode fork"),
        )
        assertEquals(
            GlobalVoiceCommand.ForkChat("the parser"),
            GlobalVoiceCommandParser.parse("opencode fork the parser"),
        )
    }

    @Test
    fun `confirm and cancel are recognised with and without the wake word`() {
        assertEquals(GlobalVoiceCommand.Confirm, GlobalVoiceCommandParser.parse("opencode yes"))
        assertEquals(GlobalVoiceCommand.Cancel, GlobalVoiceCommandParser.parse("opencode cancel"))
        assertTrue(GlobalVoiceCommandParser.isConfirm("confirm"))
        assertTrue(GlobalVoiceCommandParser.isConfirm("do it"))
        assertTrue(GlobalVoiceCommandParser.isCancel("never mind"))
        assertFalse(GlobalVoiceCommandParser.isConfirm("open 1"))
    }

    @Test
    fun `recognition variants of the wake word are accepted`() {
        listOf(
            "opencode find chats link tap",
            "Opten code find chats link tap",
            "often code find chats link tap",
            "and code find chats link tap",
        ).forEach { transcript ->
            assertEquals(
                transcript,
                GlobalVoiceCommand.FindChats("link tap"),
                GlobalVoiceCommandParser.parse(transcript),
            )
        }
    }

    @Test
    fun `speech without the wake word is ignored`() {
        assertEquals(
            GlobalVoiceCommand.Ignored,
            GlobalVoiceCommandParser.parse("find chats about notifications"),
        )
    }

    @Test
    fun `the last wake word wins`() {
        assertEquals(
            GlobalVoiceCommand.OpenChat("2"),
            GlobalVoiceCommandParser.parse("opencode find chats opencode open 2"),
        )
    }
}

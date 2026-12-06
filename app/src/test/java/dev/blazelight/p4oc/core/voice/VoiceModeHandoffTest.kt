package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceModeHandoffTest {
    @Test
    fun `request is consumed once and only by its own chat`() {
        VoiceModeHandoff.clear()
        VoiceModeHandoff.request("ses_a")

        assertFalse(VoiceModeHandoff.consume("ses_b"))
        assertTrue(VoiceModeHandoff.consume("ses_a"))
        assertFalse(VoiceModeHandoff.consume("ses_a"))
        assertNull(VoiceModeHandoff.requested.value)
    }

    @Test
    fun `a new request replaces the old one`() {
        VoiceModeHandoff.clear()
        VoiceModeHandoff.request("ses_a")
        VoiceModeHandoff.request("ses_b")

        assertFalse(VoiceModeHandoff.consume("ses_a"))
        assertTrue(VoiceModeHandoff.consume("ses_b"))
    }
}

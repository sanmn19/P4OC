package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceForkRegistryTest {
    @Test
    fun `marked forks are hidden only for their own server`() {
        VoiceForkRegistry.mark("https://a.example", "ses_fork")

        assertTrue(VoiceForkRegistry.isHidden("https://a.example", "ses_fork"))
        assertFalse(VoiceForkRegistry.isHidden("https://b.example", "ses_fork"))
        assertFalse(VoiceForkRegistry.isHidden("https://a.example", "ses_other"))

        VoiceForkRegistry.unmark("https://a.example", "ses_fork")
        assertFalse(VoiceForkRegistry.isHidden("https://a.example", "ses_fork"))
    }
}

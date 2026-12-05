package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtteranceSilenceTest {
    @Test
    fun `short pause does not end the utterance`() {
        assertFalse(
            UtteranceSilence.isFinished(hasText = true, lastVoiceAt = 1_000, now = 1_700, windowMs = 1_800),
        )
    }

    @Test
    fun `long pause ends the utterance`() {
        assertTrue(
            UtteranceSilence.isFinished(hasText = true, lastVoiceAt = 1_000, now = 2_800, windowMs = 1_800),
        )
    }

    @Test
    fun `no words means nothing to finish`() {
        assertFalse(
            UtteranceSilence.isFinished(hasText = false, lastVoiceAt = 0, now = 10_000, windowMs = 1_800),
        )
    }
}

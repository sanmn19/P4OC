package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UtteranceSilenceTest {
    @Test
    fun `text that is still growing does not finish`() {
        assertFalse(
            UtteranceSilence.isFinished(
                hasText = true,
                lastTextChangeAt = 1_000,
                now = 1_700,
                windowMs = 1_400,
            ),
        )
    }

    @Test
    fun `stable text finishes the request`() {
        assertTrue(
            UtteranceSilence.isFinished(
                hasText = true,
                lastTextChangeAt = 1_000,
                now = 2_400,
                windowMs = 1_400,
            ),
        )
    }

    @Test
    fun `the boundary is inclusive`() {
        assertTrue(
            UtteranceSilence.isFinished(
                hasText = true,
                lastTextChangeAt = 1_000,
                now = 2_400,
                windowMs = 1_400,
            ),
        )
        assertFalse(
            UtteranceSilence.isFinished(
                hasText = true,
                lastTextChangeAt = 1_000,
                now = 2_399,
                windowMs = 1_400,
            ),
        )
    }

    @Test
    fun `no words means nothing to finish`() {
        assertFalse(
            UtteranceSilence.isFinished(
                hasText = false,
                lastTextChangeAt = 0,
                now = 10_000,
                windowMs = 1_400,
            ),
        )
    }
}

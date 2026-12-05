package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeakerGateTest {
    private val profile = floatArrayOf(1f, 0f, 0f)

    @Test
    fun `identical embeddings match`() {
        assertEquals(1f, SpeakerGate.similarity(profile, profile), 0.001f)
        assertTrue(SpeakerGate.isSameSpeaker(profile, profile.copyOf(), 0.55f))
    }

    @Test
    fun `perpendicular embeddings do not match`() {
        val other = floatArrayOf(0f, 1f, 0f)

        assertEquals(0f, SpeakerGate.similarity(profile, other), 0.001f)
        assertFalse(SpeakerGate.isSameSpeaker(profile, other, 0.55f))
    }

    @Test
    fun `threshold controls the boundary`() {
        val similar = floatArrayOf(0.8f, 0.6f, 0f) // cosine ~0.8 with (1,0,0)

        assertTrue(SpeakerGate.isSameSpeaker(profile, similar, 0.55f))
        // Strictness still applies, but only beyond the tolerance band (0.9 - 0.15 = 0.75 > 0.8? no)
        assertTrue(SpeakerGate.isSameSpeaker(profile, similar, 0.9f, tolerance = 0.15f))
        assertFalse(SpeakerGate.isSameSpeaker(profile, similar, 0.99f, tolerance = 0.15f))
    }

    @Test
    fun `tolerance keeps borderline voices`() {
        val borderline = floatArrayOf(0.6f, 0.8f, 0f) // cosine ~0.6 with (1,0,0)

        assertTrue(SpeakerGate.isSameSpeaker(profile, borderline, 0.7f, tolerance = 0.15f))
        assertFalse(SpeakerGate.isSameSpeaker(profile, floatArrayOf(0f, 1f, 0f), 0.7f, tolerance = 0.15f))
    }

    @Test
    fun `no enrolled profile accepts everything`() {
        assertTrue(SpeakerGate.isSameSpeaker(null, floatArrayOf(0f, 1f, 0f), 0.55f))
        assertTrue(SpeakerGate.isSameSpeaker(FloatArray(0), null, 0.55f))
    }

    @Test
    fun `missing candidate is rejected when a profile exists`() {
        assertFalse(SpeakerGate.isSameSpeaker(profile, null, 0.55f))
        assertFalse(SpeakerGate.isSameSpeaker(profile, FloatArray(0), 0.55f))
    }

    @Test
    fun `similarity is symmetric`() {
        val a = floatArrayOf(0.3f, 0.9f, 0.1f)
        val b = floatArrayOf(0.5f, 0.2f, 0.7f)

        assertEquals(SpeakerGate.similarity(a, b), SpeakerGate.similarity(b, a), 0.0001f)
    }

    @Test
    fun `a zero candidate cannot match a profile`() {
        val zero = FloatArray(3)

        assertEquals(0f, SpeakerGate.similarity(profile, zero), 0.001f)
        assertFalse(SpeakerGate.isSameSpeaker(profile, zero, 0.3f, tolerance = 0.15f))
    }

    @Test
    fun `mismatched dimensions are rejected`() {
        assertEquals(0f, SpeakerGate.similarity(profile, floatArrayOf(1f, 0f)), 0.001f)
    }
}

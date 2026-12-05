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
        assertFalse(SpeakerGate.isSameSpeaker(profile, similar, 0.9f))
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
    fun `mismatched dimensions are rejected`() {
        assertEquals(0f, SpeakerGate.similarity(profile, floatArrayOf(1f, 0f)), 0.001f)
    }
}

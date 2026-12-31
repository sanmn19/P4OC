package dev.blazelight.p4oc.core.voice

import org.junit.Assert.assertEquals
import org.junit.Test

class VoiceTranscriptTest {
    @Test
    fun `a new utterance after a pause is appended to the finalized dictation`() {
        var committed = ""
        committed = VoiceTranscript.finalize(committed, "hello world").transcript
        committed = VoiceTranscript.finalize(committed, "how are you").transcript

        assertEquals("hello world how are you", committed)
        assertEquals(
            "hello world how are you",
            VoiceTranscript.join(committed, ""),
        )
    }

    @Test
    fun `finalizing emits only the current utterance for voice mode`() {
        val finalized = VoiceTranscript.finalize("previous request", "second request")

        assertEquals("second request", finalized.utterance)
        assertEquals("previous request second request", finalized.transcript)
    }

    @Test
    fun `partial text includes the finalized transcript`() {
        assertEquals("hello world how", VoiceTranscript.join("hello world", " how "))
        assertEquals("hello", VoiceTranscript.join("", " hello "))
        assertEquals("hello", VoiceTranscript.join("hello", "   "))
    }

    @Test
    fun `line transcript appends completed lines and keeps partial text`() {
        val transcript = StreamingLineTranscript()

        assertEquals("hello", transcript.onPartial(1, "hello"))
        assertEquals("hello world", transcript.onPartial(1, "hello world"))
        assertEquals("hello world", transcript.onComplete(1, "hello world"))
        assertEquals("hello world how", transcript.onPartial(2, "how"))
        assertEquals("hello world how are you", transcript.onPartial(2, "how are you"))
        assertEquals("hello world how are you", transcript.onComplete(2, "how are you"))
    }

    @Test
    fun `late updates to a finalized line replace that line instead of duplicating it`() {
        val transcript = StreamingLineTranscript()
        transcript.onPartial(1, "hello")
        transcript.commitActive("hello")
        transcript.onComplete(1, "hello")

        assertEquals("hello world", transcript.onPartial(2, "world"))
        assertEquals("hello there world", transcript.onPartial(1, "hello there"))
    }

    @Test
    fun `text includes the active line before it is finalized`() {
        val transcript = StreamingLineTranscript()
        transcript.onComplete(1, "first")
        transcript.onPartial(2, "second")

        assertEquals("first second", transcript.text())
        assertEquals("first second", transcript.commitActive("second"))
        assertEquals("first second", transcript.text())
    }
}

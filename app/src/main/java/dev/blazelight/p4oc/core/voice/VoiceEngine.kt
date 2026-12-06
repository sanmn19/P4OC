package dev.blazelight.p4oc.core.voice

import kotlinx.coroutines.flow.StateFlow

/** Speech-to-text engines the user can pick in Settings -> Voice. */
enum class VoiceAssistant(val id: String, val label: String) {
    Whisper("whisper", "Whisper (on-device)"),
    Sherpa("sherpa", "Sherpa-onnx streaming"),
    Moonshine("moonshine", "Moonshine streaming");

    companion object {
        val DEFAULT = Whisper
        fun fromId(id: String?): VoiceAssistant = entries.firstOrNull { it.id == id } ?: DEFAULT
    }
}

enum class VoicePhase { Idle, Preparing, Listening, Error }

data class VoiceInputState(
    val phase: VoicePhase = VoicePhase.Idle,
    val message: String? = null,
    /** Input loudness, 0..1, for the voice-mode banner. */
    val level: Float = 0f,
)

/** Common surface of the dictation engines so the composer does not care which one is selected. */
interface VoiceController {
    val state: StateFlow<VoiceInputState>

    /**
     * Starts listening. [onText] receives interim text for the composer; [onUtterance] receives a
     * completed utterance (one endpoint's worth), which is what continuous voice mode acts on.
     */
    fun start(
        onText: (String) -> Unit,
        onUtterance: (text: String, samples: FloatArray) -> Unit = { _, _ -> },
    )

    /** Stops and keeps the text in the field. */
    fun stop(onText: (String) -> Unit)

    /** Stops, then hands the final text to the caller (long-press send). */
    fun stopAndSend(onText: (String) -> Unit)

    fun cancel()

    fun release()
}

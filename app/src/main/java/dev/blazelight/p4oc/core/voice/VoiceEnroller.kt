@file:Suppress("MagicNumber", "TooGenericExceptionCaught")

package dev.blazelight.p4oc.core.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlin.math.sqrt

/**
 * Records a short sample of the user's voice and turns it into a speaker embedding, so voice mode can
 * tell the user apart from other people in the car. Enrollment happens once for the whole app.
 */
class VoiceEnroller(
    private val modelStore: SpeakerModelStore,
) {
    enum class Phase { Idle, Recording, Processing, Done, Failed }

    data class State(val phase: Phase = Phase.Idle, val seconds: Float = 0f, val message: String? = null)

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val MAX_SECONDS = 10
        const val MIN_SECONDS = 3
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Records up to [MAX_SECONDS] and returns the enrolled speaker embedding. */
    @SuppressLint("MissingPermission")
    @Suppress("LongMethod", "CyclomaticComplexMethod", "TooGenericExceptionCaught", "SwallowedException")
    suspend fun enroll(onProgress: (Float) -> Unit = {}): List<Float>? = withContext(Dispatchers.IO) {
        if (!modelStore.isReady()) {
            _state.value = State(Phase.Failed, message = "Download the voice model first.")
            return@withContext null
        }
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            _state.value = State(Phase.Failed, message = "Microphone unavailable.")
            return@withContext null
        }
        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer * 2,
            )
        }.getOrNull() ?: return@withContext null
        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            _state.value = State(Phase.Failed, message = "Microphone unavailable.")
            return@withContext null
        }
        attachNoiseSuppression(recorder)

        val total = SAMPLE_RATE * MAX_SECONDS
        val samples = FloatArray(total)
        var written = 0
        val chunk = ShortArray(SAMPLE_RATE / 10)
        try {
            recorder.startRecording()
            _state.value = State(Phase.Recording)
            while (written < total) {
                val read = recorder.read(chunk, 0, chunk.size)
                if (read <= 0) break
                for (i in 0 until read) {
                    if (written >= total) break
                    samples[written++] = chunk[i] / 32768f
                }
                onProgress(written.toFloat() / total)
                _state.value = State(Phase.Recording, written.toFloat() / total)
            }
        } catch (error: Exception) {
            _state.value = State(Phase.Failed, message = "Recording failed.")
            return@withContext null
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }

        if (written < SAMPLE_RATE * MIN_SECONDS) {
            _state.value = State(Phase.Failed, message = "Record at least ${MIN_SECONDS}s.")
            return@withContext null
        }
        val speech = samples.copyOf(written)
        if (rms(speech) < 0.004f) {
            _state.value = State(Phase.Failed, message = "Could not hear you. Try again somewhere quieter.")
            return@withContext null
        }

        _state.value = State(Phase.Processing)
        val embedding = SpeakerEmbedder(modelStore.modelFile()).use { it.embed(speech) }
        if (embedding == null || embedding.isEmpty()) {
            _state.value = State(Phase.Failed, message = "Could not build a voice profile.")
            return@withContext null
        }
        _state.value = State(Phase.Done)
        embedding.toList()
    }

    fun reset() {
        _state.value = State()
    }

    private fun rms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0f
        for (sample in samples) sum += sample * sample
        return sqrt(sum / samples.size)
    }

    private fun attachNoiseSuppression(record: AudioRecord) {
        runCatching {
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                android.media.audiofx.NoiseSuppressor.create(record.audioSessionId)?.enabled = true
            }
        }
    }
}

@file:Suppress("MagicNumber", "LoopWithTooManyJumpStatements", "TooGenericExceptionCaught")

package dev.blazelight.p4oc.core.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.blazelight.p4oc.core.log.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Continuous dictation with sherpa-onnx streaming Zipformer: audio is fed as it arrives and the decoder
 * emits partial text for the current utterance, so latency stays flat and nothing is re-transcribed.
 */
class SherpaVoiceController(
    private val modelStore: SherpaModelStore,
) : VoiceController {

    private companion object {
        const val TAG = "SherpaVoice"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600 // 100 ms
        const val EMIT_INTERVAL_MS = 250L
        const val TEXT_STABLE_FINALISE_MS = 1_400L
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val _state = MutableStateFlow(VoiceInputState())
    override val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    private var sessionJob: Job? = null
    private var finishJob: Job? = null

    @Volatile
    private var stopping = false

    /** Invalidates callbacks from a previous session after stop, cancel or restart. */
    private var sessionGeneration = 0L
    private var recorder: AudioRecord? = null
    private var recognizer: SherpaStreamingRecognizer? = null

    @SuppressLint("MissingPermission")
    override fun start(onText: (String) -> Unit, onUtterance: (String, FloatArray) -> Unit) {
        if (_state.value.phase == VoicePhase.Listening || _state.value.phase == VoicePhase.Preparing) return
        if (!modelStore.isReady()) {
            _state.value = VoiceInputState(VoicePhase.Error, "Download the Sherpa model in Settings → Voice first.")
            return
        }
        finishJob?.cancel()
        finishJob = null
        val generation = ++sessionGeneration
        _state.value = VoiceInputState(VoicePhase.Preparing)
        stopping = false
        sessionJob?.cancel()
        sessionJob = scope.launch {
            try {
                val engine = recognizer ?: SherpaStreamingRecognizer(modelStore).also { recognizer = it }
                val audio = openRecorder() ?: run {
                    _state.value = VoiceInputState(VoicePhase.Error, "Microphone unavailable.")
                    return@launch
                }
                audio.startRecording()
                _state.value = VoiceInputState(VoicePhase.Listening)
                runSession(engine, audio, onText, onUtterance, generation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.w(TAG, "Sherpa dictation failed: ${error.javaClass.simpleName}")
                _state.value = VoiceInputState(VoicePhase.Error, "Voice input failed. Try again.")
            } finally {
                recorder?.runCatching { stop() }
                recorder?.runCatching { release() }
                recorder = null
            }
        }
    }

    override fun stop(onText: (String) -> Unit) = finish(onText)

    override fun stopAndSend(onText: (String) -> Unit) = finish(onText)

    override fun cancel() {
        sessionGeneration++
        finishJob?.cancel()
        finishJob = null
        stopping = true
        sessionJob?.cancel()
        sessionJob = null
        recorder?.runCatching { stop() }
        recorder?.runCatching { release() }
        recorder = null
        committed = ""
        _state.value = VoiceInputState()
    }

    override fun release() {
        cancel()
        recognizer?.close()
        recognizer = null
        scope.cancel()
    }

    private fun finish(onText: (String) -> Unit) {
        if (stopping) return
        val job = sessionJob ?: return
        val generation = sessionGeneration
        stopping = true
        recorder?.runCatching { stop() }
        finishJob = scope.launch {
            try {
                val engine = recognizer
                if (engine != null) {
                    val finalText = withLock { engine.text() }
                    val combined = VoiceTranscript.join(committed, finalText)
                    // Always clear the decoder so the next dictation session starts empty.
                    withLock { engine.reset() }
                    if (generation == sessionGeneration && combined.isNotBlank()) onText(combined)
                } else if (generation == sessionGeneration && committed.isNotBlank()) {
                    onText(committed)
                }
            } finally {
                job.cancel()
                if (sessionJob === job) sessionJob = null
                if (generation == sessionGeneration) _state.value = VoiceInputState()
            }
        }
    }

    private suspend fun <T> withLock(block: () -> T): T = lock.withLock { block() }

    @Volatile
    private var committed = ""
    private var lastEmitAt = 0L

    @Suppress("CyclomaticComplexMethod", "LongParameterList")
    private suspend fun CoroutineScope.runSession(
        engine: SherpaStreamingRecognizer,
        audio: AudioRecord,
        onText: (String) -> Unit,
        onUtterance: (String, FloatArray) -> Unit,
        generation: Long,
    ) {
        committed = ""
        // The recognizer stream is reused; stale decoder text from the previous session would
        // otherwise be emitted as the start of the new transcript.
        withLock { engine.reset() }
        val utteranceAudio = ArrayList<Float>(SAMPLE_RATE * 20)
        var lastTextChangeAt = System.currentTimeMillis()
        var lastPartial = ""

        val chunk = ShortArray(CHUNK_SAMPLES)
        while (isActive && !stopping) {
            val read = audio.read(chunk, 0, chunk.size)
            if (read < 0) break
            if (read == 0) continue
            if (stopping || generation != sessionGeneration) break
            val samples = FloatArray(read) { chunk[it] / 32768f }
            utteranceAudio.addAll(samples.toList())
            var sum = 0f
            for (sample in samples) sum += sample * sample
            val rms = kotlin.math.sqrt(sum / read)
            _state.update { it.copy(level = rms.coerceIn(0f, 1f)) }
            val partial = withLock {
                engine.accept(samples)
                engine.text()
            }
            val now = System.currentTimeMillis()
            if (partial.isNotBlank() && partial != lastPartial) {
                lastPartial = partial
                lastTextChangeAt = now
            }
            if (partial.isNotBlank() && now - lastEmitAt >= EMIT_INTERVAL_MS && generation == sessionGeneration) {
                lastEmitAt = now
                onText(VoiceTranscript.join(committed, partial))
            }
            // Whisper-style finalisation: an endpoint OR a silence gap after speech closes the
            // utterance, so a missed endpoint never swallows the request.
            val endpoint = withLock { engine.isEndpoint() }
            // A pause is only the end of the request when neither sound nor new words arrived for
            // long enough: a natural mid-sentence pause used to cut "… send a message | asking what
            // were the alternatives" down to "send a message".
            val quiet = UtteranceSilence.isFinished(
                hasText = partial.isNotBlank(),
                lastTextChangeAt = lastTextChangeAt,
                now = now,
                windowMs = TEXT_STABLE_FINALISE_MS,
            )
            if (endpoint || quiet) {
                val finalized = VoiceTranscript.finalize(committed, partial)
                committed = finalized.transcript
                withLock { engine.reset() }
                val audio = utteranceAudio.takeLast(SAMPLE_RATE * 15).toFloatArray()
                utteranceAudio.clear()
                lastPartial = ""
                lastTextChangeAt = now
                lastEmitAt = 0L
                if (finalized.utterance.isNotBlank() && generation == sessionGeneration) {
                    onText(finalized.transcript)
                    onUtterance(finalized.utterance, audio)
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("ReturnCount")
    private fun openRecorder(): AudioRecord? {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) return null
        val record = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuffer * 2,
            )
        }.getOrNull() ?: return null
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }
        runCatching {
            if (android.media.audiofx.NoiseSuppressor.isAvailable()) {
                android.media.audiofx.NoiseSuppressor.create(record.audioSessionId)?.enabled = true
            }
        }
        runCatching {
            if (android.media.audiofx.AcousticEchoCanceler.isAvailable()) {
                android.media.audiofx.AcousticEchoCanceler.create(record.audioSessionId)?.enabled = true
            }
        }
        recorder = record
        return record
    }
}

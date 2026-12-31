@file:Suppress("TooGenericExceptionCaught", "MagicNumber")

package dev.blazelight.p4oc.core.voice

import ai.moonshine.voice.Transcriber
import ai.moonshine.voice.TranscriptEvent
import ai.moonshine.voice.TranscriptLine
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.blazelight.p4oc.core.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Moonshine streaming recognition with our own AudioRecord.
 *
 * Moonshine's MicTranscriber hides the microphone, which means no loudness signal for the banner.
 * Owning the recorder lets us compute a real level every 100 ms and still feed the same streaming
 * transducer. Completed lines carry their audio for voice isolation.
 */
class MoonshineVoiceController(
    private val modelStore: MoonshineModelStore,
) : VoiceController {

    private companion object {
        const val TAG = "MoonshineVoice"
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600 // 100 ms
        const val TEXT_STABLE_FINALISE_MS = 1_400L
    }

    private val audioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val callbackScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(VoiceInputState())
    override val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    private var transcriber: Transcriber? = null
    private var audioJob: Job? = null
    private var recorder: AudioRecord? = null
    private var streamHandle = -1
    private var textSink: (String) -> Unit = {}
    private var utteranceSink: (String, FloatArray) -> Unit = { _, _ -> }
    private var lastText = ""
    private var lastEmitted = ""
    private var lastEmittedLineId: Long? = null
    private var pendingText = ""
    private var pendingLineId: Long? = null
    private var pendingSamples = FloatArray(0)
    private val transcript = StreamingLineTranscript()
    private var finaliseJob: Job? = null
    private var active = false

    /** Invalidates queued transcript callbacks from a previous session. */
    private var sessionGeneration = 0L

    private val visitor = object : TranscriptEvent.Visitor {
        override fun onLineStarted(event: TranscriptEvent.LineStarted) = onLine(event.line)

        override fun onLineUpdated(event: TranscriptEvent.LineUpdated) = onLine(event.line)

        override fun onLineTextChanged(event: TranscriptEvent.LineTextChanged) = onLine(event.line)

        override fun onLineCompleted(event: TranscriptEvent.LineCompleted) = onLine(event.line)

        override fun onLineSpeakersChanged(event: TranscriptEvent.LineSpeakersChanged) = Unit

        override fun onError(event: TranscriptEvent.Error) {
            AppLog.w(TAG, "Recogniser error: ${event.cause.javaClass.simpleName}")
            active = false
            _state.value = VoiceInputState(VoicePhase.Error, message = "Moonshine stopped.")
        }
    }

    @SuppressLint("MissingPermission")
    @Suppress("LongMethod")
    override fun start(
        onText: (String) -> Unit,
        onUtterance: (text: String, samples: FloatArray) -> Unit,
    ) {
        if (active) return
        if (!modelStore.isReady()) {
            _state.value = VoiceInputState(
                VoicePhase.Error,
                message = "Download the Moonshine model in Settings → Voice.",
            )
            return
        }
        active = true
        val generation = ++sessionGeneration
        lastText = ""
        lastEmitted = ""
        lastEmittedLineId = null
        pendingText = ""
        pendingLineId = null
        pendingSamples = FloatArray(0)
        transcript.clear()
        textSink = onText
        utteranceSink = onUtterance
        _state.value = VoiceInputState(VoicePhase.Preparing, message = "Loading Moonshine…")

        audioJob?.cancel()
        audioJob = audioScope.launch {
            var handle = -1
            try {
                val engine = ensureTranscriber()
                handle = engine.createStream()
                streamHandle = handle
                engine.startStream(handle)
                val audio = openRecorder()
                    ?: error("Microphone unavailable")
                recorder = audio
                audio.startRecording()
                if (!active || generation != sessionGeneration) return@launch
                _state.value = VoiceInputState(VoicePhase.Listening)
                val chunk = ShortArray(CHUNK_SAMPLES)
                while (active && isActive) {
                    val read = audio.read(chunk, 0, chunk.size)
                    if (read <= 0) continue
                    val samples = FloatArray(read) { chunk[it] / 32768f }
                    val level = rms(samples) * 4f
                    _state.update { it.copy(level = level.coerceIn(0f, 1f)) }
                    engine.addAudioToStream(handle, samples, SAMPLE_RATE)
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                AppLog.w(TAG, "Moonshine session failed: ${error.javaClass.simpleName}")
                active = false
                _state.value = VoiceInputState(
                    VoicePhase.Error,
                    message = "Could not start Moonshine. Check the model in Settings → Voice.",
                )
            } finally {
                val engine = transcriber
                if (handle >= 0 && engine != null) {
                    runCatching { engine.stopStream(handle) }
                    runCatching { engine.freeStream(handle) }
                    streamHandle = -1
                }
                recorder?.runCatching { stop() }
                recorder?.runCatching { release() }
                recorder = null
            }
        }
    }

    private fun ensureTranscriber(): Transcriber {
        transcriber?.let { return it }
        val engine = Transcriber()
        engine.loadFromFiles(modelStore.modelDirectory().absolutePath, MoonshineModelStore.MODEL_ARCH)
        engine.addListener { event -> event.accept(visitor) }
        transcriber = engine
        return engine
    }

    @Suppress("ReturnCount")
    private fun onLine(line: TranscriptLine) {
        if (!active) return
        val generation = sessionGeneration
        val text = line.text?.trim().orEmpty()
        if (text.isEmpty()) return
        val samples = line.audioData ?: FloatArray(0)
        if (samples.isNotEmpty()) pendingSamples = samples
        if (!line.isComplete) {
            pendingText = text
            pendingLineId = line.id
            callbackScope.launch {
                if (!active || generation != sessionGeneration) return@launch
                lastText = text
                textSink(transcript.onPartial(line.id, text))
                scheduleFinalise()
            }
            return
        }
        if (line.id == lastEmittedLineId && text == lastEmitted) return
        callbackScope.launch {
            if (!active || generation != sessionGeneration) return@launch
            transcript.onComplete(line.id, text)
            emit(line.id, text, samples)
        }
    }

    /**
     * A short confirmation such as "yes" may never be marked complete by the recogniser. Emit the
     * unchanged text after a pause, mirroring the Sherpa controller's stability finalisation.
     */
    private fun scheduleFinalise() {
        val generation = sessionGeneration
        finaliseJob?.cancel()
        finaliseJob = callbackScope.launch {
            delay(TEXT_STABLE_FINALISE_MS)
            if (!active || generation != sessionGeneration) return@launch
            val lineId = pendingLineId ?: return@launch
            val text = pendingText.trim()
            if (text.isEmpty()) return@launch
            if (lineId == lastEmittedLineId && text == lastEmitted) return@launch
            val samples = pendingSamples
            transcript.commitActive(text)
            emit(lineId, text, samples)
        }
    }

    private fun emit(lineId: Long, text: String, samples: FloatArray) {
        if (!active) return
        lastEmitted = text
        lastEmittedLineId = lineId
        pendingText = ""
        pendingSamples = FloatArray(0)
        _state.update {
            it.copy(
                level = rms(samples).coerceIn(0f, 1f) * 4f,
            )
        }
        textSink(transcript.text())
        utteranceSink(text, samples)
    }

    private fun rms(samples: FloatArray): Float {
        if (samples.isEmpty()) return 0f
        var sum = 0.0
        for (sample in samples) sum += sample * sample
        return sqrt(sum / samples.size).toFloat()
    }

    override fun stop(onText: (String) -> Unit) = finish(onText)

    override fun stopAndSend(onText: (String) -> Unit) = finish(onText)

    private fun finish(onText: (String) -> Unit) {
        if (!active) return
        active = false
        sessionGeneration++
        finaliseJob?.cancel()
        finaliseJob = null
        recorder?.runCatching { stop() }
        recorder?.runCatching { release() }
        recorder = null
        audioJob?.cancel()
        audioJob = null
        val pendingId = pendingLineId
        val pending = pendingText.trim()
        val combined = if (pendingId != null && pending.isNotEmpty()) {
            transcript.onPartial(pendingId, pending)
        } else {
            transcript.text()
        }
        val text = combined.ifBlank { lastText.ifBlank { lastEmitted } }
        pendingText = ""
        pendingLineId = null
        pendingSamples = FloatArray(0)
        transcript.clear()
        if (text.isNotBlank()) onText(text)
        _state.value = VoiceInputState()
    }

    override fun cancel() {
        active = false
        sessionGeneration++
        finaliseJob?.cancel()
        finaliseJob = null
        recorder?.runCatching { stop() }
        recorder?.runCatching { release() }
        recorder = null
        audioJob?.cancel()
        audioJob = null
        pendingText = ""
        pendingLineId = null
        pendingSamples = FloatArray(0)
        transcript.clear()
        _state.value = VoiceInputState()
    }

    override fun release() {
        cancel()
        runCatching { transcriber?.close() }
        transcriber = null
        audioScope.cancel()
        callbackScope.cancel()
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
        return record
    }
}

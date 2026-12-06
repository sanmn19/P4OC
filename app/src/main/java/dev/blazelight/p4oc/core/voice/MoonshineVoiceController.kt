@file:Suppress("TooGenericExceptionCaught")

package dev.blazelight.p4oc.core.voice

import ai.moonshine.voice.MicTranscriber
import ai.moonshine.voice.TranscriptLine
import android.content.Context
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
import kotlinx.coroutines.launch
import kotlin.math.sqrt

/**
 * Moonshine's own streaming recogniser. The library owns the microphone and reports partial text
 * plus completed lines (with the audio for that line, which voice isolation uses).
 */
class MoonshineVoiceController(
    context: Context,
    private val modelStore: MoonshineModelStore,
) : VoiceController {

    private companion object {
        const val TAG = "MoonshineVoice"

        /** Moonshine does not always mark a short "yes" complete; finalise on unchanged text. */
        const val TEXT_STABLE_FINALISE_MS = 1400L
    }

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow(VoiceInputState())
    override val state: StateFlow<VoiceInputState> = _state.asStateFlow()

    private var engine: MicTranscriber? = null
    private var loadJob: Job? = null
    private var textSink: (String) -> Unit = {}
    private var utteranceSink: (String, FloatArray) -> Unit = { _, _ -> }
    private var lastText = ""
    private var lastCompleted = ""
    private var lastEmitted = ""
    private var pendingText = ""
    private var pendingSamples = FloatArray(0)
    private var finaliseJob: Job? = null
    private var active = false

    override fun start(
        onText: (String) -> Unit,
        onUtterance: (text: String, samples: FloatArray) -> Unit,
    ) {
        if (active) return
        active = true
        lastText = ""
        lastCompleted = ""
        lastEmitted = ""
        pendingText = ""
        pendingSamples = FloatArray(0)
        textSink = onText
        utteranceSink = onUtterance
        if (!modelStore.isReady()) {
            active = false
            _state.value = VoiceInputState(
                VoicePhase.Error,
                message = "Download the Moonshine model in Settings → Voice.",
            )
            return
        }
        _state.value = VoiceInputState(VoicePhase.Preparing, message = "Loading Moonshine…")
        loadJob?.cancel()
        loadJob = scope.launch {
            try {
                val transcriber = engine ?: createEngine().also { engine = it }
                if (!transcriber.isLoaded) {
                    transcriber.load()
                }
                if (!active) return@launch
                transcriber.start()
                if (!active) {
                    transcriber.stop()
                    return@launch
                }
                _state.value = VoiceInputState(VoicePhase.Listening)
            } catch (error: Exception) {
                AppLog.w(TAG, "Could not start: ${error.javaClass.simpleName}")
                active = false
                _state.value = VoiceInputState(
                    VoicePhase.Error,
                    message = "Could not start Moonshine. Check the model in Settings → Voice.",
                )
            }
        }
    }

    private fun createEngine(): MicTranscriber = MicTranscriber(appContext)
        .language("en")
        .modelArch(MoonshineModelStore.MODEL_ARCH)
        .onProgress { fraction, file ->
            _state.value = VoiceInputState(
                VoicePhase.Preparing,
                message = "Downloading $file (${(fraction * 100).toInt()}%)",
            )
        }
        .onText { text ->
            if (!active) return@onText
            lastText = text
            textSink(text)
            if (text.isNotBlank()) {
                pendingText = text
                scheduleFinalise()
            }
        }
        .onLine(::onLine)
        .onError { error ->
            AppLog.w(TAG, "Recogniser error: ${error.javaClass.simpleName}")
            active = false
            _state.value = VoiceInputState(VoicePhase.Error, message = "Moonshine stopped.")
        }

    @Suppress("ReturnCount")
    private fun onLine(line: TranscriptLine) {
        if (!active) return
        val text = line.text?.trim().orEmpty()
        if (text.isEmpty()) return
        val samples = line.audioData ?: FloatArray(0)
        if (samples.isNotEmpty()) pendingSamples = samples
        if (!line.isComplete) {
            pendingText = text
            scheduleFinalise()
            return
        }
        if (text == lastCompleted) return
        lastCompleted = text
        emit(text, samples)
    }

    /**
     * A short confirmation such as "yes" may never be marked complete by the recogniser. Emit the
     * unchanged text after a pause, mirroring the Sherpa controller's stability finalisation.
     */
    private fun scheduleFinalise() {
        finaliseJob?.cancel()
        finaliseJob = scope.launch {
            delay(TEXT_STABLE_FINALISE_MS)
            val text = pendingText.trim()
            if (active && text.isNotEmpty() && text != lastEmitted) {
                emit(text, pendingSamples)
            }
        }
    }

    private fun emit(text: String, samples: FloatArray) {
        lastEmitted = text
        pendingText = ""
        pendingSamples = FloatArray(0)
        _state.value = _state.value.copy(
            phase = VoicePhase.Listening,
            level = rms(samples).coerceIn(0f, 1f) * 4f,
        )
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
        active = false
        finaliseJob?.cancel()
        finaliseJob = null
        loadJob?.cancel()
        loadJob = null
        runCatching { engine?.stop() }
        val text = lastText.ifBlank { lastCompleted }
        if (text.isNotBlank()) onText(text)
        _state.value = VoiceInputState()
    }

    override fun cancel() {
        active = false
        finaliseJob?.cancel()
        finaliseJob = null
        loadJob?.cancel()
        loadJob = null
        runCatching { engine?.stop() }
        _state.value = VoiceInputState()
    }

    override fun release() {
        active = false
        finaliseJob?.cancel()
        loadJob?.cancel()
        runCatching { engine?.close() }
        engine = null
        scope.cancel()
    }
}

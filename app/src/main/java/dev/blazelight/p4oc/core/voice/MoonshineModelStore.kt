package dev.blazelight.p4oc.core.voice

import ai.moonshine.voice.MicTranscriber
import ai.moonshine.voice.ModelCache
import ai.moonshine.voice.ModelSpec
import android.content.Context
import dev.blazelight.p4oc.core.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Downloads and locates the Moonshine Medium streaming model.
 *
 * The Moonshine library keeps its model under `noBackupFilesDir/moonshine-models`; the app only
 * manages that directory so a model can be deleted from Settings and never lives in the APK.
 */
class MoonshineModelStore(context: Context) {

    companion object {
        /** ModelSpec / MicTranscriber arch id: 5 = medium streaming, English. */
        const val MODEL_ARCH = 5
        private const val TAG = "MoonshineModel"
        private const val LANGUAGE = "en"
        private const val SAMPLE_RATE = 16_000

        private val MODEL_FILES = listOf(
            "adapter.ort",
            "cross_kv.ort",
            "decoder_kv.ort",
            "encoder.ort",
            "frontend.model.ort",
            "frontend.weights.ort",
            "streaming_config.json",
            "tokenizer.bin",
        )
    }

    sealed interface State {
        data object NotDownloaded : State
        data class Downloading(val progress: Float, val file: String) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<State>(
        if (isReady()) State.Ready else State.NotDownloaded,
    )
    val state: StateFlow<State> = _state.asStateFlow()

    fun modelDirectory(): File {
        val spec = ModelSpec.stt(LANGUAGE, MODEL_ARCH, false)
        return ModelCache.directoryFor(appContext, spec, ModelCache.defaultRoot(appContext))
    }

    fun isReady(): Boolean = modelDirectory().let { directory ->
        MODEL_FILES.all { name ->
            val file = File(directory, name)
            file.isFile && file.length() > 0
        }
    }

    fun modelBytes(): Long = modelDirectory().walkTopDown()
        .filter { it.isFile }
        .sumOf { it.length() }

    suspend fun download() {
        if (isReady()) {
            _state.value = State.Ready
            return
        }
        _state.value = State.Downloading(0f, "model")
        val result = withContext(Dispatchers.IO) {
            runCatching {
                MicTranscriber(appContext)
                    .language(LANGUAGE)
                    .modelArch(MODEL_ARCH)
                    .callbacksOnMainThread(false)
                    .onProgress { fraction, file ->
                        _state.value = State.Downloading(fraction.coerceIn(0f, 1f), file)
                    }
                    .also { it.load() }
                    .close()
            }
        }
        _state.value = result.fold(
            onSuccess = { if (isReady()) State.Ready else State.Failed("Model files are incomplete.") },
            onFailure = { error ->
                AppLog.w(TAG, "Download failed: ${error.javaClass.simpleName}")
                State.Failed("Could not download the Moonshine model.")
            },
        )
    }

    /** Debug/test helper: transcribe a 16 kHz WAV with the downloaded model. */
    suspend fun transcribe(wavBytes: ByteArray): String = withContext(Dispatchers.IO) {
        val samples = WavPcm.toFloatSamples(wavBytes)
        val transcriber = MicTranscriber(appContext)
            .language(LANGUAGE)
            .modelArch(MODEL_ARCH)
            .callbacksOnMainThread(false)
        try {
            transcriber.load()
            transcriber.transcribeWithoutStreaming(samples, SAMPLE_RATE).text()
        } finally {
            transcriber.close()
        }
    }

    fun delete() {
        runCatching { modelDirectory().deleteRecursively() }
            .onFailure { AppLog.w(TAG, "Could not delete model: ${it.javaClass.simpleName}") }
        _state.value = State.NotDownloaded
    }
}

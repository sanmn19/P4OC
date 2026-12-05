@file:Suppress("MagicNumber", "TooGenericExceptionCaught")

package dev.blazelight.p4oc.core.voice

import android.content.Context
import dev.blazelight.p4oc.core.log.AppLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit

/** Downloads the speaker-embedding model used to tell the user's voice from other people. */
class SpeakerModelStore(private val context: Context) {

    sealed interface State {
        data object NotDownloaded : State
        data class Downloading(val bytes: Long, val total: Long) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    private companion object {
        const val TAG = "SpeakerModelStore"
        const val DIR = "speaker"
        const val FILE = "speaker-embedding.onnx"
        const val URL =
            "https://huggingface.co/csukuangfj/speaker-embedding-models/resolve/main/wespeaker_en_voxceleb_CAM++.onnx"
        const val APPROX_BYTES = 27L * 1024 * 1024
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val _state = MutableStateFlow<State>(
        if (isReady()) State.Ready else State.NotDownloaded
    )
    val state: StateFlow<State> = _state.asStateFlow()

    fun modelFile(): File = File(File(context.filesDir, DIR).apply { mkdirs() }, FILE)

    fun isReady(): Boolean = modelFile().length() > 0

    @Suppress("CyclomaticComplexMethod")
    suspend fun download(): Boolean = withContext(Dispatchers.IO) {
        val target = modelFile()
        val partial = File(target.path + ".part")
        _state.value = State.Downloading(0, APPROX_BYTES)
        try {
            val request = Request.Builder().url(URL).build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) error("HTTP ${response.code}")
                val body = response.body ?: error("empty response")
                val total = body.contentLength().takeIf { it > 0 } ?: APPROX_BYTES
                body.byteStream().use { input ->
                    partial.outputStream().use { output ->
                        val buffer = ByteArray(256 * 1024)
                        var copied = 0L
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            copied += read
                            _state.value = State.Downloading(copied, total)
                        }
                    }
                }
            }
            if (partial.length() <= 0L) error("empty model")
            if (target.exists()) target.delete()
            if (!partial.renameTo(target)) error("could not move the model into place")
            _state.value = State.Ready
            true
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            AppLog.w(TAG, "Speaker model download failed: ${error.javaClass.simpleName}")
            partial.delete()
            _state.value = State.Failed("Download failed. Check the connection and try again.")
            false
        }
    }

    fun delete() {
        modelFile().delete()
        _state.value = State.NotDownloaded
    }
}

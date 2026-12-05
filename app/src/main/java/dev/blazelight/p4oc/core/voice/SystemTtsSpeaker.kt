@file:Suppress("TooGenericExceptionCaught", "MagicNumber")

package dev.blazelight.p4oc.core.voice

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dev.blazelight.p4oc.core.log.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID

/** Turns the assistant's reply into speech. */
interface TtsSpeaker {
    val speaking: StateFlow<Boolean>

    fun speak(text: String)

    fun stop()
}

/**
 * Android's built-in engine. Uses an installed offline voice when the device has one, so it needs no
 * model download and respects the user's TTS settings.
 */
class SystemTtsSpeaker(context: Context) : TtsSpeaker {

    private companion object {
        const val TAG = "SystemTts"
    }

    private val appContext = context.applicationContext
    private val _speaking = MutableStateFlow(false)
    override val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    @Volatile
    private var engine: TextToSpeech? = null

    @Volatile
    private var ready = false

    private val pending = ArrayDeque<String>()

    init {
        engine = TextToSpeech(appContext) { status ->
            ready = status == TextToSpeech.SUCCESS
            if (!ready) {
                AppLog.w(TAG, "TextToSpeech unavailable")
                _speaking.value = false
                return@TextToSpeech
            }
            engine?.language = Locale.getDefault()
            engine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    _speaking.value = true
                }

                override fun onDone(utteranceId: String?) = finish(utteranceId)

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finish(utteranceId)

                override fun onError(utteranceId: String?, errorCode: Int) = finish(utteranceId)
            })
            while (pending.isNotEmpty()) enqueue(pending.removeFirst())
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun finish(utteranceId: String?) {
        if (pending.isEmpty()) _speaking.value = false
    }

    override fun speak(text: String) {
        if (text.isBlank()) return
        if (!ready) {
            pending.addLast(text)
            return
        }
        enqueue(text)
    }

    private fun enqueue(text: String) {
        val id = UUID.randomUUID().toString()
        _speaking.value = true
        val params = Bundle()
        engine?.speak(text, TextToSpeech.QUEUE_ADD, params, id)
    }

    override fun stop() {
        pending.clear()
        runCatching { engine?.stop() }
        _speaking.value = false
    }
}

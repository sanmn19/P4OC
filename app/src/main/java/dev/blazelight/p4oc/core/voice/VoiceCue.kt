@file:Suppress("TooGenericExceptionCaught")

package dev.blazelight.p4oc.core.voice

import android.media.AudioManager
import android.media.ToneGenerator
import dev.blazelight.p4oc.core.log.AppLog

/** Short earcons so a hands-free session is usable without looking at the screen. */
interface VoiceCue {
    /** The wake word was recognised: the request is being captured. */
    fun captured()

    /** The request was sent and the agent is working. */
    fun sent()

    /** Nothing of ours heard / the request was dropped (for example another speaker). */
    fun dismissed()

    /** Frees the audio device held for earcons. */
    fun release() = Unit

    object None : VoiceCue {
        override fun captured() = Unit
        override fun sent() = Unit
        override fun dismissed() = Unit
    }
}

/** System tones: no assets, no download, respects the media volume. */
class SystemVoiceCue : VoiceCue {

    private companion object {
        const val TAG = "VoiceCue"
        const val VOLUME = 80
        const val DURATION_MS = 120
    }

    private val tone: ToneGenerator? = runCatching {
        ToneGenerator(AudioManager.STREAM_MUSIC, VOLUME)
    }.onFailure { AppLog.w(TAG, "ToneGenerator unavailable: ${it.javaClass.simpleName}") }
        .getOrNull()

    override fun captured() = play(ToneGenerator.TONE_PROP_ACK, DURATION_MS)

    override fun sent() = play(ToneGenerator.TONE_PROP_BEEP2, DURATION_MS)

    override fun dismissed() = play(ToneGenerator.TONE_PROP_NACK, DURATION_MS)

    override fun release() {
        runCatching { tone?.release() }
    }

    private fun play(type: Int, durationMs: Int) {
        runCatching { tone?.startTone(type, durationMs) }
    }
}

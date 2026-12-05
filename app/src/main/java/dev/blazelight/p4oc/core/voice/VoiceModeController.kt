@file:Suppress("TooGenericExceptionCaught", "LoopWithTooManyJumpStatements")

package dev.blazelight.p4oc.core.voice

import dev.blazelight.p4oc.core.log.AppLog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Hands-free conversation loop. While active it keeps the streaming recogniser running, waits for the
 * wake word, routes the request (side chat by default, main thread on request), speaks a summary of
 * the reply and starts listening again. Nothing is said or sent unless the wake word was heard.
 */
class VoiceModeController(
    private val scope: CoroutineScope,
    private val stt: VoiceController,
    private val tts: TtsSpeaker,
    private val actions: Actions,
    /** Decides whether an utterance belongs to the enrolled speaker. Null = no isolation. */
    private val speakerGate: SpeakerGateCheck? = null,
) {
    fun interface SpeakerGateCheck {
        fun isEnrolledSpeaker(samples: FloatArray): Boolean
    }
    interface Actions {
        /** Creates (or reuses) the side conversation. False when it cannot be created. */
        suspend fun prepareSideChat(): Boolean

        /** Sends [prompt] to the side conversation and returns its reply text. */
        suspend fun askSideChat(prompt: String): String?

        /** Sends [prompt] to the open chat and returns its reply text. */
        suspend fun askMainChat(prompt: String): String?

        /** Drops the side conversation so the next question starts fresh. */
        suspend fun resetSideChat()
    }

    /** [Capturing] is shown in red from the wake word until the request has been sent. */
    enum class Phase { Off, Listening, Capturing, Thinking, Speaking }

    data class State(
        val active: Boolean = false,
        val phase: Phase = Phase.Off,
        val level: Float = 0f,
        val lastHeard: String? = null,
        val lastReply: String? = null,
        val message: String? = null,
    )

    private companion object {
        const val TAG = "VoiceMode"
        const val SPEAK_POLL_MS = 150L
        const val MAX_SPEAK_WAIT_MS = 120_000L
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var levelJob: Job? = null

    /** Wake word heard with nothing after it; the next utterance is the request. */
    private var awaitingPrompt = false

    val isActive: Boolean get() = _state.value.active

    fun start() {
        if (isActive) return
        _state.value = State(active = true, phase = Phase.Listening)
        scope.launch {
            val ready = runCatching { actions.prepareSideChat() }.getOrDefault(false)
            if (!ready) {
                _state.value = State(message = "Could not start a side conversation.")
                stop()
                return@launch
            }
            listen()
        }
        levelJob = scope.launch {
            stt.state.collect { voice ->
                if (voice.phase == VoicePhase.Error) {
                    _state.value = _state.value.copy(message = voice.message)
                }
                _state.value = _state.value.copy(level = voice.level)
            }
        }
    }

    fun stop() {
        levelJob?.cancel()
        levelJob = null
        runCatching { stt.cancel() }
        runCatching { tts.stop() }
        _state.value = State()
    }

    private fun listen() {
        _state.value = _state.value.copy(phase = Phase.Listening, message = null)
        stt.start(onText = { }, onUtterance = { text, samples -> onUtterance(text, samples) })
    }

    @Suppress("ReturnCount")
    private fun onUtterance(text: String, samples: FloatArray) {
        // Capturing is valid too: the wake word was heard and the request is still coming.
        val phase = _state.value.phase
        if (phase != Phase.Listening && phase != Phase.Capturing) return
        // Voice isolation: other people in the car are dropped before the wake word is considered.
        if (speakerGate?.isEnrolledSpeaker(samples) == false) {
            dev.blazelight.p4oc.core.notification.NotificationDiagnostics.record(
                "voice mode ignored a different speaker"
            )
            _state.value = _state.value.copy(lastHeard = "ignored another speaker")
            return
        }
        _state.value = _state.value.copy(lastHeard = text)
        // "… and then opencode" ends the utterance; the next one carries the request.
        if (awaitingPrompt && !VoiceCommandParser.hasWakeWord(text)) {
            awaitingPrompt = false
            val prompt = text.trim()
            if (prompt.isNotEmpty()) {
                _state.value = _state.value.copy(phase = Phase.Capturing)
                runCommand { actions.askSideChat(prompt) }
                return
            }
        }
        val command = VoiceCommandParser.parse(text)
        if (command is VoiceCommand.Ignored) {
            awaitingPrompt = VoiceCommandParser.hasWakeWord(text)
            if (awaitingPrompt) _state.value = _state.value.copy(phase = Phase.Capturing)
            return
        }
        awaitingPrompt = false
        _state.value = _state.value.copy(phase = Phase.Capturing)
        when (command) {
            is VoiceCommand.Reset -> runCommand {
                actions.resetSideChat()
                "Side conversation cleared."
            }
            is VoiceCommand.Side -> runCommand { actions.askSideChat(command.prompt) }
            is VoiceCommand.Main -> runCommand { actions.askMainChat(command.prompt) }
        }
    }

    private fun runCommand(block: suspend () -> String?) {
        stt.stop { }
        scope.launch {
            // Stay in the red capture state until the request has actually been sent; the
            // block returns once the send (and its reply fetch) completed.
            _state.value = _state.value.copy(phase = Phase.Capturing)
            val reply = runCatching { block() }.getOrElse { error ->
                AppLog.w(TAG, "Voice command failed: ${error.javaClass.simpleName}")
                null
            }
            _state.value = _state.value.copy(phase = Phase.Thinking)
            val summary = SpeechSummary.summarize(reply)
            if (summary.isNotBlank()) {
                _state.value = _state.value.copy(phase = Phase.Speaking, lastReply = summary)
                tts.speak(summary)
                awaitSpeechEnd()
            }
            if (_state.value.active) listen()
        }
    }

    private suspend fun awaitSpeechEnd() {
        var waited = 0L
        while (tts.speaking.value && waited < MAX_SPEAK_WAIT_MS) {
            delay(SPEAK_POLL_MS)
            waited += SPEAK_POLL_MS
        }
    }
}

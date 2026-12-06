package dev.blazelight.p4oc.core.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Voice control for the whole app, started from Home: find chats, open or switch to them, fork one.
 * Opening a chat hands the microphone over to that chat's voice mode.
 */
class GlobalVoiceController(
    private val scope: CoroutineScope,
    private val stt: VoiceController,
    private val tts: TtsSpeaker,
    private val cue: VoiceCue,
    private val actions: Actions,
) {
    interface Actions {
        /** Chats matching a spoken description, best first. */
        suspend fun findChats(query: String): List<ChatChoice>

        /** Opens (or switches to) the chat and starts its voice mode. */
        suspend fun openChat(choice: ChatChoice): Boolean

        /** Forks the chat and opens the fork. */
        suspend fun forkChat(choice: ChatChoice): Boolean
    }

    data class ChatChoice(
        val sessionId: String,
        val title: String,
        val project: String,
        val serverRef: dev.blazelight.p4oc.domain.server.ServerRef? = null,
        val workspace: dev.blazelight.p4oc.domain.workspace.Workspace? = null,
    )

    enum class Phase { Off, Listening, Capturing, Confirming, Working, Speaking }

    data class State(
        val active: Boolean = false,
        val phase: Phase = Phase.Off,
        val level: Float = 0f,
        val heard: String? = null,
        val reply: String? = null,
        val choices: List<ChatChoice> = emptyList(),
        val question: String? = null,
        val message: String? = null,
    )

    private companion object {
        const val SPEAK_POLL_MS = 150L
        const val MAX_SPEAK_WAIT_MS = 90_000L
        const val MAX_CHOICES = 5

        /** Speech recognisers often spell out a bare number. */
        val SPOKEN_NUMBERS = mapOf(
            "one" to 1, "first" to 1,
            "two" to 2, "second" to 2,
            "three" to 3, "third" to 3,
            "four" to 4, "fourth" to 4,
            "five" to 5, "fifth" to 5,
        )
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var levelJob: Job? = null
    private var pending: (suspend () -> Boolean)? = null
    private var pendingQuestion: String? = null
    private var lastChoices: List<ChatChoice> = emptyList()
    private var awaitingCommand = false
    private var wakeCued = false

    fun start() {
        if (_state.value.active) return
        awaitingCommand = false
        wakeCued = false
        _state.value = State(active = true, phase = Phase.Listening)
        listen()
        levelJob = scope.launch {
            stt.state.collect { voice -> _state.value = _state.value.copy(level = voice.level) }
        }
    }

    fun stop() {
        awaitingCommand = false
        wakeCued = false
        levelJob?.cancel()
        levelJob = null
        runCatching { stt.cancel() }
        runCatching { tts.stop() }
        _state.value = State()
    }

    private fun listen(phase: Phase = Phase.Listening) {
        _state.value = _state.value.copy(phase = phase, heard = null)
        wakeCued = false
        stt.start(
            onText = { text -> onPartial(text) },
            onUtterance = { text, _ -> onUtterance(text) },
        )
    }

    /** Partial text lets the banner turn red the moment the wake word is heard. */
    private fun onPartial(text: String) {
        if (!_state.value.active || _state.value.phase != Phase.Listening) return
        if (wakeCued || !WakeWordMatcher.contains(text)) return
        wakeCued = true
        cue.captured()
        _state.value = _state.value.copy(phase = Phase.Capturing, heard = text)
    }

    @Suppress("ReturnCount", "CyclomaticComplexMethod")
    private fun onUtterance(text: String) {
        val phase = _state.value.phase
        if (phase != Phase.Listening && phase != Phase.Confirming && phase != Phase.Capturing) return
        _state.value = _state.value.copy(heard = text)
        // While a question is pending a bare "yes" / "no" is enough; no second wake word.
        if (phase == Phase.Confirming) {
            if (GlobalVoiceCommandParser.isConfirm(text)) {
                cue.captured()
                stt.stop { }
                confirm()
                return
            }
            if (GlobalVoiceCommandParser.isCancel(text)) {
                cue.captured()
                stt.stop { }
                cancel()
                return
            }
        }
        val hasWake = WakeWordMatcher.contains(text)
        if (!hasWake && !awaitingCommand) return
        if (hasWake) {
            if (!wakeCued) cue.captured()
            wakeCued = true
            _state.value = _state.value.copy(phase = Phase.Capturing)
        }
        val command = if (!hasWake && awaitingCommand) {
            GlobalVoiceCommandParser.parse("opencode $text")
        } else {
            GlobalVoiceCommandParser.parse(text)
        }
        if (command is GlobalVoiceCommand.Ignored) {
            // "opencode" alone makes the next utterance the request; keep the red capture state.
            awaitingCommand = hasWake
            return
        }
        awaitingCommand = false
        wakeCued = false
        stt.stop { }
        when (command) {
            is GlobalVoiceCommand.Confirm -> confirm()
            is GlobalVoiceCommand.Cancel -> cancel()
            is GlobalVoiceCommand.FindChats -> runBlock { findChats(command.query) }
            is GlobalVoiceCommand.OpenChat -> ask(command.target, fork = false)
            is GlobalVoiceCommand.SwitchChat -> ask(command.target, fork = false)
            is GlobalVoiceCommand.ForkChat -> ask(command.target ?: "", fork = true)
            GlobalVoiceCommand.Ignored -> Unit
        }
    }

    private fun findChats(query: String) {
        scope.launch {
            _state.value = _state.value.copy(phase = Phase.Working)
            val choices = runCatching { actions.findChats(query) }.getOrDefault(emptyList()).take(MAX_CHOICES)
            lastChoices = choices
            _state.value = _state.value.copy(
                phase = Phase.Speaking,
                choices = choices,
                reply = if (choices.isEmpty()) "No chats matched." else null,
            )
            if (choices.isEmpty()) {
                tts.speak("No chats matched $query.")
            } else {
                tts.speak(
                    choices.mapIndexed { index, choice -> "${index + 1}. ${choice.title} in ${choice.project}" }
                        .joinToString(". ") + ". Say open and the number, or the title.",
                )
            }
            awaitSpeechEnd()
            if (_state.value.active) listen()
        }
    }

    /** Tapping a listed chat opens it immediately; the tap is already the confirmation. */
    fun pick(choice: ChatChoice) {
        lastChoices = listOf(choice)
        open(choice, fork = false)
    }

    private fun ask(target: String, fork: Boolean) {
        val choice = resolve(target)
        if (choice == null) {
            speakAndListen("I could not find a chat called $target.")
            return
        }
        confirmOpen(choice, fork)
    }

    private fun open(choice: ChatChoice, fork: Boolean) {
        scope.launch {
            _state.value = _state.value.copy(phase = Phase.Working)
            val ok = runCatching { if (fork) actions.forkChat(choice) else actions.openChat(choice) }
                .getOrDefault(false)
            if (ok) stop() else speakAndListen("That did not work.")
        }
    }

    private fun confirmOpen(choice: ChatChoice, fork: Boolean) {
        pending = {
            val ok = runCatching { if (fork) actions.forkChat(choice) else actions.openChat(choice) }
                .getOrDefault(false)
            if (ok) stop()
            ok
        }
        pendingQuestion = if (fork) {
            "Fork ${choice.title}?"
        } else {
            "Open ${choice.title} in ${choice.project}?"
        }
        cue.captured()
        _state.value = _state.value.copy(
            phase = Phase.Confirming,
            question = pendingQuestion,
            choices = lastChoices,
        )
        tts.speak("$pendingQuestion Say confirm or cancel.")
        scope.launch {
            awaitSpeechEnd()
            // Stay in the confirmation phase so a bare "yes" / "no" is accepted.
            if (_state.value.active) listen(Phase.Confirming)
        }
    }

    private fun confirm() {
        val action = pending ?: return
        pending = null
        pendingQuestion = null
        scope.launch {
            _state.value = _state.value.copy(phase = Phase.Working, question = null)
            val ok = runCatching { action() }.getOrDefault(false)
            if (!ok) {
                speakAndListen("That did not work.")
            }
        }
    }

    private fun cancel() {
        pending = null
        pendingQuestion = null
        speakAndListen("Cancelled.")
    }

    private fun runBlock(block: suspend () -> Unit) {
        scope.launch { block() }
    }

    private fun speakAndListen(line: String) {
        scope.launch {
            _state.value = _state.value.copy(phase = Phase.Speaking, reply = line)
            tts.speak(line)
            awaitSpeechEnd()
            if (_state.value.active) listen()
        }
    }

    @Suppress("ReturnCount")
    private fun resolve(target: String): ChatChoice? {
        val text = target.trim()
        if (text.isEmpty()) return lastChoices.singleOrNull()
        val index = text.toIntOrNull() ?: SPOKEN_NUMBERS[text.lowercase()]
        if (index != null) return lastChoices.getOrNull(index - 1)
        return lastChoices.firstOrNull { it.title.equals(text, ignoreCase = true) }
            ?: lastChoices.firstOrNull { it.title.contains(text, ignoreCase = true) }
    }

    private suspend fun awaitSpeechEnd() {
        var waited = 0L
        while (tts.speaking.value && waited < MAX_SPEAK_WAIT_MS) {
            delay(SPEAK_POLL_MS)
            waited += SPEAK_POLL_MS
        }
    }
}

package dev.blazelight.p4oc.core.voice

/**
 * What a spoken utterance means in voice mode. Every utterance must start with the wake word so
 * ordinary conversation in the car is never sent to the agent.
 */
sealed interface VoiceCommand {
    val prompt: String

    /** "opencode <prompt>" — a side conversation that does not touch the open chat. */
    data class Side(override val prompt: String) : VoiceCommand

    /** "opencode main thread <prompt>" — recorded in the open chat. */
    data class Main(override val prompt: String) : VoiceCommand

    /** "opencode clear" / "opencode reset" — drop the side conversation and start a new one. */
    data object Reset : VoiceCommand {
        override val prompt: String = ""
    }

    /** Chat settings addressed by voice. */
    sealed interface Control : VoiceCommand {
        override val prompt: String get() = ""

        data class Mode(val plan: Boolean) : Control

        data class Model(val query: String) : Control

        data class Effort(val level: String?) : Control
    }

    /** Not addressed to the app, or addressed but empty. */
    data object Ignored : VoiceCommand {
        override val prompt: String = ""
    }
}

/**
 * Parses dictated text into [VoiceCommand]s.
 *
 * The wake word tolerates the ways speech recognition spells it; see [WakeWordMatcher].
 */
object VoiceCommandParser {
    private val MAIN_THREAD = Regex(
        """^main[\s-]?thread\b[\s,.:;!?-]*""",
        RegexOption.IGNORE_CASE,
    )
    private val RESET = Regex(
        """^(?:clear|reset|start over|new (?:side )?(?:chat|conversation))\s*[.!?]*$""",
        RegexOption.IGNORE_CASE,
    )

    @Suppress("ReturnCount")
    fun parse(transcript: String): VoiceCommand {
        val trimmed = transcript.trim()
        if (trimmed.isEmpty()) return VoiceCommand.Ignored
        // The last mention wins: "… opencode opencode run the tests" is "run the tests".
        val wake = WakeWordMatcher.findLast(trimmed) ?: return VoiceCommand.Ignored
        val rest = trimmed.substring(wake.endIndex).trim()
        if (rest.isEmpty()) return VoiceCommand.Ignored
        if (RESET.matches(rest)) return VoiceCommand.Reset
        parseControl(rest)?.let { return it }
        MAIN_THREAD.find(rest)?.let { main ->
            val prompt = rest.substring(main.range.last + 1).trim()
            return if (prompt.isEmpty()) VoiceCommand.Ignored else VoiceCommand.Main(prompt)
        }
        return VoiceCommand.Side(rest)
    }

    private val BUILD_MODE = Regex("^(?:build|code)\\s*(?:mode|agent)?\\s*[.!?]*$", RegexOption.IGNORE_CASE)
    private val PLAN_MODE = Regex("^plan\\s*(?:mode|agent)?\\s*[.!?]*$", RegexOption.IGNORE_CASE)
    private val MODEL = Regex(
        "^(?:switch|change|use|set)?\\s*(?:the\\s+)?model\\s+(?:to\\s+)?(.+)$",
        RegexOption.IGNORE_CASE,
    )
    private val EFFORT = Regex(
        "^(?:set\\s+)?(?:reasoning\\s+)?effort\\s+(off|none|low|medium|high)\\s*[.!?]*$",
        RegexOption.IGNORE_CASE,
    )

    private fun parseControl(rest: String): VoiceCommand.Control? = when {
        PLAN_MODE.matches(rest) -> VoiceCommand.Control.Mode(plan = true)
        BUILD_MODE.matches(rest) -> VoiceCommand.Control.Mode(plan = false)
        MODEL.matches(rest) -> MODEL.find(rest)?.groupValues?.get(1)?.trim()
            ?.takeIf(String::isNotBlank)
            ?.let { VoiceCommand.Control.Model(it) }
        EFFORT.matches(rest) -> EFFORT.find(rest)?.groupValues?.get(1)?.let { level ->
            val normalized = level.lowercase()
            VoiceCommand.Control.Effort(if (normalized == "off" || normalized == "none") null else normalized)
        }
        else -> null
    }

    /** True when [transcript] contains the wake word, even if no command follows yet. */
    fun hasWakeWord(transcript: String): Boolean = WakeWordMatcher.contains(transcript)
}

package dev.blazelight.p4oc.core.voice

/** A command for the whole app (Home), as opposed to the per-chat voice mode. */
sealed interface GlobalVoiceCommand {
    data class FindChats(val query: String) : GlobalVoiceCommand

    data class OpenChat(val target: String) : GlobalVoiceCommand

    data class SwitchChat(val target: String) : GlobalVoiceCommand

    data class ForkChat(val target: String?) : GlobalVoiceCommand

    data object Confirm : GlobalVoiceCommand

    data object Cancel : GlobalVoiceCommand

    data object Ignored : GlobalVoiceCommand
}

object GlobalVoiceCommandParser {
    private val WAKE_WORD = Regex(
        """(?:hey\s+|ok\s+|okay\s+)?open[\s-]?cod(?:e|es|ed)?\b[\s,.:;!?-]*""",
        RegexOption.IGNORE_CASE,
    )
    private val FIND = Regex(
        "^(?:find|look\\s*up|search|show)\\s+(?:chats?|sessions?)?\\s*(?:for|about|with|in)?\\s*(.+)$",
        RegexOption.IGNORE_CASE,
    )
    private val OPEN = Regex("^(?:open|go\\s+to)\\s+(?:chat\\s+|session\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val SWITCH = Regex("^switch\\s+(?:to\\s+)?(?:chat\\s+|session\\s+)?(.+)$", RegexOption.IGNORE_CASE)
    private val FORK = Regex(
        "^fork(?:\\s+(?:this|the)\\s+(?:chat|session))?\\s*(.*)$",
        RegexOption.IGNORE_CASE,
    )
    private val CONFIRM = Regex("^(?:yes|yeah|yep|confirm|do it|go ahead)\\s*[.!?]*$", RegexOption.IGNORE_CASE)
    private val CANCEL = Regex("^(?:no|nope|cancel|stop|never mind)\\s*[.!?]*$", RegexOption.IGNORE_CASE)

    /** Parses an utterance heard on Home; the wake word may appear anywhere. */
    @Suppress("ReturnCount")
    fun parse(transcript: String): GlobalVoiceCommand {
        val match = WAKE_WORD.findAll(transcript).lastOrNull() ?: return GlobalVoiceCommand.Ignored
        val rest = transcript.substring(match.range.last + 1).trim()
        if (rest.isEmpty()) return GlobalVoiceCommand.Ignored
        if (CONFIRM.matches(rest)) return GlobalVoiceCommand.Confirm
        if (CANCEL.matches(rest)) return GlobalVoiceCommand.Cancel
        FIND.find(rest)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotBlank)?.let {
            return GlobalVoiceCommand.FindChats(it)
        }
        OPEN.find(rest)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotBlank)?.let {
            return GlobalVoiceCommand.OpenChat(it)
        }
        SWITCH.find(rest)?.groupValues?.get(1)?.trim()?.takeIf(String::isNotBlank)?.let {
            return GlobalVoiceCommand.SwitchChat(it)
        }
        FORK.find(rest)?.let { fork ->
            return GlobalVoiceCommand.ForkChat(fork.groupValues.getOrNull(1)?.trim()?.takeIf(String::isNotBlank))
        }
        return GlobalVoiceCommand.Ignored
    }

    fun isConfirm(transcript: String): Boolean = CONFIRM.matches(transcript.trim())

    fun isCancel(transcript: String): Boolean = CANCEL.matches(transcript.trim())
}

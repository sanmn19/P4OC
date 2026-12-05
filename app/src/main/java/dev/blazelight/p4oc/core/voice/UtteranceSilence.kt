package dev.blazelight.p4oc.core.voice

/**
 * Decides when a dictated utterance is finished because the speaker stopped.
 *
 * The recogniser's own endpoint is preferred; this covers streams where no endpoint fires. It keys on
 * **text stability** rather than microphone level: while someone is speaking the transcript keeps
 * growing, and when they stop it stops changing. Level-based silence cannot work here — road noise
 * keeps the meter above any fixed threshold, which used to make a single utterance accumulate several
 * "opencode"s, while a quiet mid-sentence pause could also end it early.
 */
object UtteranceSilence {

    fun isFinished(
        hasText: Boolean,
        lastTextChangeAt: Long,
        now: Long,
        windowMs: Long,
    ): Boolean = hasText && now - lastTextChangeAt >= windowMs
}

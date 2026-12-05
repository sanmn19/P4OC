package dev.blazelight.p4oc.core.voice

/**
 * Decides when a dictated utterance is finished because the speaker stopped.
 *
 * The recogniser's own endpoint is preferred; this covers streams where no endpoint fires. It must be
 * generous: a natural pause mid-sentence ("… send a message, | asking what were the alternatives")
 * is not the end of the request.
 */
object UtteranceSilence {

    fun isFinished(
        hasText: Boolean,
        lastVoiceAt: Long,
        now: Long,
        windowMs: Long,
    ): Boolean = hasText && now - lastVoiceAt >= windowMs
}

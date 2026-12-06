package dev.blazelight.p4oc.core.voice

/**
 * Finds the wake word in continuous speech.
 *
 * Speech recognition spells "opencode" many ways — `open code`, `opencode`, `opten code`,
 * `often code`, `open coat`, `and code`. A regex cannot cover those without exploding, so this
 * matcher compares word tokens to the canonical phrase with a small edit budget.
 */
object WakeWordMatcher {
    /** End of the matched wake phrase, including trailing punctuation, so the request starts after it. */
    data class Match(val endIndex: Int)

    private const val MAX_WORD_EDITS = 2
    private const val MAX_CODE_EDITS = 2
    private val WORD = Regex("\\p{L}+")
    private val TRAILING = Regex("[\\s,.:;!?'\"-]*")

    /** The last wake word in [transcript], because "opencode … opencode <request>" means the request. */
    fun findLast(transcript: String): Match? {
        val words = WORD.findAll(transcript).toList()
        var best: Match? = null
        for (index in words.indices) {
            val first = words[index].value.lowercase()
            val second = words.getOrNull(index + 1)?.value?.lowercase()
            val pairEnd = if (second != null && isWakePair(first, second)) {
                words[index + 1].range.last + 1
            } else {
                null
            }
            when {
                pairEnd != null -> best = matchAfter(transcript, pairEnd)
                isSingleWakeWord(first) -> best = matchAfter(transcript, words[index].range.last + 1)
            }
        }
        return best
    }

    fun contains(transcript: String): Boolean = findLast(transcript) != null

    private fun isSingleWakeWord(word: String): Boolean =
        editDistance(word, "opencode") <= 1 ||
            editDistance(word, "opencodes") <= 1 ||
            editDistance(word, "opencoded") <= 1

    private fun isWakePair(first: String, second: String): Boolean {
        // The second word must still look like "code"; "open one" is a command, not a wake word.
        val codeLike = second.startsWith("c") && editDistance(second, "code") <= MAX_CODE_EDITS
        val openLike = first.startsWith("o") && editDistance(first, "open") <= MAX_WORD_EDITS
        val andCode = first == "and" && second == "code"
        val joined = editDistance(first + second, "opencode") <= 1
        return andCode || (codeLike && openLike) || joined
    }

    private fun matchAfter(text: String, index: Int): Match {
        val tail = text.substring(index)
        val trailing = TRAILING.find(tail)?.range?.last?.plus(1) ?: 0
        return Match(index + trailing)
    }

    @Suppress("ReturnCount")
    private fun editDistance(a: String, b: String): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > MAX_WORD_EDITS) return Int.MAX_VALUE / 2
        val previous = IntArray(b.length + 1) { it }
        val current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(
                    current[j - 1] + 1,
                    previous[j] + 1,
                    previous[j - 1] + cost,
                )
            }
            previous.indices.forEach { previous[it] = current[it] }
        }
        return previous[b.length]
    }
}

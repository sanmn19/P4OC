package dev.blazelight.p4oc.core.haptic

const val VIBRATION_SLOT_DURATION_MS = 40
const val VIBRATION_CUSTOM_SLOT_COUNT = 30
const val VIBRATION_MAX_SLOT_COUNT = 80
const val VIBRATION_MAX_LEVEL = 4

private const val LEVEL_OFF = 0
private const val LEVEL_LOW = 1
private const val LEVEL_MEDIUM = 2
private const val LEVEL_HIGH = 3
private const val LEVEL_FULL = 4
private const val MAX_HARDWARE_AMPLITUDE = 255
private val ENCODED_LEVEL_RANGE = '0'..('0' + VIBRATION_MAX_LEVEL)

enum class VibrationPattern(val storageValue: String, val isSong: Boolean = false) {
    Off("none"),
    TripleBuzz("triple_buzz"),
    DoublePulse("double_pulse"),
    Ramp("ramp"),
    Sos("sos"),
    Custom("custom"),
    SevenNationArmy("song_seven_nation_army", isSong = true),
    ImperialMarch("song_imperial_march", isSong = true),
    Megalovania("song_megalovania", isSong = true),
    Tetris("song_tetris", isSong = true),
    SuperMarioBros("song_mario", isSong = true),
    WeWillRockYou("song_we_will_rock_you", isSong = true),
    Sandstorm("song_sandstorm", isSong = true),
    Jaws("song_jaws", isSong = true);

    companion object {
        val default: VibrationPattern = TripleBuzz

        // Older builds stored fixed system-effect ids. Off is preserved by its stored id; every
        // non-silent legacy choice moves to the new default so existing users get it.
        private val LEGACY_STORAGE_IDS = listOf(
            "tick",
            "click",
            "heavy_click",
            "double_click",
            "long_pulse",
            "double_long_pulse",
        )
        private val STORAGE_PATTERNS: Map<String, VibrationPattern> =
            entries.associateBy { it.storageValue } + LEGACY_STORAGE_IDS.associateWith { default }

        fun fromStorage(value: String?): VibrationPattern = STORAGE_PATTERNS[value] ?: default
    }
}

data class VibrationSegment(val durationMs: Int, val amplitude: Int)

data class VibrationWaveform(val segments: List<VibrationSegment>) {
    val timingsMs: LongArray
        get() = LongArray(segments.size) { segments[it].durationMs.toLong() }

    val amplitudes: IntArray
        get() = IntArray(segments.size) { segments[it].amplitude }

    val durationMs: Int
        get() = segments.sumOf { it.durationMs }
}

/**
 * Vibration envelopes on a 40 ms timeline. Each slot holds an amplitude level from 0 (silent) to
 * [VIBRATION_MAX_LEVEL] (full strength). Custom patterns use [VIBRATION_CUSTOM_SLOT_COUNT] slots;
 * built-in presets, including song hooks, may use up to [VIBRATION_MAX_SLOT_COUNT].
 */
object VibrationPatterns {
    val SILENCE: List<Int> = List(VIBRATION_CUSTOM_SLOT_COUNT) { LEVEL_OFF }

    /** Three 80 ms buzzes separated by 80 ms gaps. */
    val TRIPLE_BUZZ: List<Int> = patternOf(
        LEVEL_FULL, LEVEL_FULL, LEVEL_OFF, LEVEL_OFF,
        LEVEL_FULL, LEVEL_FULL, LEVEL_OFF, LEVEL_OFF,
        LEVEL_FULL, LEVEL_FULL,
    )

    /** Two 120 ms buzzes separated by 120 ms. */
    val DOUBLE_PULSE: List<Int> = patternOf(
        LEVEL_FULL, LEVEL_FULL, LEVEL_FULL,
        LEVEL_OFF, LEVEL_OFF, LEVEL_OFF,
        LEVEL_FULL, LEVEL_FULL, LEVEL_FULL,
    )

    /** A short swell up to full strength and back down. */
    val RAMP: List<Int> = patternOf(
        LEVEL_LOW,
        LEVEL_MEDIUM,
        LEVEL_HIGH,
        LEVEL_FULL,
        LEVEL_FULL,
        LEVEL_HIGH,
        LEVEL_MEDIUM,
        LEVEL_LOW,
    )

    /** Morse SOS: three dots, three dashes, three dots at a 40 ms unit. */
    val SOS: List<Int> = patternOf(
        LEVEL_FULL, LEVEL_OFF, LEVEL_FULL, LEVEL_OFF, LEVEL_FULL,
        LEVEL_OFF, LEVEL_OFF, LEVEL_OFF,
        LEVEL_FULL, LEVEL_FULL, LEVEL_FULL, LEVEL_OFF,
        LEVEL_FULL, LEVEL_FULL, LEVEL_FULL, LEVEL_OFF,
        LEVEL_FULL, LEVEL_FULL, LEVEL_FULL,
        LEVEL_OFF, LEVEL_OFF, LEVEL_OFF,
        LEVEL_FULL, LEVEL_OFF, LEVEL_FULL, LEVEL_OFF, LEVEL_FULL,
    )

    val DEFAULT_CUSTOM_LEVELS: List<Int> = sanitizeCustom(TRIPLE_BUZZ)

    private fun patternOf(vararg levels: Int): List<Int> = levels.toList()

    fun basePatterns(): List<VibrationPattern> = VibrationPattern.entries.filterNot { it.isSong }

    fun songPatterns(): List<VibrationPattern> = VibrationPattern.entries.filter { it.isSong }

    fun levelsFor(
        pattern: VibrationPattern,
        customLevels: List<Int> = DEFAULT_CUSTOM_LEVELS,
    ): List<Int> = when (pattern) {
        VibrationPattern.Off -> SILENCE
        VibrationPattern.TripleBuzz -> TRIPLE_BUZZ
        VibrationPattern.DoublePulse -> DOUBLE_PULSE
        VibrationPattern.Ramp -> RAMP
        VibrationPattern.Sos -> SOS
        VibrationPattern.Custom -> sanitizeCustom(customLevels)
        VibrationPattern.SevenNationArmy,
        VibrationPattern.ImperialMarch,
        VibrationPattern.Megalovania,
        VibrationPattern.Tetris,
        VibrationPattern.SuperMarioBros,
        VibrationPattern.WeWillRockYou,
        VibrationPattern.Sandstorm,
        VibrationPattern.Jaws,
        -> SongEnvelopes.levelsFor(pattern)
    }

    fun sanitizeCustom(levels: List<Int>): List<Int> = List(VIBRATION_CUSTOM_SLOT_COUNT) { index ->
        (levels.getOrNull(index) ?: LEVEL_OFF).coerceIn(LEVEL_OFF, VIBRATION_MAX_LEVEL)
    }

    /** Time from the start of the envelope through the last active slot. */
    fun activeDurationMs(levels: List<Int>): Int {
        val lastActive = levels.indexOfLast { it > LEVEL_OFF }
        return if (lastActive < 0) 0 else (lastActive + 1) * VIBRATION_SLOT_DURATION_MS
    }

    fun isSilent(levels: List<Int>): Boolean = levels.none { it > LEVEL_OFF }

    fun encodeCustom(levels: List<Int>): String =
        sanitizeCustom(levels).joinToString(separator = "")

    fun decodeCustom(encoded: String?): List<Int>? = encoded
        ?.takeIf { value ->
            value.length == VIBRATION_CUSTOM_SLOT_COUNT && value.all { it in ENCODED_LEVEL_RANGE }
        }
        ?.map { it - ENCODED_LEVEL_RANGE.first }

    /**
     * Compresses adjacent slots of equal amplitude into one waveform segment and trims trailing
     * silence. Leading silence is kept as a zero-amplitude delay.
     */
    fun toWaveform(levels: List<Int>): VibrationWaveform? {
        val normalized = levels
            .take(VIBRATION_MAX_SLOT_COUNT)
            .map { it.coerceIn(LEVEL_OFF, VIBRATION_MAX_LEVEL) }
        val activeSlots = normalized.indexOfLast { it > LEVEL_OFF } + 1
        if (activeSlots == 0) return null

        val segments = mutableListOf<VibrationSegment>()
        for (index in 0 until activeSlots) {
            val amplitude = normalized[index] * MAX_HARDWARE_AMPLITUDE / VIBRATION_MAX_LEVEL
            val last = segments.lastOrNull()
            if (last != null && last.amplitude == amplitude) {
                segments[segments.lastIndex] = last.copy(
                    durationMs = last.durationMs + VIBRATION_SLOT_DURATION_MS,
                )
            } else {
                segments += VibrationSegment(VIBRATION_SLOT_DURATION_MS, amplitude)
            }
        }
        return VibrationWaveform(segments)
    }
}

/**
 * Song hooks transcribed as 40 ms slot notes (start slot, length in slots, amplitude level).
 * Attacks are quantized from MIDI timing data; the final note is kept short where the pattern
 * ends at the [VIBRATION_MAX_SLOT_COUNT] limit. Slot numbers stay literal so each rhythm can be
 * checked against its source.
 */
@Suppress("MagicNumber")
private object SongEnvelopes {
    private data class Note(val start: Int, val length: Int, val level: Int)

    private fun envelope(length: Int, vararg notes: Note): List<Int> {
        val slots = MutableList(length) { LEVEL_OFF }
        notes.forEach { note ->
            for (slot in note.start until minOf(note.start + note.length, length)) {
                slots[slot] = note.level
            }
        }
        return slots
    }

    // The White Stripes — E E G E D C B riff, 8 beats at 150 BPM.
    private val SEVEN_NATION_ARMY = envelope(
        80,
        Note(0, 14, LEVEL_HIGH), // E
        Note(15, 2, LEVEL_HIGH), // E
        Note(20, 2, LEVEL_FULL), // G
        Note(28, 2, LEVEL_HIGH), // E
        Note(35, 3, LEVEL_HIGH), // D
        Note(40, 17, LEVEL_HIGH), // C
        Note(60, 20, LEVEL_MEDIUM), // B
    )

    // Star Wars — G G G Eb Bb G Eb Bb G, with the short Bb pickups before each G.
    private val IMPERIAL_MARCH = envelope(
        64,
        Note(0, 8, LEVEL_HIGH), // G
        Note(10, 8, LEVEL_HIGH), // G
        Note(20, 8, LEVEL_HIGH), // G
        Note(30, 6, LEVEL_MEDIUM), // Eb
        Note(38, 1, LEVEL_FULL), // Bb pickup
        Note(40, 8, LEVEL_HIGH), // G
        Note(50, 6, LEVEL_MEDIUM), // Eb
        Note(58, 1, LEVEL_FULL), // Bb pickup
        Note(60, 4, LEVEL_FULL), // G
    )

    // Undertale — opening phrase: D D D A G# G F D F G.
    private val MEGALOVANIA = envelope(
        48,
        Note(0, 2, LEVEL_MEDIUM), // D4
        Note(3, 2, LEVEL_MEDIUM), // D4
        Note(6, 5, LEVEL_FULL), // D5
        Note(12, 8, LEVEL_FULL), // A4
        Note(21, 5, LEVEL_FULL), // G#4
        Note(27, 5, LEVEL_HIGH), // G4
        Note(33, 5, LEVEL_MEDIUM), // F4
        Note(39, 2, LEVEL_MEDIUM), // D4
        Note(42, 2, LEVEL_MEDIUM), // F4
        Note(45, 3, LEVEL_HIGH), // G4
    )

    // Korobeiniki — E B C D C B A A C E D C B (quarter = 8 slots, eighth = 4).
    private val TETRIS = envelope(
        71,
        Note(0, 7, LEVEL_FULL), // E5
        Note(8, 3, LEVEL_HIGH), // B4
        Note(12, 3, LEVEL_HIGH), // C5
        Note(16, 7, LEVEL_FULL), // D5
        Note(24, 3, LEVEL_HIGH), // C5
        Note(28, 3, LEVEL_HIGH), // B4
        Note(32, 7, LEVEL_MEDIUM), // A4
        Note(40, 3, LEVEL_MEDIUM), // A4
        Note(44, 3, LEVEL_HIGH), // C5
        Note(48, 7, LEVEL_FULL), // E5
        Note(56, 3, LEVEL_FULL), // D5
        Note(60, 3, LEVEL_HIGH), // C5
        Note(64, 7, LEVEL_HIGH), // B4
    )

    // Super Mario Bros. — opening E E E C E G, then C G E A B Bb A G.
    private val SUPER_MARIO_BROS = envelope(
        64,
        Note(0, 1, LEVEL_FULL), // E5
        Note(2, 3, LEVEL_FULL), // E5
        Note(6, 2, LEVEL_FULL), // E5
        Note(10, 1, LEVEL_HIGH), // C5
        Note(12, 2, LEVEL_FULL), // E5
        Note(16, 3, LEVEL_FULL), // G5
        Note(24, 4, LEVEL_FULL), // C5
        Note(30, 2, LEVEL_HIGH), // G4
        Note(36, 2, LEVEL_MEDIUM), // E4
        Note(42, 2, LEVEL_HIGH), // A4
        Note(46, 2, LEVEL_FULL), // B4
        Note(50, 1, LEVEL_FULL), // Bb4
        Note(52, 1, LEVEL_HIGH), // A4
        Note(56, 8, LEVEL_HIGH), // G4
    )

    // Queen — stomp, stomp, clap, twice (one cycle = 2 beats at 83.3 BPM).
    private val WE_WILL_ROCK_YOU = envelope(
        58,
        Note(0, 3, LEVEL_HIGH),
        Note(9, 3, LEVEL_HIGH),
        Note(18, 4, LEVEL_FULL),
        Note(36, 3, LEVEL_HIGH),
        Note(45, 3, LEVEL_HIGH),
        Note(54, 4, LEVEL_FULL),
    )

    // Darude — the five-attack 16th-note cell (x . x x . x x .) repeated three times.
    private val SANDSTORM = envelope(
        68,
        Note(0, 2, LEVEL_HIGH), Note(6, 2, LEVEL_FULL), Note(9, 2, LEVEL_HIGH),
        Note(15, 2, LEVEL_FULL), Note(18, 2, LEVEL_HIGH),
        Note(24, 2, LEVEL_HIGH), Note(30, 2, LEVEL_FULL), Note(33, 2, LEVEL_HIGH),
        Note(39, 2, LEVEL_FULL), Note(42, 2, LEVEL_HIGH),
        Note(48, 2, LEVEL_HIGH), Note(54, 2, LEVEL_FULL), Note(57, 2, LEVEL_HIGH),
        Note(63, 2, LEVEL_FULL), Note(66, 2, LEVEL_HIGH),
    )

    // John Williams — the alternating two-note theme, accelerating into the attack.
    private val JAWS = envelope(
        78,
        Note(0, 2, LEVEL_MEDIUM),
        Note(8, 2, LEVEL_FULL),
        Note(16, 2, LEVEL_MEDIUM),
        Note(24, 2, LEVEL_FULL),
        Note(31, 2, LEVEL_MEDIUM),
        Note(38, 2, LEVEL_FULL),
        Note(44, 2, LEVEL_MEDIUM),
        Note(50, 2, LEVEL_FULL),
        Note(55, 2, LEVEL_MEDIUM),
        Note(60, 2, LEVEL_FULL),
        Note(64, 2, LEVEL_MEDIUM),
        Note(67, 2, LEVEL_FULL),
        Note(70, 1, LEVEL_MEDIUM),
        Note(72, 1, LEVEL_FULL),
        Note(74, 1, LEVEL_MEDIUM),
        Note(76, 2, LEVEL_FULL),
    )

    fun levelsFor(pattern: VibrationPattern): List<Int> = when (pattern) {
        VibrationPattern.SevenNationArmy -> SEVEN_NATION_ARMY
        VibrationPattern.ImperialMarch -> IMPERIAL_MARCH
        VibrationPattern.Megalovania -> MEGALOVANIA
        VibrationPattern.Tetris -> TETRIS
        VibrationPattern.SuperMarioBros -> SUPER_MARIO_BROS
        VibrationPattern.WeWillRockYou -> WE_WILL_ROCK_YOU
        VibrationPattern.Sandstorm -> SANDSTORM
        VibrationPattern.Jaws -> JAWS
        else -> VibrationPatterns.SILENCE
    }
}

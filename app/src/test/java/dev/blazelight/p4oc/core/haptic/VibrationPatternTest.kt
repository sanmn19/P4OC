package dev.blazelight.p4oc.core.haptic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VibrationPatternTest {

    @Test
    fun `default pattern is three short buzzes`() {
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.default)

        val waveform = VibrationPatterns.toWaveform(VibrationPatterns.TRIPLE_BUZZ)!!
        assertEquals(
            listOf(
                VibrationSegment(durationMs = 80, amplitude = 255),
                VibrationSegment(durationMs = 80, amplitude = 0),
                VibrationSegment(durationMs = 80, amplitude = 255),
                VibrationSegment(durationMs = 80, amplitude = 0),
                VibrationSegment(durationMs = 80, amplitude = 255),
            ),
            waveform.segments,
        )
        assertEquals(400, waveform.durationMs)
        assertEquals(listOf(80L, 80L, 80L, 80L, 80L), waveform.timingsMs.toList())
        assertEquals(listOf(255, 0, 255, 0, 255), waveform.amplitudes.toList())
    }

    @Test
    fun `double pulse plays two strong buzzes`() {
        val waveform = VibrationPatterns.toWaveform(VibrationPatterns.DOUBLE_PULSE)!!

        assertEquals(
            listOf(
                VibrationSegment(durationMs = 120, amplitude = 255),
                VibrationSegment(durationMs = 120, amplitude = 0),
                VibrationSegment(durationMs = 120, amplitude = 255),
            ),
            waveform.segments,
        )
        assertEquals(360, waveform.durationMs)
    }

    @Test
    fun `ramp preserves stepped amplitude levels`() {
        val waveform = VibrationPatterns.toWaveform(VibrationPatterns.RAMP)!!

        assertEquals(
            listOf(
                VibrationSegment(durationMs = 40, amplitude = 63),
                VibrationSegment(durationMs = 40, amplitude = 127),
                VibrationSegment(durationMs = 40, amplitude = 191),
                VibrationSegment(durationMs = 80, amplitude = 255),
                VibrationSegment(durationMs = 40, amplitude = 191),
                VibrationSegment(durationMs = 40, amplitude = 127),
                VibrationSegment(durationMs = 40, amplitude = 63),
            ),
            waveform.segments,
        )
        assertEquals(320, waveform.durationMs)
    }

    @Test
    fun `sos fits the custom timeline`() {
        assertEquals(27, VibrationPatterns.SOS.indexOfLast { it > 0 } + 1)
        assertEquals(1080, VibrationPatterns.activeDurationMs(VibrationPatterns.SOS))
        assertEquals(1080, VibrationPatterns.toWaveform(VibrationPatterns.SOS)!!.durationMs)
    }

    @Test
    fun `song hooks have the expected duration and attack rhythm`() {
        val expectedAttacks = mapOf(
            VibrationPattern.SevenNationArmy to listOf(0, 15, 20, 28, 35, 40, 60),
            VibrationPattern.ImperialMarch to listOf(0, 10, 20, 30, 38, 40, 50, 58, 60),
            VibrationPattern.Megalovania to listOf(0, 3, 6, 12, 21, 27, 33, 39, 42, 45),
            VibrationPattern.Tetris to listOf(0, 8, 12, 16, 24, 28, 32, 40, 44, 48, 56, 60, 64),
            VibrationPattern.SuperMarioBros to listOf(0, 2, 6, 10, 12, 16, 24, 30, 36, 42, 46, 50, 52, 56),
            VibrationPattern.WeWillRockYou to listOf(0, 9, 18, 36, 45, 54),
            VibrationPattern.Sandstorm to listOf(
                0, 6, 9, 15, 18,
                24, 30, 33, 39, 42,
                48, 54, 57, 63, 66,
            ),
            VibrationPattern.Jaws to listOf(0, 8, 16, 24, 31, 38, 44, 50, 55, 60, 64, 67, 70, 72, 74, 76),
        )

        expectedAttacks.forEach { (pattern, expected) ->
            val levels = VibrationPatterns.levelsFor(pattern)

            assertTrue("$pattern should be a song", pattern.isSong)
            assertTrue("$pattern fits the preset timeline", levels.size <= VIBRATION_MAX_SLOT_COUNT)
            assertFalse("$pattern is not silent", VibrationPatterns.isSilent(levels))
            assertEquals("$pattern attack slots", expected, attackStarts(levels))
            assertEquals(
                "$pattern duration",
                (levels.indexOfLast { it > 0 } + 1) * VIBRATION_SLOT_DURATION_MS,
                VibrationPatterns.activeDurationMs(levels),
            )
        }
    }

    @Test
    fun `song presets cover the expected pop culture hooks`() {
        assertEquals(
            listOf(3200, 2560, 1920, 2840, 2560, 2320, 2720, 3120),
            VibrationPatterns.songPatterns().map {
                VibrationPatterns.activeDurationMs(VibrationPatterns.levelsFor(it))
            },
        )
        assertEquals(
            listOf(
                VibrationPattern.Off,
                VibrationPattern.TripleBuzz,
                VibrationPattern.DoublePulse,
                VibrationPattern.Ramp,
                VibrationPattern.Sos,
                VibrationPattern.Custom,
            ),
            VibrationPatterns.basePatterns(),
        )
    }

    @Test
    fun `imperial march waveform has the pickup notes before each long G`() {
        val waveform = VibrationPatterns.toWaveform(VibrationPatterns.levelsFor(VibrationPattern.ImperialMarch))!!

        assertEquals(2560, waveform.durationMs)
        assertEquals(
            listOf(
                320, 80, 320, 80, 320, 80,
                240, 80, 40, 40,
                320, 80, 240, 80, 40, 40,
                160,
            ),
            waveform.segments.map { it.durationMs },
        )
    }

    @Test
    fun `custom envelopes round trip through storage encoding`() {
        val levels = List(VIBRATION_CUSTOM_SLOT_COUNT) { index -> index % (VIBRATION_MAX_LEVEL + 1) }

        val encoded = VibrationPatterns.encodeCustom(levels)

        assertEquals(VIBRATION_CUSTOM_SLOT_COUNT, encoded.length)
        assertEquals(levels, VibrationPatterns.decodeCustom(encoded))
        assertEquals(levels, VibrationPatterns.levelsFor(VibrationPattern.Custom, levels))
        assertEquals(VIBRATION_CUSTOM_SLOT_COUNT, VibrationPatterns.DEFAULT_CUSTOM_LEVELS.size)
    }

    @Test
    fun `decode rejects missing, wrong length, and out of range values`() {
        assertNull(VibrationPatterns.decodeCustom(null))
        assertNull(VibrationPatterns.decodeCustom(""))
        assertNull(VibrationPatterns.decodeCustom("4".repeat(VIBRATION_CUSTOM_SLOT_COUNT - 1)))
        assertNull(VibrationPatterns.decodeCustom("4".repeat(VIBRATION_CUSTOM_SLOT_COUNT + 1)))
        assertNull(VibrationPatterns.decodeCustom("5" + "0".repeat(VIBRATION_CUSTOM_SLOT_COUNT - 1)))
        assertNull(VibrationPatterns.decodeCustom("x" + "0".repeat(VIBRATION_CUSTOM_SLOT_COUNT - 1)))
    }

    @Test
    fun `sanitize pads, truncates, and clamps custom levels`() {
        val sanitized = VibrationPatterns.sanitizeCustom(listOf(-2, 9, 2))

        assertEquals(VIBRATION_CUSTOM_SLOT_COUNT, sanitized.size)
        assertEquals(listOf(0, 4, 2), sanitized.take(3))
        assertTrue(sanitized.drop(3).all { it == 0 })
    }

    @Test
    fun `waveform trims trailing silence but keeps a leading delay`() {
        val levels = listOf(0, 2, 2, 3, 0, 0) + List(VIBRATION_CUSTOM_SLOT_COUNT - 6) { 0 }

        val waveform = VibrationPatterns.toWaveform(levels)!!

        assertEquals(
            listOf(
                VibrationSegment(durationMs = 40, amplitude = 0),
                VibrationSegment(durationMs = 80, amplitude = 127),
                VibrationSegment(durationMs = 40, amplitude = 191),
            ),
            waveform.segments,
        )
        assertEquals(160, waveform.durationMs)
        assertEquals(160, VibrationPatterns.activeDurationMs(levels))
    }

    @Test
    fun `silent envelope produces no waveform`() {
        assertNull(VibrationPatterns.toWaveform(VibrationPatterns.SILENCE))
        assertNull(VibrationPatterns.toWaveform(VibrationPatterns.levelsFor(VibrationPattern.Off)))
        assertTrue(VibrationPatterns.isSilent(VibrationPatterns.SILENCE))
        assertEquals(0, VibrationPatterns.activeDurationMs(VibrationPatterns.SILENCE))
        assertFalse(VibrationPatterns.isSilent(VibrationPatterns.DEFAULT_CUSTOM_LEVELS))
    }

    @Test
    fun `legacy stored pattern ids migrate to the new presets`() {
        assertEquals(VibrationPattern.Off, VibrationPattern.fromStorage("none"))
        assertEquals(VibrationPattern.Custom, VibrationPattern.fromStorage("custom"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("triple_buzz"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("tick"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("click"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("heavy_click"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("double_click"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("long_pulse"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("double_long_pulse"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage("unexpected"))
        assertEquals(VibrationPattern.TripleBuzz, VibrationPattern.fromStorage(null))
    }

    @Test
    fun `every preset survives storage round trip`() {
        VibrationPattern.entries.forEach { pattern ->
            assertEquals(pattern, VibrationPattern.fromStorage(pattern.storageValue))
        }
    }

    private fun attackStarts(levels: List<Int>): List<Int> = levels.indices.filter { index ->
        levels[index] > 0 && (index == 0 || levels[index - 1] == 0)
    }
}

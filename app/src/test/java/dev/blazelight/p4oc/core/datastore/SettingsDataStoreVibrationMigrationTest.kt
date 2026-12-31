package dev.blazelight.p4oc.core.datastore

import dev.blazelight.p4oc.core.haptic.VibrationPattern
import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsDataStoreVibrationMigrationTest {

    @Test
    fun `fresh install defaults to triple buzz`() {
        assertEquals(
            VibrationPattern.TripleBuzz,
            resolveVibrationPattern(storedPattern = null, legacyVibrateOnCompletion = null),
        )
    }

    @Test
    fun `legacy enabled switch moves to triple buzz`() {
        assertEquals(
            VibrationPattern.TripleBuzz,
            resolveVibrationPattern(storedPattern = null, legacyVibrateOnCompletion = true),
        )
    }

    @Test
    fun `legacy disabled switch stays off`() {
        assertEquals(
            VibrationPattern.Off,
            resolveVibrationPattern(storedPattern = null, legacyVibrateOnCompletion = false),
        )
    }

    @Test
    fun `stored pattern wins over legacy switch`() {
        assertEquals(
            VibrationPattern.Custom,
            resolveVibrationPattern(storedPattern = "custom", legacyVibrateOnCompletion = false),
        )
        assertEquals(
            VibrationPattern.Off,
            resolveVibrationPattern(storedPattern = "none", legacyVibrateOnCompletion = true),
        )
    }

    @Test
    fun `stored legacy effect ids move to triple buzz`() {
        assertEquals(
            VibrationPattern.TripleBuzz,
            resolveVibrationPattern(storedPattern = "tick", legacyVibrateOnCompletion = false),
        )
    }
}

package dev.blazelight.p4oc.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.core.haptic.VibrationPattern
import dev.blazelight.p4oc.core.haptic.VibrationPatterns
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.PocketCodeTheme
import dev.blazelight.p4oc.ui.theme.Spacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VibrationPatternDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun selectingPresetUpdatesSummaryPreviewsAndConfirms() {
        val previews = mutableListOf<Pair<VibrationPattern, List<Int>>>()
        var confirmed: Pair<VibrationPattern, List<Int>>? = null
        setDialog(
            currentPattern = VibrationPattern.TripleBuzz,
            onPreview = { pattern, levels -> previews += pattern to levels },
            onConfirm = { pattern, levels -> confirmed = pattern to levels },
        )

        composeRule.onNodeWithTag("vibration_pattern_summary")
            .assertTextEquals("Triple buzz · 400 ms")

        composeRule.onNodeWithTag("vibration_pattern_double_pulse").performClick()
        composeRule.onNodeWithTag("vibration_pattern_summary")
            .assertTextEquals("Double pulse · 360 ms")
        composeRule.onNodeWithTag("vibration_pattern_preview").performClick()

        composeRule.runOnIdle {
            assertEquals(
                listOf(
                    VibrationPattern.DoublePulse to VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                    VibrationPattern.DoublePulse to VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                ),
                previews,
            )
        }

        composeRule.onNodeWithTag("vibration_pattern_done").performClick()
        composeRule.runOnIdle {
            assertEquals(
                VibrationPattern.DoublePulse to VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                confirmed,
            )
        }
    }

    @Test
    fun songPresetCanBeSelectedFromScrolledListAndConfirms() {
        val previews = mutableListOf<Pair<VibrationPattern, List<Int>>>()
        var confirmed: Pair<VibrationPattern, List<Int>>? = null
        setDialog(
            currentPattern = VibrationPattern.TripleBuzz,
            onPreview = { pattern, levels -> previews += pattern to levels },
            onConfirm = { pattern, levels -> confirmed = pattern to levels },
        )

        composeRule.onNodeWithTag("vibration_pattern_song_seven_nation_army")
            .performScrollTo()
            .performClick()
        composeRule.onNodeWithTag("vibration_pattern_summary")
            .assertTextEquals("Seven Nation Army · 3200 ms")
        composeRule.onNodeWithTag("vibration_pattern_preview").performClick()

        composeRule.runOnIdle {
            assertEquals(
                listOf(
                    VibrationPattern.SevenNationArmy to VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                    VibrationPattern.SevenNationArmy to VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                ),
                previews,
            )
        }

        composeRule.onNodeWithTag("vibration_pattern_done").performClick()
        composeRule.runOnIdle {
            assertEquals(VibrationPattern.SevenNationArmy, confirmed?.first)
        }
    }

    @Test
    fun selectingOffDisablesPreviewAndConfirmsOff() {
        var confirmed: Pair<VibrationPattern, List<Int>>? = null
        setDialog(
            currentPattern = VibrationPattern.TripleBuzz,
            onConfirm = { pattern, levels -> confirmed = pattern to levels },
        )

        composeRule.onNodeWithTag("vibration_pattern_none").performClick()
        composeRule.onNodeWithTag("vibration_pattern_summary").assertTextEquals("Off")
        composeRule.onNodeWithTag("vibration_pattern_preview").assertIsNotEnabled()

        composeRule.onNodeWithTag("vibration_pattern_done").performClick()
        composeRule.runOnIdle {
            assertEquals(VibrationPattern.Off, confirmed?.first)
        }
    }

    @Test
    fun customChipOpensEditorSeededFromPresetAndSavingSelectsCustom() {
        var confirmed: Pair<VibrationPattern, List<Int>>? = null
        setDialog(
            currentPattern = VibrationPattern.TripleBuzz,
            onConfirm = { pattern, levels -> confirmed = pattern to levels },
        )

        composeRule.onNodeWithTag("vibration_pattern_custom").performClick()
        composeRule.onNodeWithTag("vibration_editor_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("vibration_editor_duration").assertTextEquals("400 ms")
        composeRule.onNodeWithTag("vibration_editor_save").performClick()

        composeRule.onNodeWithTag("vibration_editor_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("vibration_pattern_summary")
            .assertTextEquals("Custom · 400 ms")
        composeRule.onNodeWithTag("vibration_pattern_done").performClick()
        composeRule.runOnIdle {
            assertEquals(
                VibrationPattern.Custom to VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                confirmed,
            )
        }
    }

    @Test
    fun customEditorPaintsAnAmplitudeEnvelopeAndSavesIt() {
        val previews = mutableListOf<Pair<VibrationPattern, List<Int>>>()
        var saved: List<Int>? = null
        setEditor(
            onPreview = { pattern, levels -> previews += pattern to levels },
            onSave = { saved = it },
        )

        composeRule.onNodeWithTag("vibration_editor_clear").performClick()
        composeRule.onNodeWithTag("vibration_editor_empty").assertExists()
        composeRule.onNodeWithTag("vibration_editor_save").assertIsNotEnabled()
        composeRule.onNodeWithTag("vibration_editor_preview").assertIsNotEnabled()

        composeRule.onNodeWithTag("vibration_editor_graph").performTouchInput {
            swipe(
                start = Offset(width * 0.05f, height * 0.1f),
                end = Offset(width * 0.25f, height * 0.1f),
                durationMillis = 300,
            )
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("vibration_editor_empty").assertDoesNotExist()
        composeRule.onNodeWithTag("vibration_editor_save").assertIsEnabled()
        composeRule.onNodeWithTag("vibration_editor_preview").assertIsEnabled()
        composeRule.onNodeWithTag("vibration_editor_duration").assertTextEquals("320 ms")
        composeRule.onNodeWithTag("vibration_editor_preview").performClick()
        composeRule.runOnIdle {
            val (pattern, levels) = previews.last()
            assertEquals(VibrationPattern.Custom, pattern)
            assertEquals(listOf(0, 4, 4, 4, 4, 4, 4, 4, 0, 0), levels.take(10))
        }

        composeRule.onNodeWithTag("vibration_editor_save").performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(0, 4, 4, 4, 4, 4, 4, 4, 0, 0), saved?.take(10))
            assertTrue(saved?.any { it > 0 } == true)
        }
    }

    @Test
    fun cancellingCustomEditorLeavesThePresetSelectionAlone() {
        var confirmed: Pair<VibrationPattern, List<Int>>? = null
        setDialog(
            currentPattern = VibrationPattern.TripleBuzz,
            onConfirm = { pattern, levels -> confirmed = pattern to levels },
        )

        composeRule.onNodeWithTag("vibration_pattern_custom").performClick()
        composeRule.onNodeWithTag("vibration_editor_cancel").performClick()
        composeRule.onNodeWithTag("vibration_editor_dialog").assertDoesNotExist()
        composeRule.onNodeWithTag("vibration_pattern_summary")
            .assertTextEquals("Triple buzz · 400 ms")

        composeRule.onNodeWithTag("vibration_pattern_done").performClick()
        composeRule.runOnIdle {
            assertEquals(
                VibrationPattern.TripleBuzz to VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                confirmed,
            )
        }
    }

    private fun setDialog(
        currentPattern: VibrationPattern,
        onPreview: (VibrationPattern, List<Int>) -> Unit = { _, _ -> },
        onConfirm: (VibrationPattern, List<Int>) -> Unit = { _, _ -> },
    ) {
        composeRule.setContent {
            PocketCodeTheme {
                VibrationPatternDialog(
                    currentPattern = currentPattern,
                    currentCustomLevels = VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                    onPreview = onPreview,
                    onConfirm = onConfirm,
                    onDismiss = {},
                )
            }
        }
    }

    private fun setEditor(
        onPreview: (VibrationPattern, List<Int>) -> Unit,
        onSave: (List<Int>) -> Unit,
    ) {
        composeRule.setContent {
            PocketCodeTheme {
                Surface(color = LocalOpenCodeTheme.current.background) {
                    VibrationEditorContent(
                        initialLevels = VibrationPatterns.DEFAULT_CUSTOM_LEVELS,
                        onPreview = onPreview,
                        onSave = onSave,
                        onDismiss = {},
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(Spacing.md),
                    )
                }
            }
        }
    }
}

package dev.blazelight.p4oc.ui.screens.chat

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.blazelight.p4oc.core.voice.VoiceModeController
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The banner must say "Recording…" once the wake word is heard (red state), and listen otherwise. */
@RunWith(AndroidJUnit4::class)
class VoiceModeHeaderTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun listeningStateShowsWakeWordPrompt() {
        composeRule.setContent {
            dev.blazelight.p4oc.ui.theme.PocketCodeTheme {
                VoiceModeHeader(
                    state = VoiceModeController.State(
                        active = true,
                        phase = VoiceModeController.Phase.Listening,
                    ),
                    chatTitle = "Link tap test",
                    onStop = {},
                )
            }
        }

        composeRule.onNodeWithText("Listening — say “opencode …”").assertExists()
    }

    @Test
    fun capturingStateSaysRecording() {
        composeRule.setContent {
            dev.blazelight.p4oc.ui.theme.PocketCodeTheme {
                VoiceModeHeader(
                    state = VoiceModeController.State(
                        active = true,
                        phase = VoiceModeController.Phase.Capturing,
                    ),
                    chatTitle = "Link tap test",
                    onStop = {},
                )
            }
        }

        composeRule.onNodeWithText("Recording…").assertExists()
    }
}

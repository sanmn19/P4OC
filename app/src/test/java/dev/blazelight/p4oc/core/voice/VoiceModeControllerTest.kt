package dev.blazelight.p4oc.core.voice

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceModeControllerTest {

    private class FakeStt : VoiceController {
        override val state = MutableStateFlow(VoiceInputState(VoicePhase.Listening))
        var utterance: ((String, FloatArray) -> Unit)? = null
        var listening = false

        override fun start(onText: (String) -> Unit, onUtterance: (String, FloatArray) -> Unit) {
            listening = true
            utterance = onUtterance
        }

        override fun stop(onText: (String) -> Unit) { listening = false }
        override fun stopAndSend(onText: (String) -> Unit) { listening = false }
        override fun cancel() { listening = false }
        override fun release() { listening = false }
    }

    private class FakeTts : TtsSpeaker {
        override val speaking = MutableStateFlow(false)
        val spoken = mutableListOf<String>()
        override fun speak(text: String) { spoken += text }
        override fun stop() = Unit
    }

    private class RecordingActions : VoiceModeController.Actions {
        val side = mutableListOf<String>()
        val main = mutableListOf<String>()
        var resets = 0

        override suspend fun prepareSideChat() = true
        override suspend fun askSideChat(prompt: String): String {
            side += prompt
            return "Side reply about $prompt. Second sentence."
        }

        override suspend fun askMainChat(prompt: String): String {
            main += prompt
            return "Main reply."
        }

        override suspend fun resetSideChat() {
            resets++
        }

        var plan: Boolean? = null
        var model: String? = null
        var effort: String? = null

        override suspend fun setPlanMode(plan: Boolean): String? {
            this.plan = plan
            return if (plan) "Plan mode." else "Build mode."
        }

        override suspend fun setModel(query: String): String? {
            model = query
            return "Using $query."
        }

        override suspend fun setEffort(level: String?): String? {
            effort = level
            return "Reasoning effort ${level ?: "off"}."
        }
    }

    /** The controller prefixes dictated text with a voice-mode marker for the agent. */
    private fun dictated(text: String): String = text.substringAfter("]\n\n")

    @Test
    fun `wake word routes to the side chat and speaks a summary`() = runTest {
        val stt = FakeStt()
        val tts = FakeTts()
        val actions = RecordingActions()
        val controller = VoiceModeController(this, stt, tts, actions)

        controller.start()
        advanceUntilIdle()

        stt.utterance!!.invoke("opencode what is the build status", FloatArray(16000))
        advanceUntilIdle()

        assertEquals("what is the build status", dictated(actions.side.single()))
        assertTrue(actions.main.isEmpty())
        assertEquals(1, tts.spoken.size)
        assertTrue(tts.spoken.single().startsWith("Side reply about"))
        controller.stop()
    }

    @Test
    fun `main thread prefix goes to the open chat`() = runTest {
        val stt = FakeStt()
        val actions = RecordingActions()
        val controller = VoiceModeController(this, stt, FakeTts(), actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode main thread add a test", FloatArray(16000))
        advanceUntilIdle()

        assertEquals("add a test", dictated(actions.main.single()))
        assertTrue(actions.side.isEmpty())
        controller.stop()
    }

    @Test
    fun `clear resets the side chat`() = runTest {
        val stt = FakeStt()
        val actions = RecordingActions()
        val controller = VoiceModeController(this, stt, FakeTts(), actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode clear", FloatArray(16000))
        advanceUntilIdle()

        assertEquals(1, actions.resets)
        assertTrue(actions.side.isEmpty())
        controller.stop()
    }

    @Test
    fun `speech without the wake word is not sent anywhere`() = runTest {
        val stt = FakeStt()
        val actions = RecordingActions()
        val controller = VoiceModeController(this, stt, FakeTts(), actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("just thinking out loud", FloatArray(16000))
        advanceUntilIdle()

        assertTrue(actions.side.isEmpty())
        assertTrue(actions.main.isEmpty())
        controller.stop()
    }

    @Test
    fun `wake word alone is followed by the next utterance`() = runTest {
        val stt = FakeStt()
        val actions = RecordingActions()
        val controller = VoiceModeController(this, stt, FakeTts(), actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("and then opencode", FloatArray(16000))
        advanceUntilIdle()
        stt.utterance!!.invoke("what is the build status", FloatArray(16000))
        advanceUntilIdle()

        assertEquals("what is the build status", dictated(actions.side.single()))
        controller.stop()
    }

    @Test
    fun `phase turns capturing between wake word and send`() = runTest {
        val stt = FakeStt()
        val controller = VoiceModeController(this, stt, FakeTts(), RecordingActions())

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode", FloatArray(16000))
        advanceUntilIdle()

        assertEquals(VoiceModeController.Phase.Capturing, controller.state.value.phase)
        controller.stop()
    }

    @Test
    fun `a different speaker is dropped before dispatch`() = runTest {
        val stt = FakeStt()
        val tts = FakeTts()
        val actions = RecordingActions()
        val controller = VoiceModeController(
            this,
            stt,
            tts,
            actions,
            speakerGate = VoiceModeController.SpeakerGateCheck { false },
        )

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode what is the build status", FloatArray(16_000))
        advanceUntilIdle()

        assertTrue(actions.side.isEmpty())
        assertTrue(tts.spoken.isEmpty())
        assertEquals("ignored another speaker", controller.state.value.lastHeard)
        controller.stop()
    }

    @Test
    fun `the enrolled speaker is dispatched`() = runTest {
        val stt = FakeStt()
        val actions = RecordingActions()
        val controller = VoiceModeController(
            this,
            stt,
            FakeTts(),
            actions,
            speakerGate = VoiceModeController.SpeakerGateCheck { true },
        )

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode what is the build status", FloatArray(16_000))
        advanceUntilIdle()

        assertEquals("what is the build status", dictated(actions.side.single()))
        controller.stop()
    }

    @Test
    fun `reset speaks a confirmation`() = runTest {
        val stt = FakeStt()
        val tts = FakeTts()
        val controller = VoiceModeController(this, stt, tts, RecordingActions())

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode clear", FloatArray(16_000))
        advanceUntilIdle()

        assertEquals(listOf("Side conversation cleared."), tts.spoken)
        controller.stop()
    }

    @Test
    fun `stop turns voice mode off`() = runTest {
        val stt = FakeStt()
        val controller = VoiceModeController(this, stt, FakeTts(), RecordingActions())

        controller.start()
        advanceUntilIdle()
        controller.stop()

        assertTrue(!controller.state.value.active)
        assertEquals(VoiceModeController.Phase.Off, controller.state.value.phase)
        assertTrue(!stt.listening)
    }

    @Test
    fun `listening resumes after a reply`() = runTest {
        val stt = FakeStt()
        val controller = VoiceModeController(this, stt, FakeTts(), RecordingActions())

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode status", FloatArray(16000))
        advanceUntilIdle()

        assertTrue(stt.listening)
        controller.stop()
    }

    @Test
    fun `build and plan mode commands switch the agent`() = runTest {
        val stt = FakeStt()
        val actions = RecordingActions()
        val controller = VoiceModeController(this, stt, FakeTts(), actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode plan mode", FloatArray(16000))
        advanceUntilIdle()
        assertEquals(true, actions.plan)

        stt.utterance!!.invoke("opencode build mode", FloatArray(16000))
        advanceUntilIdle()
        assertEquals(false, actions.plan)
        controller.stop()
    }

    @Test
    fun `model and effort commands reach the chat actions`() = runTest {
        val stt = FakeStt()
        val actions = RecordingActions()
        val controller = VoiceModeController(this, stt, FakeTts(), actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode change model sonnet", FloatArray(16000))
        advanceUntilIdle()
        assertEquals("sonnet", actions.model)

        stt.utterance!!.invoke("opencode effort high", FloatArray(16000))
        advanceUntilIdle()
        assertEquals("high", actions.effort)

        stt.utterance!!.invoke("opencode effort off", FloatArray(16000))
        advanceUntilIdle()
        assertEquals(null, actions.effort)
        controller.stop()
    }
}

package dev.blazelight.p4oc.core.voice

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlobalVoiceControllerTest {
    private class FakeStt : VoiceController {
        override val state = MutableStateFlow(VoiceInputState())
        var utterance: ((String) -> Unit)? = null
        var text: ((String) -> Unit)? = null
        var listening = false
        override fun start(onText: (String) -> Unit, onUtterance: (text: String, samples: FloatArray) -> Unit) {
            listening = true
            text = onText
            utterance = { onUtterance(it, FloatArray(16000)) }
        }
        override fun stop(onText: (String) -> Unit) { listening = false }
        override fun stopAndSend(onText: (String) -> Unit) { listening = false }
        override fun cancel() { listening = false }
        override fun release() = Unit
    }

    private class FakeTts : TtsSpeaker {
        override val speaking = MutableStateFlow(false)
        val spoken = mutableListOf<String>()
        override fun speak(text: String) { spoken += text }
        override fun stop() = Unit
    }

    private class FakeActions : GlobalVoiceController.Actions {
        val choices = listOf(
            GlobalVoiceController.ChatChoice("ses_1", "Voice parser", "P4OC"),
            GlobalVoiceController.ChatChoice("ses_2", "Notification work", "P4OC"),
        )
        val finds = mutableListOf<String>()
        val opened = mutableListOf<String>()
        val forked = mutableListOf<String>()

        override suspend fun findChats(query: String): List<GlobalVoiceController.ChatChoice> {
            finds += query
            return choices
        }

        override suspend fun openChat(choice: GlobalVoiceController.ChatChoice): Boolean {
            opened += choice.sessionId
            return true
        }

        override suspend fun forkChat(choice: GlobalVoiceController.ChatChoice): Boolean {
            forked += choice.sessionId
            return true
        }
    }

    @Test
    fun `find then open asks for confirmation and opens on yes`() = runTest {
        val stt = FakeStt()
        val tts = FakeTts()
        val actions = FakeActions()
        val controller = GlobalVoiceController(this, stt, tts, VoiceCue.None, actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode find chats parser")
        advanceUntilIdle()
        assertEquals(listOf("parser"), actions.finds)
        assertTrue(tts.spoken.single().contains("Voice parser"))

        stt.utterance!!.invoke("opencode open one")
        advanceUntilIdle()
        assertEquals(GlobalVoiceController.Phase.Confirming, controller.state.value.phase)
        assertTrue(tts.spoken.last().contains("Open Voice parser"))

        stt.utterance!!.invoke("yes")
        advanceUntilIdle()
        assertEquals(listOf("ses_1"), actions.opened)
        assertFalse(controller.state.value.active)
    }

    @Test
    fun `cancel does not open the chat`() = runTest {
        val stt = FakeStt()
        val actions = FakeActions()
        val controller = GlobalVoiceController(this, stt, FakeTts(), VoiceCue.None, actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode find chats parser")
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode open 1")
        advanceUntilIdle()
        stt.utterance!!.invoke("cancel")
        advanceUntilIdle()

        assertTrue(actions.opened.isEmpty())
        assertEquals(GlobalVoiceController.Phase.Listening, controller.state.value.phase)
        controller.stop()
    }

    @Test
    fun `fork confirms then forks the last match`() = runTest {
        val stt = FakeStt()
        val actions = FakeActions()
        val controller = GlobalVoiceController(this, stt, FakeTts(), VoiceCue.None, actions)

        controller.start()
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode find chats parser")
        advanceUntilIdle()
        stt.utterance!!.invoke("opencode fork 1")
        advanceUntilIdle()
        assertTrue(controller.state.value.question!!.contains("Fork Voice parser"))

        stt.utterance!!.invoke("confirm")
        advanceUntilIdle()
        assertEquals(listOf("ses_1"), actions.forked)
        controller.stop()
    }

    @Test
    fun `tapping a result opens it without another confirmation`() = runTest {
        val stt = FakeStt()
        val actions = FakeActions()
        val controller = GlobalVoiceController(this, stt, FakeTts(), VoiceCue.None, actions)

        controller.start()
        advanceUntilIdle()
        val choice = GlobalVoiceController.ChatChoice("ses_2", "Notification work", "P4OC")
        controller.pick(choice)
        advanceUntilIdle()

        assertEquals(listOf("ses_2"), actions.opened)
        assertFalse(controller.state.value.active)
    }

    @Test
    fun `wake partial turns red and cues exactly once`() = runTest {
        val stt = FakeStt()
        val actions = FakeActions()
        val cue = object : VoiceCue {
            var captured = 0
            override fun captured() { captured++ }
            override fun sent() = Unit
            override fun dismissed() = Unit
        }
        val controller = GlobalVoiceController(this, stt, FakeTts(), cue, actions)

        controller.start()
        advanceUntilIdle()
        stt.text!!.invoke("opencode")
        advanceUntilIdle()
        assertEquals(GlobalVoiceController.Phase.Capturing, controller.state.value.phase)
        assertEquals(1, cue.captured)

        stt.text!!.invoke("opencode find chats")
        advanceUntilIdle()
        assertEquals(1, cue.captured)
        controller.stop()
    }
}

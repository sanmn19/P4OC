package dev.blazelight.p4oc.data.sidechat

import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.datastore.sideChatStateKey
import dev.blazelight.p4oc.core.datastore.updatedHiddenSideChats
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SideChatStateTest {
    private val persisted = MutableStateFlow<Set<String>>(emptySet())
    private val store = mockk<SettingsDataStore>(relaxed = true) {
        every { hiddenSideChats } returns persisted
        coEvery { setSideChatHidden(any(), any(), any()) } answers {
            val key = sideChatStateKey(firstArg(), secondArg())
            persisted.value = updatedHiddenSideChats(persisted.value, key, thirdArg())
        }
    }

    private val endpoint = "https://a"

    private fun TestScope.newState(): SideChatState =
        SideChatState(store, CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)))

    @Test
    fun `hide updates hidden immediately and persists`() = runTest {
        val state = newState()

        state.hide(endpoint, "side-1")

        assertTrue(state.isHidden(endpoint, "side-1"))
        assertEquals(setOf(sideChatStateKey(endpoint, "side-1")), state.hidden.value)
        advanceUntilIdle()
        coVerify(exactly = 1) { store.setSideChatHidden(endpoint, "side-1", true) }
        assertTrue(state.isHidden(endpoint, "side-1"))
    }

    @Test
    fun `open clears hidden immediately and persists`() = runTest {
        val state = newState()
        state.hide(endpoint, "side-1")
        advanceUntilIdle()

        state.open(endpoint, "side-1")

        assertFalse(state.isHidden(endpoint, "side-1"))
        assertTrue(state.hidden.value.isEmpty())
        advanceUntilIdle()
        coVerify(exactly = 1) { store.setSideChatHidden(endpoint, "side-1", false) }
        assertFalse(state.isHidden(endpoint, "side-1"))
    }

    @Test
    fun `persisted hidden state is collected on init`() = runTest {
        persisted.value = setOf(sideChatStateKey(endpoint, "side-1"))

        val state = newState()
        advanceUntilIdle()

        assertTrue(state.isHidden(endpoint, "side-1"))
        assertFalse(state.isHidden("https://b", "side-1"))
    }

    @Test
    fun `register maps side chat to main session per endpoint`() = runTest {
        val state = newState()

        assertFalse(state.isSideChat(endpoint, "side-1"))
        assertNull(state.mainIdFor(endpoint, "side-1"))

        state.register(endpoint, "side-1", "main-1")

        assertTrue(state.isSideChat(endpoint, "side-1"))
        assertEquals("main-1", state.mainIdFor(endpoint, "side-1"))
        assertFalse(state.isSideChat("https://b", "side-1"))
        assertNull(state.mainIdFor("https://b", "side-1"))
    }

    @Test
    fun `active side chat is tracked per endpoint and main session`() = runTest {
        val state = newState()

        assertNull(state.activeFor(endpoint, "main-1"))

        state.markActive(endpoint, "main-1", "side-1")
        assertEquals("side-1", state.activeFor(endpoint, "main-1"))
        assertNull(state.activeFor("https://b", "main-1"))

        state.markActive(endpoint, "main-1", "side-2")
        assertEquals("side-2", state.activeFor(endpoint, "main-1"))
    }

    @Test
    fun `pending quote is consumed once per side chat and endpoint`() = runTest {
        val state = newState()

        state.putPendingQuote(endpoint, "side-1", "quoted text")

        assertEquals("quoted text", state.consumePendingQuote(endpoint, "side-1"))
        assertNull(state.consumePendingQuote(endpoint, "side-1"))
        assertNull(state.consumePendingQuote("https://b", "side-1"))
    }
}

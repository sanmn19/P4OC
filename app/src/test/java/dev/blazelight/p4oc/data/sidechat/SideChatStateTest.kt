package dev.blazelight.p4oc.data.sidechat

import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.datastore.sideChatStateKey
import dev.blazelight.p4oc.core.datastore.updatedHiddenSideChats
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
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
import java.io.IOException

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
    fun `optimistic hide survives stale persisted emissions until write is confirmed`() = runTest {
        val key = sideChatStateKey(endpoint, "side-1")
        val otherKey = sideChatStateKey(endpoint, "side-2")
        val releaseWrite = CompletableDeferred<Unit>()
        coEvery { store.setSideChatHidden(endpoint, "side-1", true) } coAnswers {
            releaseWrite.await()
            persisted.value = updatedHiddenSideChats(persisted.value, key, true)
        }

        val state = newState()
        state.hide(endpoint, "side-1")
        assertTrue(state.isHidden(endpoint, "side-1"))

        // Stale persisted emission that predates the optimistic hide must not clear it.
        persisted.value = setOf(otherKey)
        advanceUntilIdle()
        assertTrue(state.isHidden(endpoint, "side-1"))
        assertTrue(state.isHidden(endpoint, "side-2"))

        // An older empty emission also leaves the pending hide intact.
        persisted.value = emptySet()
        advanceUntilIdle()
        assertTrue(state.isHidden(endpoint, "side-1"))
        assertFalse(state.isHidden(endpoint, "side-2"))

        releaseWrite.complete(Unit)
        advanceUntilIdle()
        coVerify(exactly = 1) { store.setSideChatHidden(endpoint, "side-1", true) }
        assertTrue(state.isHidden(endpoint, "side-1"))

        // Once confirmed, later persisted state is authoritative again.
        persisted.value = emptySet()
        advanceUntilIdle()
        assertFalse(state.isHidden(endpoint, "side-1"))
    }

    @Test
    fun `optimistic open survives stale persisted emission containing the key until confirmed`() = runTest {
        val key = sideChatStateKey(endpoint, "side-1")
        val otherKey = sideChatStateKey(endpoint, "side-2")
        persisted.value = setOf(key)
        val releaseWrite = CompletableDeferred<Unit>()
        coEvery { store.setSideChatHidden(endpoint, "side-1", false) } coAnswers {
            releaseWrite.await()
            persisted.value = updatedHiddenSideChats(persisted.value, key, false)
        }

        val state = newState()
        advanceUntilIdle()
        assertTrue(state.isHidden(endpoint, "side-1"))

        state.open(endpoint, "side-1")
        assertFalse(state.isHidden(endpoint, "side-1"))

        // A stale emission still containing the key must not undo the optimistic open.
        persisted.value = setOf(key, otherKey)
        advanceUntilIdle()
        assertFalse(state.isHidden(endpoint, "side-1"))
        assertTrue(state.isHidden(endpoint, "side-2"))

        releaseWrite.complete(Unit)
        advanceUntilIdle()
        coVerify(exactly = 1) { store.setSideChatHidden(endpoint, "side-1", false) }
        assertFalse(state.isHidden(endpoint, "side-1"))
        assertTrue(state.isHidden(endpoint, "side-2"))
    }

    @Test
    fun `failed write drops pending state and does not kill the persistence consumer`() = runTest {
        val goodKey = sideChatStateKey(endpoint, "side-good")
        coEvery { store.setSideChatHidden(endpoint, "side-bad", true) } throws IOException("disk full")
        coEvery { store.setSideChatHidden(endpoint, "side-good", true) } coAnswers {
            persisted.value = updatedHiddenSideChats(persisted.value, goodKey, true)
        }

        val state = newState()
        state.hide(endpoint, "side-bad")
        advanceUntilIdle()
        assertFalse(state.isHidden(endpoint, "side-bad"))

        state.hide(endpoint, "side-good")
        advanceUntilIdle()
        assertTrue(state.isHidden(endpoint, "side-good"))
        assertEquals(setOf(goodKey), persisted.value)
        coVerify(exactly = 1) { store.setSideChatHidden(endpoint, "side-bad", true) }
        coVerify(exactly = 1) { store.setSideChatHidden(endpoint, "side-good", true) }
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

    @Test
    fun `pending quote carries truncation flag`() = runTest {
        val state = newState()

        state.putPendingQuote(endpoint, "side-1", "bounded", truncated = true)

        val entry = state.consumePendingQuoteEntry(endpoint, "side-1")
        assertEquals("bounded", entry?.text)
        assertTrue(entry?.truncated == true)
        assertNull(state.consumePendingQuoteEntry(endpoint, "side-1"))
    }

    @Test
    fun `pending input focus is consumed once per session and endpoint`() = runTest {
        val state = newState()

        state.requestPendingInputFocus(endpoint, "session-1")

        assertTrue(state.consumePendingInputFocus(endpoint, "session-1"))
        assertFalse(state.consumePendingInputFocus(endpoint, "session-1"))
        assertFalse(state.consumePendingInputFocus("https://b", "session-1"))
    }
}

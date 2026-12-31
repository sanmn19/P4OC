package dev.blazelight.p4oc.core.datastore

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class SettingsDataStoreSideChatTest {
    @Test
    fun `side chat state key is scoped by endpoint and session`() {
        val key = sideChatStateKey("https://a", "s1")

        assertEquals(key, sideChatStateKey("https://a", "s1"))
        assertNotEquals(key, sideChatStateKey("https://b", "s1"))
        assertNotEquals(key, sideChatStateKey("https://a", "s2"))
    }

    @Test
    fun `updated hidden side chats adds and is idempotent`() {
        val key = sideChatStateKey("https://a", "s1")

        val added = updatedHiddenSideChats(setOf(), key, true)

        assertEquals(setOf(key), added)
        assertEquals(added, updatedHiddenSideChats(added, key, true))
    }

    @Test
    fun `updated hidden side chats removes and is idempotent`() {
        val key = sideChatStateKey("https://a", "s1")
        val current = setOf(key, sideChatStateKey("https://a", "s2"))

        val removed = updatedHiddenSideChats(current, key, false)

        assertEquals(setOf(sideChatStateKey("https://a", "s2")), removed)
        assertEquals(removed, updatedHiddenSideChats(removed, key, false))
    }
}

package dev.blazelight.p4oc.ui.util

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class MessageTimeTest {
    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 18, 1, 0, 0, 0, utc)

    @Test
    fun `formats same-year messages as local date and time`() {
        val created = ZonedDateTime.of(2026, 12, 17, 21, 15, 0, 0, utc).toInstant().toEpochMilli()

        assertEquals("Dec 17, 21:15", formatMessageTime(created, now, utc, Locale.US))
    }

    @Test
    fun `includes the year for older messages`() {
        val created = ZonedDateTime.of(2025, 1, 5, 3, 4, 0, 0, utc).toInstant().toEpochMilli()

        assertEquals("Jan 5 2025, 03:04", formatMessageTime(created, now, utc, Locale.US))
    }

    @Test
    fun `renders in the user time zone`() {
        val created = ZonedDateTime.of(2026, 12, 18, 3, 0, 0, 0, utc).toInstant().toEpochMilli()

        assertEquals(
            "Dec 17, 19:00",
            formatMessageTime(created, now, ZoneId.of("America/Los_Angeles"), Locale.US),
        )
    }
}

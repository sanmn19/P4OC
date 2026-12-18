package dev.blazelight.p4oc.ui.util

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Local date and time for a message timestamp, e.g. "Dec 17, 21:15".
 * Messages from another year include the year so old chats stay unambiguous.
 */
fun formatMessageTime(
    epochMillis: Long,
    now: ZonedDateTime = ZonedDateTime.now(),
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val time = Instant.ofEpochMilli(epochMillis).atZone(zone)
    val sameYear = time.year == now.withZoneSameInstant(zone).year
    val pattern = if (sameYear) "MMM d, HH:mm" else "MMM d yyyy, HH:mm"
    return DateTimeFormatter.ofPattern(pattern, locale).format(time)
}

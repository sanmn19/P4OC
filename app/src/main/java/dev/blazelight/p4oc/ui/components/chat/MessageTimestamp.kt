package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.util.formatMessageTime

/** Local date and time beside a message's usage or label. */
@Composable
@Suppress("FunctionNaming")
internal fun MessageTimestamp(epochMillis: Long, modifier: Modifier = Modifier) {
    val label = remember(epochMillis) { formatMessageTime(epochMillis) }
    Text(
        text = label,
        style = MaterialTheme.typography.labelSmall,
        color = LocalOpenCodeTheme.current.textMuted,
        modifier = modifier,
    )
}

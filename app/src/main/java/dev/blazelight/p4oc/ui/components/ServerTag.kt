package dev.blazelight.p4oc.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing

/**
 * Compact label identifying which server a chat belongs to. The name is user-editable in
 * Settings, so this stays readable rather than relying on the short server badge.
 */
@Composable
@Suppress("FunctionNaming")
fun ServerTag(
    name: String,
    modifier: Modifier = Modifier,
) {
    if (name.isBlank()) return
    val theme = LocalOpenCodeTheme.current
    Text(
        text = name,
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        color = theme.textMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .widthIn(max = Sizing.panelWidthMd)
            .background(theme.backgroundPanel, RectangleShape)
            .border(Sizing.strokeThin, theme.borderSubtle, RectangleShape)
            .padding(horizontal = Spacing.xs, vertical = Spacing.hairline),
    )
}

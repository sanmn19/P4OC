@file:Suppress("FunctionNaming") // Compose UI functions follow the framework's PascalCase convention.

package dev.blazelight.p4oc.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.core.haptic.VIBRATION_CUSTOM_SLOT_COUNT
import dev.blazelight.p4oc.core.haptic.VIBRATION_MAX_LEVEL
import dev.blazelight.p4oc.core.haptic.VIBRATION_SLOT_DURATION_MS
import dev.blazelight.p4oc.core.haptic.VibrationPattern
import dev.blazelight.p4oc.core.haptic.VibrationPatterns
import dev.blazelight.p4oc.ui.components.TuiButton
import dev.blazelight.p4oc.ui.components.TuiOutlinedButton
import dev.blazelight.p4oc.ui.components.TuiTextButton
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing
import kotlin.math.abs
import kotlin.math.floor

private const val PRESET_GRID_COLUMNS = 2
private const val FINE_GRID_STEP = 5
private const val COARSE_GRID_STEP = 10
private const val FINE_GRID_MAX_SLOTS = 36

private data class VibrationPickerActions(
    val onSelect: (VibrationPattern) -> Unit,
    val onPreview: () -> Unit,
    val onConfirm: () -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
internal fun VibrationPatternDialog(
    currentPattern: VibrationPattern,
    currentCustomLevels: List<Int>,
    onPreview: (VibrationPattern, List<Int>) -> Unit,
    onConfirm: (VibrationPattern, List<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    var selectedPattern by remember(currentPattern) { mutableStateOf(currentPattern) }
    var customLevels by remember(currentCustomLevels) {
        mutableStateOf(VibrationPatterns.sanitizeCustom(currentCustomLevels))
    }
    var editorSeed by remember { mutableStateOf<List<Int>?>(null) }
    val actions = VibrationPickerActions(
        onSelect = { pattern ->
            if (pattern == VibrationPattern.Custom) {
                editorSeed = customSeedFor(selectedPattern, customLevels)
            } else {
                selectedPattern = pattern
                onPreview(pattern, customLevels)
            }
        },
        onPreview = { onPreview(selectedPattern, customLevels) },
        onConfirm = { onConfirm(selectedPattern, customLevels) },
        onDismiss = onDismiss,
    )

    VibrationPatternPickerPanel(
        selectedPattern = selectedPattern,
        customLevels = customLevels,
        actions = actions,
    )

    editorSeed?.let { seed ->
        VibrationEditorDialog(
            initialLevels = seed,
            onPreview = onPreview,
            onSave = { edited ->
                customLevels = edited
                selectedPattern = VibrationPattern.Custom
                editorSeed = null
                onPreview(VibrationPattern.Custom, edited)
            },
            onDismiss = { editorSeed = null },
        )
    }
}

@Composable
private fun VibrationPatternPickerPanel(
    selectedPattern: VibrationPattern,
    customLevels: List<Int>,
    actions: VibrationPickerActions,
) {
    val theme = LocalOpenCodeTheme.current
    Dialog(
        onDismissRequest = actions.onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md, vertical = Spacing.xl)
                .testTag("vibration_pattern_dialog"),
            shape = RectangleShape,
            color = theme.backgroundPanel,
            border = BorderStroke(Sizing.strokeMd, theme.border),
        ) {
            Column(
                modifier = Modifier.padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                VibrationPatternPickerHeader(
                    selectedPattern = selectedPattern,
                    customLevels = customLevels,
                )
                VibrationPatternPickerPreview(
                    selectedPattern = selectedPattern,
                    customLevels = customLevels,
                )
                VibrationPatternPickerList(
                    selectedPattern = selectedPattern,
                    onSelect = actions.onSelect,
                    modifier = Modifier.weight(1f, fill = false),
                )
                VibrationPatternPickerFooter(
                    previewEnabled = !VibrationPatterns.isSilent(
                        VibrationPatterns.levelsFor(selectedPattern, customLevels)
                    ),
                    onPreview = actions.onPreview,
                    onDismiss = actions.onDismiss,
                    onConfirm = actions.onConfirm,
                )
            }
        }
    }
}

@Composable
internal fun vibrationPatternSummary(
    pattern: VibrationPattern,
    customLevels: List<Int>,
): String {
    val label = stringResource(pattern.labelRes())
    val durationMs = VibrationPatterns.activeDurationMs(
        VibrationPatterns.levelsFor(pattern, customLevels)
    )
    return if (durationMs == 0) {
        label
    } else {
        stringResource(R.string.vibration_pattern_summary, label, durationMs)
    }
}

private fun customSeedFor(
    pattern: VibrationPattern,
    customLevels: List<Int>,
): List<Int> = when {
    pattern == VibrationPattern.Custom || pattern == VibrationPattern.Off -> customLevels
    VibrationPatterns.levelsFor(pattern).size <= VIBRATION_CUSTOM_SLOT_COUNT ->
        VibrationPatterns.sanitizeCustom(VibrationPatterns.levelsFor(pattern))
    else -> customLevels
}

@Composable
private fun VibrationPatternPickerHeader(
    selectedPattern: VibrationPattern,
    customLevels: List<Int>,
) {
    val theme = LocalOpenCodeTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            imageVector = Icons.Default.Vibration,
            contentDescription = null,
            tint = theme.accent,
            modifier = Modifier.size(Sizing.iconMd),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.notification_vibration_pattern),
                style = MaterialTheme.typography.titleMedium,
                color = theme.text,
            )
            Text(
                text = vibrationPatternSummary(selectedPattern, customLevels),
                style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
                color = theme.accent,
                modifier = Modifier.testTag("vibration_pattern_summary"),
            )
        }
    }
}

@Composable
private fun VibrationPatternPickerPreview(
    selectedPattern: VibrationPattern,
    customLevels: List<Int>,
) {
    val previewLevels = VibrationPatterns.levelsFor(selectedPattern, customLevels)
    VibrationGraphWithAxes(
        levels = previewLevels,
        graphHeight = Sizing.vibrationGraphPreviewHeight,
        description = stringResource(
            R.string.vibration_graph_desc,
            VibrationPatterns.activeDurationMs(previewLevels),
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun VibrationPatternPickerList(
    selectedPattern: VibrationPattern,
    onSelect: (VibrationPattern) -> Unit,
    modifier: Modifier = Modifier,
) {
    val basePatterns = remember { VibrationPatterns.basePatterns() }
    val songPatterns = remember { VibrationPatterns.songPatterns() }
    Column(
        modifier = modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        VibrationSectionLabel(stringResource(R.string.vibration_section_patterns))
        VibrationPresetGrid(
            patterns = basePatterns,
            selected = selectedPattern,
            onSelect = onSelect,
        )
        VibrationSectionLabel(stringResource(R.string.vibration_section_song_hooks))
        VibrationPresetGrid(
            patterns = songPatterns,
            selected = selectedPattern,
            onSelect = onSelect,
        )
    }
}

@Composable
private fun VibrationSectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        color = LocalOpenCodeTheme.current.textMuted,
        modifier = Modifier.padding(top = Spacing.xs),
    )
}

@Composable
private fun VibrationPatternPickerFooter(
    previewEnabled: Boolean,
    onPreview: () -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        TuiOutlinedButton(
            onClick = onPreview,
            enabled = previewEnabled,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = theme.accent),
            modifier = Modifier.testTag("vibration_pattern_preview"),
        ) {
            Icon(
                imageVector = Icons.Default.PlayArrow,
                contentDescription = null,
                modifier = Modifier.size(Sizing.iconXs),
            )
            Spacer(Modifier.width(Spacing.xs))
            Text(stringResource(R.string.vibration_pattern_preview))
        }
        Spacer(Modifier.weight(1f))
        TuiTextButton(
            onClick = onDismiss,
            modifier = Modifier.testTag("vibration_pattern_cancel"),
        ) {
            Text(stringResource(R.string.button_cancel))
        }
        TuiButton(
            onClick = onConfirm,
            modifier = Modifier.testTag("vibration_pattern_done"),
        ) {
            Text(stringResource(R.string.button_done))
        }
    }
}

@Composable
private fun VibrationPresetGrid(
    patterns: List<VibrationPattern>,
    selected: VibrationPattern,
    onSelect: (VibrationPattern) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        patterns.chunked(PRESET_GRID_COLUMNS).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                row.forEach { pattern ->
                    VibrationPresetButton(
                        pattern = pattern,
                        selected = pattern == selected,
                        onClick = { onSelect(pattern) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (row.size < PRESET_GRID_COLUMNS) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun VibrationPresetButton(
    pattern: VibrationPattern,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val contentColor = if (selected) theme.background else theme.text
    Surface(
        modifier = modifier
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .testTag("vibration_pattern_${pattern.storageValue}"),
        shape = RectangleShape,
        color = if (selected) theme.accent else Color.Transparent,
        border = BorderStroke(Sizing.strokeMd, if (selected) theme.accent else theme.border),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Sizing.minTouchTarget)
                .padding(horizontal = Spacing.sm, vertical = Spacing.xs),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (pattern == VibrationPattern.Custom) {
                Icon(
                    imageVector = Icons.Default.Edit,
                    contentDescription = null,
                    tint = contentColor,
                    modifier = Modifier.size(Sizing.iconXs),
                )
            }
            Text(
                text = stringResource(pattern.labelRes()),
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun VibrationEditorDialog(
    initialLevels: List<Int>,
    onPreview: (VibrationPattern, List<Int>) -> Unit,
    onSave: (List<Int>) -> Unit,
    onDismiss: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = Spacing.md)
                .testTag("vibration_editor_dialog"),
            shape = RectangleShape,
            color = theme.backgroundPanel,
            border = BorderStroke(Sizing.strokeMd, theme.border),
        ) {
            VibrationEditorContent(
                initialLevels = initialLevels,
                onPreview = onPreview,
                onSave = onSave,
                onDismiss = onDismiss,
                modifier = Modifier.padding(Spacing.lg),
            )
        }
    }
}

@Composable
internal fun VibrationEditorContent(
    initialLevels: List<Int>,
    onPreview: (VibrationPattern, List<Int>) -> Unit,
    onSave: (List<Int>) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    var levels by remember(initialLevels) {
        mutableStateOf(VibrationPatterns.sanitizeCustom(initialLevels))
    }
    val silent = VibrationPatterns.isSilent(levels)
    val durationMs = VibrationPatterns.activeDurationMs(levels)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        VibrationEditorHeader(durationMs = durationMs)
        Text(
            text = stringResource(R.string.vibration_editor_hint),
            style = MaterialTheme.typography.bodySmall,
            color = theme.textMuted,
        )
        VibrationGraphWithAxes(
            levels = levels,
            graphHeight = Sizing.vibrationGraphEditorHeight,
            description = stringResource(R.string.vibration_graph_desc, durationMs),
            modifier = Modifier.fillMaxWidth(),
            onSlotLevelChange = { slot, level -> levels = levels.withLevel(slot, level) },
        )
        if (silent) {
            Text(
                text = stringResource(R.string.vibration_editor_empty),
                style = MaterialTheme.typography.bodySmall,
                color = theme.warning,
                modifier = Modifier.testTag("vibration_editor_empty"),
            )
        }
        VibrationEditorActions(
            silent = silent,
            onPreview = { onPreview(VibrationPattern.Custom, levels) },
            onClear = { levels = VibrationPatterns.SILENCE },
            onSave = { onSave(levels) },
            onCancel = onDismiss,
        )
    }
}

@Composable
private fun VibrationEditorHeader(durationMs: Int) {
    val theme = LocalOpenCodeTheme.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        Icon(
            imageVector = Icons.Default.Vibration,
            contentDescription = null,
            tint = theme.accent,
            modifier = Modifier.size(Sizing.iconMd),
        )
        Text(
            text = stringResource(R.string.vibration_editor_title),
            style = MaterialTheme.typography.titleMedium,
            color = theme.text,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = stringResource(R.string.vibration_axis_ms, durationMs),
            style = MaterialTheme.typography.labelMedium.copy(fontFamily = FontFamily.Monospace),
            color = theme.accent,
            modifier = Modifier.testTag("vibration_editor_duration"),
        )
    }
}

@Composable
private fun VibrationEditorActions(
    silent: Boolean,
    onPreview: () -> Unit,
    onClear: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TuiOutlinedButton(
                onClick = onPreview,
                enabled = !silent,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = theme.accent),
                modifier = Modifier.testTag("vibration_editor_preview"),
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(Sizing.iconXs),
                )
                Spacer(Modifier.width(Spacing.xs))
                Text(stringResource(R.string.vibration_pattern_preview))
            }
            Spacer(Modifier.width(Spacing.xs))
            TuiTextButton(
                onClick = onClear,
                enabled = !silent,
                modifier = Modifier.testTag("vibration_editor_clear"),
            ) {
                Text(stringResource(R.string.vibration_editor_clear))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TuiTextButton(
                onClick = onCancel,
                modifier = Modifier.testTag("vibration_editor_cancel"),
            ) {
                Text(stringResource(R.string.button_cancel))
            }
            Spacer(Modifier.width(Spacing.xs))
            TuiButton(
                onClick = onSave,
                enabled = !silent,
                modifier = Modifier.testTag("vibration_editor_save"),
            ) {
                Text(stringResource(R.string.vibration_editor_save))
            }
        }
    }
}

@Composable
private fun VibrationGraphWithAxes(
    levels: List<Int>,
    graphHeight: Dp,
    description: String,
    modifier: Modifier = Modifier,
    onSlotLevelChange: ((slot: Int, level: Int) -> Unit)? = null,
) {
    val slotCount = levels.size.coerceAtLeast(1)
    val totalDurationMs = slotCount * VIBRATION_SLOT_DURATION_MS
    val editable = onSlotLevelChange != null
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(graphHeight),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .width(Sizing.vibrationAxisWidth)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End,
            ) {
                VibrationAxisLabel("1.0")
                VibrationAxisLabel("0.5")
                VibrationAxisLabel("0")
            }
            Spacer(Modifier.width(Spacing.xs))
            VibrationGraph(
                levels = levels,
                onSlotLevelChange = onSlotLevelChange,
                description = description,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag(if (editable) "vibration_editor_graph" else "vibration_pattern_preview_graph"),
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Sizing.vibrationAxisWidth + Spacing.xs, top = Spacing.xxs),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            VibrationAxisLabel(stringResource(R.string.vibration_axis_ms, 0))
            VibrationAxisLabel(stringResource(R.string.vibration_axis_ms, totalDurationMs / 2))
            VibrationAxisLabel(stringResource(R.string.vibration_axis_ms, totalDurationMs))
        }
    }
}

@Composable
private fun VibrationAxisLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        color = LocalOpenCodeTheme.current.textMuted,
        maxLines = 1,
    )
}

@Composable
private fun VibrationGraph(
    levels: List<Int>,
    onSlotLevelChange: ((slot: Int, level: Int) -> Unit)?,
    description: String,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val slotLevels = remember(levels) { levels.map { it.coerceIn(0, VIBRATION_MAX_LEVEL) } }
    val slotCount = slotLevels.size.coerceAtLeast(1)
    val paintModifier = rememberVibrationPaintModifier(onSlotLevelChange, slotCount)

    Canvas(
        modifier = modifier
            .background(theme.background)
            .border(Sizing.strokeMd, theme.border)
            .then(if (onSlotLevelChange != null) paintModifier else Modifier)
            .semantics { contentDescription = description },
    ) {
        val slotWidth = size.width / slotCount
        val hairline = Spacing.hairline.toPx()
        val thinStroke = Sizing.strokeThin.toPx()
        val gridStep = if (slotCount <= FINE_GRID_MAX_SLOTS) FINE_GRID_STEP else COARSE_GRID_STEP

        for (slot in gridStep until slotCount step gridStep) {
            val x = slot * slotWidth
            drawLine(theme.borderSubtle, Offset(x, 0f), Offset(x, size.height), strokeWidth = thinStroke)
        }
        for (level in 1 until VIBRATION_MAX_LEVEL) {
            val y = size.height * (1f - level.toFloat() / VIBRATION_MAX_LEVEL)
            drawLine(theme.borderSubtle, Offset(0f, y), Offset(size.width, y), strokeWidth = thinStroke)
        }
        slotLevels.forEachIndexed { index, level ->
            if (level > 0) {
                val barHeight = size.height * level.toFloat() / VIBRATION_MAX_LEVEL
                val barLeft = index * slotWidth + hairline / 2f
                val barWidth = (slotWidth - hairline).coerceAtLeast(hairline)
                drawRect(
                    color = theme.accent,
                    topLeft = Offset(barLeft, size.height - barHeight),
                    size = Size(barWidth, barHeight),
                )
            }
        }
    }
}

@Composable
private fun rememberVibrationPaintModifier(
    onSlotLevelChange: ((slot: Int, level: Int) -> Unit)?,
    slotCount: Int,
): Modifier {
    val currentOnSlotLevelChange by rememberUpdatedState(onSlotLevelChange)
    return Modifier.pointerInput(slotCount) {
        val width = size.width.toFloat()
        val height = size.height.toFloat()
        awaitEachGesture {
            var lastHit: VibrationHit? = null
            fun paint(position: Offset) {
                val hit = vibrationHitAt(position, width, height, slotCount) ?: return
                val previous = lastHit
                if (previous != null && abs(hit.slot - previous.slot) > 1) {
                    val step = if (hit.slot > previous.slot) 1 else -1
                    var skippedSlot = previous.slot + step
                    while (skippedSlot != hit.slot) {
                        currentOnSlotLevelChange?.invoke(skippedSlot, hit.level)
                        skippedSlot += step
                    }
                }
                currentOnSlotLevelChange?.invoke(hit.slot, hit.level)
                lastHit = hit
            }
            val down = awaitFirstDown(requireUnconsumed = false)
            paint(down.position)
            down.consume()
            drag(down.id) { change ->
                paint(change.position)
                change.consume()
            }
        }
    }
}

private data class VibrationHit(val slot: Int, val level: Int)

private fun vibrationHitAt(
    position: Offset,
    width: Float,
    height: Float,
    slotCount: Int,
): VibrationHit? {
    if (width <= 0f || height <= 0f) return null
    val slot = floor(position.x / width * slotCount).toInt().coerceIn(0, slotCount - 1)
    val normalizedHeight = 1f - position.y / height
    val level = floor(normalizedHeight * (VIBRATION_MAX_LEVEL + 1)).toInt()
        .coerceIn(0, VIBRATION_MAX_LEVEL)
    return VibrationHit(slot = slot, level = level)
}

private fun List<Int>.withLevel(slot: Int, level: Int): List<Int> {
    if (slot !in 0 until VIBRATION_CUSTOM_SLOT_COUNT || getOrNull(slot) == level) return this
    return toMutableList().also { levels ->
        levels[slot] = level.coerceIn(0, VIBRATION_MAX_LEVEL)
    }
}

private val BASE_LABEL_RES: Map<VibrationPattern, Int> = mapOf(
    VibrationPattern.Off to R.string.vibration_pattern_none,
    VibrationPattern.TripleBuzz to R.string.vibration_pattern_triple_buzz,
    VibrationPattern.DoublePulse to R.string.vibration_pattern_double_pulse,
    VibrationPattern.Ramp to R.string.vibration_pattern_ramp,
    VibrationPattern.Sos to R.string.vibration_pattern_sos,
    VibrationPattern.Custom to R.string.vibration_pattern_custom,
)

private val SONG_LABEL_RES: Map<VibrationPattern, Int> = mapOf(
    VibrationPattern.SevenNationArmy to R.string.vibration_pattern_song_seven_nation_army,
    VibrationPattern.ImperialMarch to R.string.vibration_pattern_song_imperial_march,
    VibrationPattern.Megalovania to R.string.vibration_pattern_song_megalovania,
    VibrationPattern.Tetris to R.string.vibration_pattern_song_tetris,
    VibrationPattern.SuperMarioBros to R.string.vibration_pattern_song_mario,
    VibrationPattern.WeWillRockYou to R.string.vibration_pattern_song_we_will_rock_you,
    VibrationPattern.Sandstorm to R.string.vibration_pattern_song_sandstorm,
    VibrationPattern.Jaws to R.string.vibration_pattern_song_jaws,
)

private fun VibrationPattern.labelRes(): Int =
    BASE_LABEL_RES[this] ?: SONG_LABEL_RES.getValue(this)

@file:Suppress("FunctionNaming")

package dev.blazelight.p4oc.ui.screens.chat.miniagent

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Send
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.ui.components.TuiIconButton
import dev.blazelight.p4oc.ui.components.TuiLoadingIndicator
import dev.blazelight.p4oc.ui.components.chat.LocalMiniAgentHighlights
import dev.blazelight.p4oc.ui.components.chat.LocalQuoteSelectionActions
import dev.blazelight.p4oc.ui.components.chat.MiniAgentHighlightActions
import dev.blazelight.p4oc.ui.components.chat.StreamingMarkdown
import dev.blazelight.p4oc.ui.screens.chat.ChatViewModel
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing
import kotlinx.coroutines.flow.filterNotNull

internal const val MINI_AGENT_GAP_DP = 8f
internal const val MINI_AGENT_DEFAULT_WIDTH_DP = 320f
internal const val MINI_AGENT_DEFAULT_HEIGHT_DP = 320f
internal const val MINI_AGENT_MIN_WIDTH_DP = 232f
internal const val MINI_AGENT_MIN_HEIGHT_DP = 200f

private const val MINI_AGENT_CENTER_FRACTION = 0.5f
private const val MINI_AGENT_USER_BUBBLE_FRACTION = 0.88f
private const val MINI_AGENT_GRIP_STEPS = 3
private const val MINI_AGENT_GRIP_DIVISIONS = 4f
private const val MINI_AGENT_GRIP_ALPHA = 0.75f

internal data class MiniAgentViewport(
    val width: Float,
    val height: Float,
)

data class MiniAgentWindowActions(
    val onClose: () -> Unit,
    val onDraftChange: (String) -> Unit,
    val onSend: () -> Unit,
    val onLayoutChange: (MiniAgentLayout) -> Unit,
    val onScroll: (MiniAgentScroll) -> Unit,
)

/** Resolves saved geometry against the live chat-body viewport, defaulting to a centered card. */
internal fun resolveMiniAgentLayout(
    stored: MiniAgentLayout,
    viewport: MiniAgentViewport,
): MiniAgentLayout {
    val availWidth = (viewport.width - MINI_AGENT_GAP_DP * 2f).coerceAtLeast(1f)
    val availHeight = (viewport.height - MINI_AGENT_GAP_DP * 2f).coerceAtLeast(1f)
    val minWidth = MINI_AGENT_MIN_WIDTH_DP.coerceAtMost(availWidth)
    val minHeight = MINI_AGENT_MIN_HEIGHT_DP.coerceAtMost(availHeight)
    val width = (stored.width ?: MINI_AGENT_DEFAULT_WIDTH_DP).coerceIn(minWidth, availWidth)
    val height = (stored.height ?: MINI_AGENT_DEFAULT_HEIGHT_DP).coerceIn(minHeight, availHeight)
    val maxX = (viewport.width - MINI_AGENT_GAP_DP - width).coerceAtLeast(MINI_AGENT_GAP_DP)
    val maxY = (viewport.height - MINI_AGENT_GAP_DP - height).coerceAtLeast(MINI_AGENT_GAP_DP)
    val defaultX = ((viewport.width - width) * MINI_AGENT_CENTER_FRACTION).coerceIn(MINI_AGENT_GAP_DP, maxX)
    val defaultY = ((viewport.height - height) * MINI_AGENT_CENTER_FRACTION).coerceIn(MINI_AGENT_GAP_DP, maxY)
    return MiniAgentLayout(
        x = (stored.x ?: defaultX).coerceIn(MINI_AGENT_GAP_DP, maxX),
        y = (stored.y ?: defaultY).coerceIn(MINI_AGENT_GAP_DP, maxY),
        width = width,
        height = height,
    )
}

internal fun moveMiniAgentLayout(
    start: MiniAgentLayout,
    dragX: Float,
    dragY: Float,
    viewport: MiniAgentViewport,
): MiniAgentLayout {
    val resolved = resolveMiniAgentLayout(start, viewport)
    val width = resolved.width ?: MINI_AGENT_DEFAULT_WIDTH_DP
    val height = resolved.height ?: MINI_AGENT_DEFAULT_HEIGHT_DP
    val maxX = (viewport.width - MINI_AGENT_GAP_DP - width).coerceAtLeast(MINI_AGENT_GAP_DP)
    val maxY = (viewport.height - MINI_AGENT_GAP_DP - height).coerceAtLeast(MINI_AGENT_GAP_DP)
    return resolved.copy(
        x = ((resolved.x ?: MINI_AGENT_GAP_DP) + dragX).coerceIn(MINI_AGENT_GAP_DP, maxX),
        y = ((resolved.y ?: MINI_AGENT_GAP_DP) + dragY).coerceIn(MINI_AGENT_GAP_DP, maxY),
    )
}

internal fun resizeMiniAgentLayout(
    start: MiniAgentLayout,
    dragX: Float,
    dragY: Float,
    viewport: MiniAgentViewport,
    resizeHeight: Boolean,
): MiniAgentLayout {
    val resolved = resolveMiniAgentLayout(start, viewport)
    val x = resolved.x ?: MINI_AGENT_GAP_DP
    val y = resolved.y ?: MINI_AGENT_GAP_DP
    val minWidth = MINI_AGENT_MIN_WIDTH_DP.coerceAtMost((viewport.width - MINI_AGENT_GAP_DP * 2f).coerceAtLeast(1f))
    val minHeight = MINI_AGENT_MIN_HEIGHT_DP.coerceAtMost((viewport.height - MINI_AGENT_GAP_DP * 2f).coerceAtLeast(1f))
    val maxWidth = (viewport.width - MINI_AGENT_GAP_DP - x).coerceAtLeast(minWidth)
    val maxHeight = (viewport.height - MINI_AGENT_GAP_DP - y).coerceAtLeast(minHeight)
    val width = ((resolved.width ?: maxWidth) + dragX).coerceIn(minWidth, maxWidth)
    val height = if (resizeHeight) {
        ((resolved.height ?: maxHeight) + dragY).coerceIn(minHeight, maxHeight)
    } else {
        resolved.height
    }
    return resolved.copy(width = width, height = height)
}

@Composable
internal fun MiniAgentHost(
    viewModel: ChatViewModel,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.miniAgentState.collectAsStateWithLifecycle()
    val thread = state.openThread ?: return
    val actions = remember(viewModel, thread.id) {
        MiniAgentWindowActions(
            onClose = viewModel::closeMiniAgent,
            onDraftChange = { text -> viewModel.updateMiniAgentDraft(thread.id, text) },
            onSend = { viewModel.sendMiniAgentMessage(thread.id) },
            onLayoutChange = { layout -> viewModel.updateMiniAgentLayout(thread.id, layout) },
            onScroll = { scroll -> viewModel.updateMiniAgentScroll(thread.id, scroll) },
        )
    }
    MiniAgentWindow(
        thread = thread,
        initialScroll = remember(thread.id) { viewModel.miniAgentScroll(thread.id) },
        actions = actions,
        modifier = modifier,
    )
}

@Composable
internal fun MiniAgentWindow(
    thread: MiniAgentThreadUi,
    initialScroll: MiniAgentScroll,
    actions: MiniAgentWindowActions,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val viewport = remember(maxWidth, maxHeight) {
            MiniAgentViewport(maxWidth.value, maxHeight.value)
        }
        if (viewport.width <= 0f || viewport.height <= 0f) return@BoxWithConstraints
        val storedLayout = remember(thread.layout, viewport) {
            resolveMiniAgentLayout(thread.layout, viewport)
        }
        key(thread.id) {
            MiniAgentWindowFrame(
                thread = thread,
                initialScroll = initialScroll,
                actions = actions,
                storedLayout = storedLayout,
                viewport = viewport,
            )
        }
    }
}

@Composable
@Suppress("LongMethod", "LongParameterList")
private fun MiniAgentWindowFrame(
    thread: MiniAgentThreadUi,
    initialScroll: MiniAgentScroll,
    actions: MiniAgentWindowActions,
    storedLayout: MiniAgentLayout,
    viewport: MiniAgentViewport,
) {
    val theme = LocalOpenCodeTheme.current
    var transientLayout by remember { mutableStateOf<MiniAgentLayout?>(null) }
    val layout = transientLayout ?: storedLayout
    val currentLayout = rememberUpdatedState(layout)
    val currentOnLayoutChange = rememberUpdatedState(actions.onLayoutChange)
    val density = LocalDensity.current
    val moveModifier = Modifier.pointerInput(viewport) {
        var start: MiniAgentLayout? = null
        var total = Offset.Zero
        var last: MiniAgentLayout? = null
        detectDragGestures(
            onDragStart = {
                start = currentLayout.value
                total = Offset.Zero
                last = null
            },
            onDrag = { change, dragAmount ->
                change.consume()
                val base = start
                if (base != null) {
                    total += dragAmount
                    val moved = moveMiniAgentLayout(
                        start = base,
                        dragX = total.x / density.density,
                        dragY = total.y / density.density,
                        viewport = viewport,
                    )
                    last = moved
                    transientLayout = moved
                }
            },
            onDragEnd = {
                last?.let { currentOnLayoutChange.value(it) }
                transientLayout = null
                start = null
                last = null
            },
            onDragCancel = {
                transientLayout = null
                start = null
                last = null
            },
        )
    }
    val resizeLabel = stringResource(R.string.mini_agent_resize)
    val currentWidth = layout.width ?: MINI_AGENT_DEFAULT_WIDTH_DP.toFloat()
    val currentHeight = layout.height ?: MINI_AGENT_DEFAULT_HEIGHT_DP.toFloat()

    Surface(
        modifier = Modifier
            .offset(x = (layout.x ?: 0f).dp, y = (layout.y ?: 0f).dp)
            .size(currentWidth.dp, currentHeight.dp)
            .testTag("mini_agent_window"),
        shape = RectangleShape,
        color = theme.backgroundPanel,
        border = BorderStroke(Sizing.strokeMd, theme.border),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(modifier = Modifier.fillMaxSize()) {
                MiniAgentHeader(onClose = actions.onClose, dragModifier = moveModifier)
                MiniAgentQuoteStrip(thread.quote)
                if (thread.hasTranscript) {
                    MiniAgentTranscript(
                        thread = thread,
                        initialScroll = initialScroll,
                        onScroll = actions.onScroll,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Spacer(modifier = Modifier.weight(1f))
                }
                MiniAgentComposer(thread = thread, actions = actions)
            }
            MiniAgentResizeHandle(
                resizeHeight = false,
                layoutProvider = { currentLayout.value },
                viewport = viewport,
                onTransient = { transientLayout = it },
                onCommit = { currentOnLayoutChange.value(it) },
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .fillMaxHeight()
                    .width(Sizing.miniAgentEdgeHandle)
                    .semantics { contentDescription = resizeLabel }
                    .testTag("mini_agent_resize_width"),
            )
            MiniAgentResizeHandle(
                resizeHeight = true,
                layoutProvider = { currentLayout.value },
                viewport = viewport,
                onTransient = { transientLayout = it },
                onCommit = { currentOnLayoutChange.value(it) },
                showGrip = true,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .size(Sizing.miniAgentCornerHandle)
                    .semantics { contentDescription = resizeLabel }
                    .testTag("mini_agent_resize_corner"),
            )
        }
    }
}

@Composable
private fun MiniAgentHeader(
    onClose: () -> Unit,
    dragModifier: Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val closeLabel = stringResource(R.string.mini_agent_close)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(Sizing.minTouchTarget)
                .background(theme.backgroundElement),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .then(dragModifier)
                    .padding(start = Spacing.md)
                    .testTag("mini_agent_header"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = theme.accent,
                    modifier = Modifier.size(Sizing.iconSm),
                )
                Text(
                    text = stringResource(R.string.mini_agent_title),
                    style = MaterialTheme.typography.labelLarge.copy(fontFamily = FontFamily.Monospace),
                    color = theme.text,
                    maxLines = 1,
                )
                Spacer(modifier = Modifier.weight(1f))
                Icon(
                    imageVector = Icons.Default.DragIndicator,
                    contentDescription = null,
                    tint = theme.textMuted,
                    modifier = Modifier.size(Sizing.iconSm),
                )
            }
            TuiIconButton(
                onClick = onClose,
                modifier = Modifier.testTag("mini_agent_close"),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = closeLabel,
                    tint = theme.textMuted,
                    modifier = Modifier.size(Sizing.iconSm),
                )
            }
        }
        HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
    }
}

@Composable
private fun MiniAgentQuoteStrip(quote: String) {
    val theme = LocalOpenCodeTheme.current
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min)
                .background(theme.background)
                .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                .testTag("mini_agent_quote"),
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Box(
                modifier = Modifier
                    .width(Sizing.strokeThick)
                    .fillMaxHeight()
                    .background(theme.accent),
            )
            Text(
                text = quote,
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
    }
}

@Composable
private fun MiniAgentTranscript(
    thread: MiniAgentThreadUi,
    initialScroll: MiniAgentScroll,
    onScroll: (MiniAgentScroll) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState(
        initialFirstVisibleItemIndex = initialScroll.index,
        initialFirstVisibleItemScrollOffset = initialScroll.offset,
    )
    MiniAgentScrollMemo(listState, onScroll)
    MiniAgentTranscriptAutoScroll(thread, listState, initialScroll)

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxWidth()
            .testTag("mini_agent_messages"),
        contentPadding = PaddingValues(Spacing.sm),
        verticalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        itemsIndexed(
            items = thread.messages,
            key = { index, _ -> "m$index" },
        ) { _, message ->
            MiniAgentMessageRow(message)
        }
        thread.pendingQuestion?.let { question ->
            item(key = "pending") { MiniAgentPendingRow(question) }
        }
        if (thread.isWaiting) {
            item(key = "thinking") { MiniAgentThinkingRow() }
        }
        thread.errorMessage?.let { error ->
            item(key = "error") { MiniAgentErrorRow(error) }
        }
    }
}

@Composable
private fun MiniAgentScrollMemo(
    listState: LazyListState,
    onScroll: (MiniAgentScroll) -> Unit,
) {
    val currentOnScroll = rememberUpdatedState(onScroll)
    LaunchedEffect(listState) {
        snapshotFlow {
            if (listState.layoutInfo.totalItemsCount == 0) {
                null
            } else {
                MiniAgentScroll(
                    index = listState.firstVisibleItemIndex,
                    offset = listState.firstVisibleItemScrollOffset,
                    atBottom = !listState.canScrollForward,
                )
            }
        }.filterNotNull().collect { currentOnScroll.value(it) }
    }
}

@Composable
private fun MiniAgentTranscriptAutoScroll(
    thread: MiniAgentThreadUi,
    listState: LazyListState,
    initialScroll: MiniAgentScroll,
) {
    var seenMessageCount by remember { mutableIntStateOf(thread.messages.size) }
    var seenWaiting by remember { mutableStateOf(thread.isWaiting) }
    var seenError by remember { mutableStateOf(thread.errorMessage) }
    var appliedInitialBottom by remember { mutableStateOf(false) }

    LaunchedEffect(thread.messages.size, thread.isWaiting, thread.errorMessage) {
        val grew = thread.messages.size > seenMessageCount
        val startedWaiting = thread.isWaiting && !seenWaiting
        val newError = thread.errorMessage != null && thread.errorMessage != seenError
        if (grew || startedWaiting || newError) {
            withFrameNanos { }
            listState.scrollToItem(miniAgentTranscriptItemCount(thread) - 1)
        }
        seenMessageCount = thread.messages.size
        seenWaiting = thread.isWaiting
        seenError = thread.errorMessage
    }
    LaunchedEffect(thread.id) {
        if (!appliedInitialBottom && initialScroll.atBottom) {
            withFrameNanos { }
            listState.scrollToItem(miniAgentTranscriptItemCount(thread) - 1)
        }
        appliedInitialBottom = true
    }
}

private fun miniAgentTranscriptItemCount(thread: MiniAgentThreadUi): Int {
    var count = thread.messages.size
    if (thread.pendingQuestion != null) count++
    if (thread.isWaiting) count++
    if (thread.errorMessage != null) count++
    return count.coerceAtLeast(1)
}

@Composable
private fun MiniAgentMessageRow(message: MiniAgentMessage) {
    when (message.role) {
        MiniAgentRole.User -> Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.CenterEnd,
        ) {
            MiniAgentUserBubble(
                message.text,
                modifier = Modifier.fillMaxWidth(MINI_AGENT_USER_BUBBLE_FRACTION),
            )
        }
        MiniAgentRole.Assistant -> {
            val noQuotes = remember { MiniAgentHighlightActions() }
            androidx.compose.runtime.CompositionLocalProvider(
                LocalQuoteSelectionActions provides null,
                LocalMiniAgentHighlights provides noQuotes,
            ) {
                StreamingMarkdown(text = message.text, modifier = Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun MiniAgentPendingRow(question: String) {
    Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        MiniAgentUserBubble(question, modifier = Modifier.fillMaxWidth(MINI_AGENT_USER_BUBBLE_FRACTION))
    }
}

@Composable
private fun MiniAgentUserBubble(
    text: String,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    Surface(
        modifier = modifier,
        shape = RectangleShape,
        color = theme.backgroundElement,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = theme.text,
            modifier = Modifier.padding(horizontal = Spacing.md, vertical = Spacing.sm),
        )
    }
}

@Composable
private fun MiniAgentThinkingRow() {
    val theme = LocalOpenCodeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("mini_agent_thinking"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
    ) {
        TuiLoadingIndicator()
        Text(
            text = stringResource(R.string.mini_agent_thinking),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = theme.textMuted,
        )
    }
}

@Composable
private fun MiniAgentErrorRow(error: String) {
    val theme = LocalOpenCodeTheme.current
    val fallback = stringResource(R.string.mini_agent_failed)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(theme.error.copy(alpha = 0.08f))
            .border(Sizing.strokeMd, theme.error.copy(alpha = 0.35f), RectangleShape)
            .padding(Spacing.sm)
            .testTag("mini_agent_error"),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        Text(
            text = fallback,
            style = MaterialTheme.typography.labelMedium,
            color = theme.error,
        )
        if (error.isNotBlank() && error != fallback) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
            )
        }
    }
}

@Composable
private fun MiniAgentComposer(
    thread: MiniAgentThreadUi,
    actions: MiniAgentWindowActions,
) {
    val theme = LocalOpenCodeTheme.current
    val sendLabel = stringResource(R.string.mini_agent_send)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(thread.id, thread.isFreshCompose) {
        if (thread.isFreshCompose) {
            withFrameNanos { }
            runCatching { focusRequester.requestFocus() }
        }
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.sm, end = Spacing.xl, top = Spacing.xs, bottom = Spacing.xl),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        ) {
            MiniAgentInputField(
                thread = thread,
                onDraftChange = actions.onDraftChange,
                focusRequester = focusRequester,
                modifier = Modifier.weight(1f),
            )
            TuiIconButton(
                onClick = actions.onSend,
                enabled = thread.canSend,
                modifier = Modifier.testTag("mini_agent_send"),
            ) {
                Icon(
                    imageVector = Icons.Default.Send,
                    contentDescription = sendLabel,
                    tint = if (thread.canSend) theme.accent else theme.textMuted,
                    modifier = Modifier.size(Sizing.iconSm),
                )
            }
        }
    }
}

@Composable
private fun MiniAgentInputField(
    thread: MiniAgentThreadUi,
    onDraftChange: (String) -> Unit,
    focusRequester: FocusRequester,
    modifier: Modifier = Modifier,
) {
    val theme = LocalOpenCodeTheme.current
    val placeholder = stringResource(
        if (thread.isFreshCompose) R.string.mini_agent_placeholder else R.string.mini_agent_follow_up_placeholder
    )
    BasicTextField(
        value = thread.draft,
        onValueChange = onDraftChange,
        modifier = modifier
            .heightIn(min = Sizing.buttonHeightMd)
            .focusRequester(focusRequester)
            .testTag("mini_agent_input"),
        textStyle = MaterialTheme.typography.bodySmall.copy(color = theme.text),
        cursorBrush = SolidColor(theme.accent),
        maxLines = 4,
        decorationBox = { innerTextField ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(theme.background, RectangleShape)
                    .border(Sizing.strokeMd, theme.border, RectangleShape)
                    .padding(horizontal = Spacing.sm, vertical = Spacing.sm),
            ) {
                if (thread.draft.isEmpty()) {
                    Text(
                        text = placeholder,
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.textMuted,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
private fun rememberMiniAgentResizeModifier(
    resizeHeight: Boolean,
    layoutProvider: () -> MiniAgentLayout,
    viewport: MiniAgentViewport,
    onTransient: (MiniAgentLayout?) -> Unit,
    onCommit: (MiniAgentLayout) -> Unit,
): Modifier {
    val density = LocalDensity.current
    return Modifier.pointerInput(resizeHeight, viewport) {
        var start: MiniAgentLayout? = null
        var total = Offset.Zero
        var last: MiniAgentLayout? = null
        detectDragGestures(
            onDragStart = {
                start = layoutProvider()
                total = Offset.Zero
                last = null
            },
            onDrag = { change, dragAmount ->
                change.consume()
                val base = start
                if (base != null) {
                    total += dragAmount
                    val resized = resizeMiniAgentLayout(
                        start = base,
                        dragX = total.x / density.density,
                        dragY = total.y / density.density,
                        viewport = viewport,
                        resizeHeight = resizeHeight,
                    )
                    last = resized
                    onTransient(resized)
                }
            },
            onDragEnd = {
                last?.let(onCommit)
                onTransient(null)
                start = null
                last = null
            },
            onDragCancel = {
                onTransient(null)
                start = null
                last = null
            },
        )
    }
}

@Composable
@Suppress("LongParameterList")
private fun MiniAgentResizeHandle(
    resizeHeight: Boolean,
    layoutProvider: () -> MiniAgentLayout,
    viewport: MiniAgentViewport,
    onTransient: (MiniAgentLayout?) -> Unit,
    onCommit: (MiniAgentLayout) -> Unit,
    modifier: Modifier = Modifier,
    showGrip: Boolean = false,
) {
    val theme = LocalOpenCodeTheme.current
    val gestureModifier = rememberMiniAgentResizeModifier(
        resizeHeight = resizeHeight,
        layoutProvider = layoutProvider,
        viewport = viewport,
        onTransient = onTransient,
        onCommit = onCommit,
    )
    Box(modifier = modifier.then(gestureModifier), contentAlignment = Alignment.BottomEnd) {
        if (showGrip) {
            Canvas(modifier = Modifier.size(Sizing.miniAgentCornerHandle)) {
                val stroke = Sizing.strokeMd.toPx()
                val step = size.minDimension / MINI_AGENT_GRIP_DIVISIONS
                for (index in 1..MINI_AGENT_GRIP_STEPS) {
                    drawLine(
                        color = theme.textMuted.copy(alpha = MINI_AGENT_GRIP_ALPHA),
                        start = Offset(size.width - index * step, size.height),
                        end = Offset(size.width, size.height - index * step),
                        strokeWidth = stroke,
                    )
                }
            }
        }
    }
}

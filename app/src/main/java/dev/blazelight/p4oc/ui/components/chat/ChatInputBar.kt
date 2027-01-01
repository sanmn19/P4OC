package dev.blazelight.p4oc.ui.components.chat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.domain.model.Command
import dev.blazelight.p4oc.ui.components.TuiLoadingIndicator
import dev.blazelight.p4oc.ui.components.command.rememberResolvedCommandMetadata
import dev.blazelight.p4oc.ui.screens.chat.MAX_QUOTE_CHARS
import dev.blazelight.p4oc.ui.screens.chat.composerHasContent
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing
import dev.blazelight.p4oc.ui.theme.TuiCodeFontSize
import dev.blazelight.p4oc.ui.theme.TuiShapes
import kotlinx.coroutines.flow.first

data class ModelOption(
    val key: String,
    val displayName: String
)

internal class PromptHistoryNavigator(initialDraft: String = "") {
    private var historyIndex: Int? = null
    private var draft: String = initialDraft

    fun older(history: List<String>, currentText: String): String? {
        if (history.isEmpty()) {
            reset(currentText)
            return null
        }

        val currentIndex = reconcileSelection(history, currentText)
        val nextIndex = currentIndex?.let { (it - 1).coerceAtLeast(0) } ?: history.lastIndex
        historyIndex = nextIndex
        return history[nextIndex]
    }

    fun newer(history: List<String>, currentText: String): String? {
        val nextText = if (history.isEmpty()) {
            reset(currentText)
            null
        } else {
            val currentIndex = reconcileSelection(history, currentText)
            when {
                currentIndex == null -> null
                currentIndex < history.lastIndex -> {
                    val nextIndex = currentIndex + 1
                    historyIndex = nextIndex
                    history[nextIndex]
                }
                else -> {
                    historyIndex = null
                    draft
                }
            }
        }
        return nextText
    }

    fun onTextChanged(text: String, history: List<String>) {
        reconcileSelection(history, text)
    }

    fun reset(text: String) {
        historyIndex = null
        draft = text
    }

    private fun reconcileSelection(history: List<String>, currentText: String): Int? {
        val currentIndex = historyIndex?.takeIf { it in history.indices }
        if (currentIndex == null || history[currentIndex] != currentText) {
            reset(currentText)
            return null
        }
        return currentIndex
    }
}

private fun nextCommandIndex(
    currentIndex: Int,
    delta: Int,
    commandCount: Int
): Int = (currentIndex + delta + commandCount) % commandCount

@Composable
@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod", "FunctionNaming")
fun ChatInputBar(
    value: String,
    onValueChange: (String) -> Unit,
    onSend: () -> Boolean,
    isLoading: Boolean,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    isBusy: Boolean = false,
    onAbort: () -> Unit = {},
    attachedFiles: List<SelectedFile> = emptyList(),
    onAttachClick: () -> Unit = {},
    onRemoveAttachment: (String) -> Unit = {},
    commands: List<Command> = emptyList(),
    isLoadingCommands: Boolean = false,
    commandLoadError: String? = null,
    onRetryCommands: () -> Unit = {},
    onCommandSelected: (Command) -> Unit = {},
    requestFocus: Boolean = false,
    focusRequestId: Long = 0,
    isActiveTab: () -> Boolean = { true },
    onComposerFocusChanged: (Boolean) -> Unit = {},
    promptHistory: List<String> = emptyList(),
    promptHistorySessionId: String? = null,
    enterToSend: Boolean = false,
    valueSyncGeneration: Long = 0,
    workspaceDirectory: String? = null,
    submissionBlocked: Boolean = false,
    voiceState: VoiceButtonState = VoiceButtonState.Hidden,
    onMicClick: () -> Unit = {},
    onMicLongPress: () -> Unit = {},
    quoteText: String = "",
    quoteTruncated: Boolean = false,
    onRemoveQuote: () -> Unit = {},
    inputScrollState: ScrollState = rememberScrollState(),
) {
    val theme = LocalOpenCodeTheme.current
    val focusRequester = remember { FocusRequester() }
    val textState = rememberTextFieldState(initialText = value)
    var isAttached by remember { mutableStateOf(false) }
    val initialFocusState = rememberSaveable(saver = InitialInputFocusState.Saver) {
        InitialInputFocusState()
    }
    val historyNavigator = remember(promptHistorySessionId) { PromptHistoryNavigator(value) }
    val currentHistoryNavigator by rememberUpdatedState(historyNavigator)
    val currentPromptHistory by rememberUpdatedState(promptHistory)
    val currentText = textState.text.toString()

    // External value changes (e.g. a programmatic set from the parent) → field. The generation
    // also allows the parent to re-apply an unchanged value after the local field was cleared.
    LaunchedEffect(value, valueSyncGeneration) {
        if (value != textState.text.toString()) {
            historyNavigator.reset(value)
            textState.setTextAndPlaceCursorAtEnd(value)
            if (value.isNotEmpty()) {
                // Let the grown multi-line text be measured, then keep the latest dictated words in view.
                withFrameNanos { }
                inputScrollState.scrollTo(inputScrollState.maxValue)
            }
        }
    }
    // Field edits → hoisted state. TextFieldState manages the IME composing
    // region correctly, so clearText() (on send) actually clears even on IMEs
    // like Samsung's that re-commit composing text with the old value API.
    LaunchedEffect(textState) {
        snapshotFlow { textState.text.toString() }.collect { text ->
            currentHistoryNavigator.onTextChanged(text, currentPromptHistory)
            onValueChange(text)
        }
    }

    // Request focus once the field is attached and the tab is active. The request stays eligible
    // while the tab is inactive and fires when it becomes active; onGloballyPositioned establishes
    // the FocusRequester attachment invariant, so a request issued here cannot be deferred to a
    // later reconnect solely because the composer was disabled. Consumption happens only in
    // onFocusChanged after focus is actually observed.
    LaunchedEffect(requestFocus, isAttached) {
        if (!requestFocus || initialFocusState.isConsumed) return@LaunchedEffect
        snapshotFlow { isActiveTab() }
            .first { it }
        if (initialFocusState.shouldAttempt(requestFocus, true) && isAttached) {
            focusRequester.requestFocus()
        }
    }

    // Quote actions bump focusRequestId to bring focus back to the composer. Zero is the
    // default (no request), so only a new positive token triggers focus; the token is marked
    // handled so rotation/tab changes do not re-focus an already-served request.
    var handledFocusRequestId by rememberSaveable { mutableStateOf(0L) }
    LaunchedEffect(focusRequestId, isAttached) {
        if (focusRequestId <= 0L || focusRequestId == handledFocusRequestId) return@LaunchedEffect
        if (!isAttached) return@LaunchedEffect
        snapshotFlow { isActiveTab() }.first { it }
        focusRequester.requestFocus()
        handledFocusRequestId = focusRequestId
    }

    // Determine button state
    val hasContent = composerHasContent(currentText, attachedFiles.size, quoteText)
    val canSubmit = hasContent && enabled && !isLoading && !submissionBlocked
    val loadingDescription = stringResource(R.string.cd_loading)
    val sendDescription = stringResource(R.string.chat_action_send)
    val disconnectedDescription = stringResource(R.string.chat_disabled_disconnected)
    val emptyDescription = stringResource(R.string.chat_disabled_empty)
    val attachDescription = stringResource(R.string.chat_action_attach)
    val stopDescription = stringResource(R.string.chat_action_stop)
    val inputPlaceholder = stringResource(R.string.chat_input_placeholder)
    val uploadsPendingDescription = stringResource(R.string.chat_disabled_uploads_pending)
    // A blocked submission is not an empty draft: naming the real reason keeps the
    // disabled Send button explainable, since its click handler never runs.
    val sendContentDescription = when {
        isLoading -> loadingDescription
        canSubmit -> sendDescription
        !enabled -> disconnectedDescription
        submissionBlocked -> uploadsPendingDescription
        else -> emptyDescription
    }
    val resolvedCommands = rememberResolvedCommandMetadata(commands)

    // Show slash commands popup when input starts with "/". A staged quote makes the typed
    // text literal prompt content, matching the ViewModel send path.
    val showSlashCommands = quoteText.isBlank() &&
        currentText.startsWith("/") &&
        !currentText.contains(" ")
    val filteredCommands = remember(resolvedCommands, currentText) {
        val searchTerm = currentText.removePrefix("/").lowercase()
        val matches = if (searchTerm.isEmpty()) {
            resolvedCommands
        } else {
            resolvedCommands.filter { cmd ->
                cmd.name.lowercase().contains(searchTerm) ||
                    cmd.description?.lowercase()?.contains(searchTerm) == true
            }
        }
        matches
    }
    var activeCommandIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(currentText, filteredCommands.size) {
        activeCommandIndex = activeCommandIndex.coerceIn(0, (filteredCommands.size - 1).coerceAtLeast(0))
    }

    fun selectActiveCommand(): Boolean {
        val command = filteredCommands.getOrNull(activeCommandIndex) ?: return false
        textState.setTextAndPlaceCursorAtEnd("/${command.name} ")
        onCommandSelected(command)
        return true
    }

    fun clearInput() {
        // TextFieldState.clearText() resets the editing buffer including the IME
        // composing region, so the field stays cleared after send.
        historyNavigator.reset("")
        textState.clearText()
    }

    fun navigatePromptHistory(older: Boolean): Boolean {
        val liveText = textState.text.toString()
        val replacement = if (older) {
            historyNavigator.older(promptHistory, liveText)
        } else {
            historyNavigator.newer(promptHistory, liveText)
        } ?: return false
        textState.setTextAndPlaceCursorAtEnd(replacement)
        return true
    }

    fun submitFromEnter(): Boolean = when {
        showSlashCommands -> selectActiveCommand()
        canSubmit -> {
            if (onSend()) clearInput()
            // A refused submission is still a handled Enter/IME action. Letting it propagate
            // would insert a newline and mutate the exact draft the caller just refused.
            true
        }
        else -> false
    }

    Box(modifier = modifier.fillMaxWidth()) {
        Surface(
            color = theme.background,
            shape = RectangleShape
        ) {
            Column {
                if (quoteText.isNotBlank()) {
                    ComposerQuoteCard(quoteText, quoteTruncated, onRemoveQuote)
                }

                if (attachedFiles.isNotEmpty()) {
                    ComposerAttachmentRail(attachedFiles, workspaceDirectory, onRemoveAttachment)
                }

                Row(
                    modifier = Modifier
                        .padding(horizontal = Spacing.md, vertical = Spacing.sm)
                        .fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.sm)
                ) {
                    // The controls rest on the same visual height. The field may grow
                    // to four lines while the button visuals remain square.
                    val controlSize = Sizing.iconButtonLg

                    if (enabled) {
                        ComposerSquareButton(
                            glyph = "+",
                            glyphColor = theme.textMuted,
                            fillColor = Color.Transparent,
                            borderColor = theme.border,
                            size = controlSize,
                            onClick = onAttachClick,
                            contentDescription = attachDescription,
                            testTag = "chat_attach_button",
                        )
                    }

                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = controlSize)
                            .border(
                                width = Sizing.strokeMd,
                                color = theme.border,
                                shape = RectangleShape
                            )
                            .background(
                                theme.backgroundPanel,
                                RectangleShape
                            )
                            .padding(horizontal = Spacing.md),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (currentText.isEmpty()) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "▷ ",
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = TuiCodeFontSize.xxl
                                    ),
                                    fontFamily = FontFamily.Monospace,
                                    color = theme.primary
                                )
                                Text(
                                    inputPlaceholder,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = TuiCodeFontSize.xxl
                                    ),
                                    fontFamily = FontFamily.Monospace,
                                    color = theme.textMuted
                                )
                            }
                        }
                        BasicTextField(
                            state = textState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .onGloballyPositioned { isAttached = true }
                                .onFocusChanged { focusState ->
                                    onComposerFocusChanged(focusState.isFocused)
                                    // Consume the initial request only when focus is actually
                                    // observed and the request is still eligible. A manual focus
                                    // satisfying a pending initial request consumes it too.
                                    val shouldConsumeInitialFocus = focusState.isFocused &&
                                        initialFocusState.shouldAttempt(requestFocus, isActiveTab())
                                    if (shouldConsumeInitialFocus) {
                                        initialFocusState.markConsumed()
                                    }
                                }
                                .onPreviewKeyEvent { event ->
                                    if (event.type != KeyEventType.KeyDown) {
                                        return@onPreviewKeyEvent false
                                    }
                                    val volumeUp = android.view.KeyEvent.KEYCODE_VOLUME_UP
                                    val volumeDown = android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                                    when (event.key) {
                                        Key.DirectionDown -> {
                                            if (!showSlashCommands) return@onPreviewKeyEvent false
                                            if (filteredCommands.isNotEmpty()) {
                                                activeCommandIndex = nextCommandIndex(
                                                    activeCommandIndex,
                                                    1,
                                                    filteredCommands.size
                                                )
                                            }
                                            true
                                        }
                                        Key.DirectionUp -> {
                                            if (!showSlashCommands) return@onPreviewKeyEvent false
                                            if (filteredCommands.isNotEmpty()) {
                                                activeCommandIndex =
                                                    nextCommandIndex(
                                                        activeCommandIndex,
                                                        -1,
                                                        filteredCommands.size
                                                    )
                                            }
                                            true
                                        }
                                        Key.Tab -> showSlashCommands && selectActiveCommand()
                                        Key.Enter, Key.NumPadEnter -> {
                                            when {
                                                showSlashCommands -> selectActiveCommand()
                                                enterToSend -> submitFromEnter()
                                                else -> false
                                            }
                                        }
                                        else -> when (event.key.nativeKeyCode) {
                                            volumeUp -> navigatePromptHistory(older = true)
                                            volumeDown -> navigatePromptHistory(older = false)
                                            else -> false
                                        }
                                    }
                                }
                                .testTag("chat_input"),
                            enabled = true,
                            textStyle = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = TuiCodeFontSize.xxl,
                                color = theme.text
                            ),
                            cursorBrush = SolidColor(theme.accent),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Text,
                                imeAction = if (enterToSend) ImeAction.Send else ImeAction.Default,
                            ),
                            onKeyboardAction = { performDefault ->
                                if (enterToSend) submitFromEnter() else performDefault()
                            },
                            lineLimits = TextFieldLineLimits.MultiLine(maxHeightInLines = 4),
                            scrollState = inputScrollState,
                        )
                    }

                    if (voiceState != VoiceButtonState.Hidden) {
                        ComposerVoiceButton(
                            state = voiceState,
                            size = controlSize,
                            onClick = onMicClick,
                            onLongClick = onMicLongPress,
                        )
                    }

                    if (isBusy) {
                        ComposerSquareButton(
                            glyph = "■",
                            glyphColor = theme.error,
                            fillColor = Color.Transparent,
                            borderColor = theme.border,
                            size = controlSize,
                            onClick = onAbort,
                            contentDescription = stopDescription,
                            testTag = "chat_abort_button",
                        )
                    }

                    // Keep the filled design when actionable; disabled states remain
                    // visibly muted and expose no click action.
                    ComposerSquareButton(
                        glyph = "↑",
                        glyphColor = if (canSubmit) theme.background else theme.textMuted,
                        fillColor = if (canSubmit) theme.primary else theme.backgroundPanel,
                        borderColor = if (canSubmit) theme.primary else theme.border,
                        size = controlSize,
                        enabled = canSubmit,
                        onClick = {
                            if (onSend()) clearInput()
                            focusRequester.requestFocus()
                        },
                        contentDescription = sendContentDescription,
                        testTag = "send_button",
                        loading = isLoading,
                    )
                }
            }
        }

        // Overlay above the input bar so it doesn't push agent/model controls.
        if (showSlashCommands) {
            SlashCommandsPopup(
                state = SlashCommandsPopupState(
                    commands = resolvedCommands,
                    filter = currentText,
                    isLoading = isLoadingCommands,
                    error = commandLoadError,
                    activeCommandName = filteredCommands.getOrNull(activeCommandIndex)?.name
                ),
                callbacks = SlashCommandsPopupCallbacks(
                    onRetry = onRetryCommands,
                    onCommandSelected = { command ->
                        // Replace the current text with the command
                        textState.setTextAndPlaceCursorAtEnd("/${command.name} ")
                        onCommandSelected(command)
                    },
                    onDismiss = { /* Keep popup open while typing */ }
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.md)
            )
        }
    }
}

/**
 * Flat, removable preview of the text staged for quoting. Sits directly above the attachment
 * rail / input row so the quote is visible without taking over the composer.
 */
@Composable
@Suppress("FunctionNaming")
private fun ComposerQuoteCard(
    quoteText: String,
    quoteTruncated: Boolean,
    onRemoveQuote: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    val label = stringResource(R.string.composer_quote_label)
    val removeDescription = stringResource(R.string.composer_quote_remove)
    Surface(
        color = theme.backgroundPanel,
        shape = TuiShapes.extraSmall,
        border = BorderStroke(Sizing.strokeThin, theme.border),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.lg, vertical = Spacing.xs)
            .testTag("composer_quote"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = Spacing.md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            Text(
                text = label,
                color = theme.accent,
                maxLines = 1,
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
            )
            if (quoteTruncated) {
                QuoteTruncationLabel()
            }
            Text(
                text = quoteText,
                color = theme.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                modifier = Modifier.weight(1f),
            )
            IconButton(
                onClick = onRemoveQuote,
                modifier = Modifier
                    .testTag("composer_quote_remove")
                    .semantics { contentDescription = removeDescription },
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = null,
                    tint = theme.textMuted,
                    modifier = Modifier.size(Sizing.iconMd),
                )
            }
        }
    }
}

@Composable
@Suppress("FunctionNaming")
private fun QuoteTruncationLabel() {
    val theme = LocalOpenCodeTheme.current
    Text(
        text = stringResource(R.string.composer_quote_truncated, MAX_QUOTE_CHARS),
        color = theme.warning,
        maxLines = 1,
        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
        modifier = Modifier.testTag("composer_quote_truncated"),
    )
}

enum class VoiceButtonState { Hidden, Idle, Preparing, Listening }

/**
 * Mic control: tap starts/stops dictation, long-press stops and sends. Square like the other
 * composer controls so the row keeps its TUI rhythm.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
@Suppress("FunctionNaming", "LongParameterList")
private fun ComposerVoiceButton(
    state: VoiceButtonState,
    size: Dp,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    val listening = state == VoiceButtonState.Listening
    val preparing = state == VoiceButtonState.Preparing
    val description = stringResource(
        when (state) {
            VoiceButtonState.Listening -> R.string.chat_voice_listening
            VoiceButtonState.Preparing -> R.string.chat_voice_preparing
            else -> R.string.chat_action_voice
        }
    )
    val haptic = LocalHapticFeedback.current
    Box(
        modifier = Modifier
            .size(Sizing.minTouchTarget)
            .combinedClickable(
                role = Role.Button,
                onClick = onClick,
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onLongClick()
                },
            )
            .semantics { this.contentDescription = description }
            .testTag("chat_voice_button"),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .background(
                    if (listening) theme.primary else Color.Transparent,
                    RectangleShape,
                )
                .border(
                    Sizing.strokeMd,
                    if (listening || preparing) theme.primary else theme.border,
                    RectangleShape,
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (preparing) {
                TuiLoadingIndicator()
            } else {
                Icon(
                    imageVector = if (listening) Icons.Default.GraphicEq else Icons.Default.Mic,
                    contentDescription = null,
                    tint = if (listening) theme.background else theme.textMuted,
                    modifier = Modifier.size(Sizing.iconMd),
                )
            }
        }
    }
}

/**
 * Flat, perfectly-square composer control (attach / send / abort).
 *
 * The outer box owns the minimum touch target and semantics. The bordered
 * inner box stays at [size], preserving the compact TUI visual.
 */
@Composable
@Suppress("LongParameterList", "FunctionNaming")
private fun ComposerSquareButton(
    glyph: String,
    glyphColor: Color,
    fillColor: Color,
    borderColor: Color,
    size: Dp,
    enabled: Boolean = true,
    onClick: () -> Unit,
    contentDescription: String,
    testTag: String,
    loading: Boolean = false,
) {
    Box(
        modifier = Modifier
            .size(Sizing.minTouchTarget)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { this.contentDescription = contentDescription }
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(size)
                .background(fillColor, RectangleShape)
                .border(Sizing.strokeMd, borderColor, RectangleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (loading) {
                TuiLoadingIndicator()
            } else {
                Text(
                    text = glyph,
                    color = glyphColor,
                    fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
    }
}

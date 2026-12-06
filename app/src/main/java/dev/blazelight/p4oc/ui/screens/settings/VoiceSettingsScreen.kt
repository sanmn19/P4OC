package dev.blazelight.p4oc.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.blazelight.p4oc.R
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.voice.MoonshineModelStore
import dev.blazelight.p4oc.core.voice.SherpaModelStore
import dev.blazelight.p4oc.core.voice.SpeakerModelStore
import dev.blazelight.p4oc.core.voice.VoiceAssistant
import dev.blazelight.p4oc.core.voice.VoiceEnroller
import dev.blazelight.p4oc.core.voice.WhisperModel
import dev.blazelight.p4oc.core.voice.WhisperModelStore
import dev.blazelight.p4oc.ui.components.TuiButton
import dev.blazelight.p4oc.ui.components.TuiSwitch
import dev.blazelight.p4oc.ui.components.TuiTextButton
import dev.blazelight.p4oc.ui.components.TuiTopBar
import dev.blazelight.p4oc.ui.theme.LocalOpenCodeTheme
import dev.blazelight.p4oc.ui.theme.Sizing
import dev.blazelight.p4oc.ui.theme.Spacing
import org.koin.androidx.compose.koinViewModel
import java.util.Locale

@Suppress("LongMethod", "FunctionNaming")
@Composable
fun VoiceSettingsScreen(
    viewModel: VoiceSettingsViewModel = koinViewModel(),
    onNavigateBack: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    val selected by viewModel.selectedModel.collectAsStateWithLifecycle()
    val states by viewModel.modelStates.collectAsStateWithLifecycle()
    val assistant by viewModel.assistant.collectAsStateWithLifecycle()
    val sherpaState by viewModel.sherpaState.collectAsStateWithLifecycle()
    val moonshineState by viewModel.moonshineState.collectAsStateWithLifecycle()
    val speakerState by viewModel.speakerState.collectAsStateWithLifecycle()
    val enrollState by viewModel.enrollState.collectAsStateWithLifecycle()
    val isolation by viewModel.isolation.collectAsStateWithLifecycle()
    val sampleResult by viewModel.sampleResult.collectAsStateWithLifecycle()
    val context = androidx.compose.ui.platform.LocalContext.current

    androidx.compose.material3.Scaffold(
        containerColor = theme.background,
        topBar = {
            TuiTopBar(
                title = stringResource(R.string.settings_voice),
                onNavigateBack = onNavigateBack,
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState()),
        ) {
            SectionHeader(title = stringResource(R.string.voice_assistant_section))
            VoiceRow(
                title = stringResource(R.string.voice_assistant_whisper),
                subtitle = stringResource(R.string.voice_assistant_whisper_desc),
                selected = assistant == VoiceAssistant.Whisper,
                onClick = { viewModel.selectAssistant(VoiceAssistant.Whisper) },
            )
            VoiceRow(
                title = stringResource(R.string.voice_assistant_sherpa),
                subtitle = stringResource(R.string.voice_assistant_sherpa_desc),
                selected = assistant == VoiceAssistant.Sherpa,
                onClick = { viewModel.selectAssistant(VoiceAssistant.Sherpa) },
            )
            VoiceRow(
                title = stringResource(R.string.voice_assistant_moonshine),
                subtitle = stringResource(R.string.voice_assistant_moonshine_desc),
                selected = assistant == VoiceAssistant.Moonshine,
                onClick = { viewModel.selectAssistant(VoiceAssistant.Moonshine) },
            )
            SectionHeader(title = "Model")
            when (assistant) {
                VoiceAssistant.Sherpa -> SherpaModelRow(
                    state = sherpaState,
                    onDownload = viewModel::downloadSherpa,
                    onDelete = viewModel::deleteSherpa,
                )
                VoiceAssistant.Moonshine -> MoonshineModelRow(
                    state = moonshineState,
                    onDownload = viewModel::downloadMoonshine,
                    onDelete = viewModel::deleteMoonshine,
                )
                VoiceAssistant.Whisper -> WhisperModel.entries.forEach { model ->
                    VoiceModelRow(
                        model = model,
                        state = states[model.id] ?: WhisperModelStore.State.NotDownloaded,
                        selected = model == selected,
                        onSelect = { viewModel.selectModel(model) },
                        onDownload = { viewModel.download(model) },
                        onDelete = { viewModel.delete(model) },
                    )
                }
            }
            SectionHeader(title = "Your voice")
            VoiceIsolationSection(
                state = speakerState,
                enrollment = enrollState,
                isolation = isolation,
                onDownload = viewModel::downloadSpeakerModel,
                onDeleteModel = viewModel::deleteSpeakerModel,
                onEnroll = viewModel::enrollVoice,
                onRemove = viewModel::removeVoiceProfile,
                onEnabledChange = viewModel::setVoiceIsolationEnabled,
                onThresholdChange = viewModel::setVoiceIsolationThreshold,
            )
            Text(
                text = stringResource(R.string.voice_models_note),
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
                modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.md),
            )
            if (dev.blazelight.p4oc.BuildConfig.DEBUG) {
                SectionHeader(title = "Debug")
                TuiButton(
                    onClick = {
                        val bytes = runCatching {
                            context.assets.open("jfk.wav").use { it.readBytes() }
                        }.getOrNull()
                        if (bytes != null) {
                            when (assistant) {
                                VoiceAssistant.Sherpa -> viewModel.transcribeSherpaSample(bytes)
                                VoiceAssistant.Moonshine -> viewModel.transcribeMoonshineSample(bytes)
                                VoiceAssistant.Whisper -> viewModel.transcribeSample(bytes)
                            }
                        }
                    },
                    modifier = Modifier
                        .padding(horizontal = Spacing.lg)
                        .testTag("voice_sample_transcribe"),
                ) { Text("Transcribe sample") }
                sampleResult?.let { result ->
                    Text(
                        text = result,
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.text,
                        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
                    )
                }
            }
        }
    }
}

@Suppress("FunctionNaming")
@Composable
private fun VoiceRow(title: String, subtitle: String, selected: Boolean, onClick: () -> Unit) {
    val theme = LocalOpenCodeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, color = theme.text)
            Text(text = subtitle, style = MaterialTheme.typography.bodySmall, color = theme.textMuted)
        }
        if (selected) {
            Text(text = "●", color = theme.primary, style = MaterialTheme.typography.bodyMedium)
        }
    }
    HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
}

@Suppress("LongMethod", "LongParameterList", "FunctionNaming")
@Composable
private fun VoiceModelRow(
    model: WhisperModel,
    state: WhisperModelStore.State,
    selected: Boolean,
    onSelect: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = state is WhisperModelStore.State.Ready, role = Role.RadioButton, onClick = onSelect)
            .testTag("voice_model_${model.id}")
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = model.label + if (selected) "  ●" else "",
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (selected) theme.primary else theme.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = formatBytes(model.approxBytes) + " · on-device whisper.cpp",
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.textMuted,
                )
            }
            when (state) {
                is WhisperModelStore.State.Ready -> TuiTextButton(
                    onClick = onDelete,
                    modifier = Modifier.testTag("voice_model_delete_${model.id}"),
                ) { Text(stringResource(R.string.voice_model_delete)) }
                is WhisperModelStore.State.Downloading -> Text(
                    text = "${(state.bytes * 100 / state.total.coerceAtLeast(1))}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = theme.textMuted,
                )
                is WhisperModelStore.State.Failed -> Column {
                    Text(text = state.message, style = MaterialTheme.typography.bodySmall, color = theme.error)
                    TuiButton(onClick = onDownload) { Text(stringResource(R.string.voice_model_retry)) }
                }
                WhisperModelStore.State.NotDownloaded -> TuiButton(
                    onClick = onDownload,
                    modifier = Modifier.testTag("voice_model_download_${model.id}"),
                ) { Text(stringResource(R.string.voice_model_download)) }
            }
        }
        if (state is WhisperModelStore.State.Downloading) {
            val fraction = (state.bytes.toFloat() / state.total.coerceAtLeast(1)).coerceIn(0f, 1f)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(Sizing.progressBarHeight)
                    .background(theme.backgroundPanel),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth(fraction)
                        .height(Sizing.progressBarHeight)
                        .background(theme.primary),
                ) {}
            }
        }
    }
    HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
}

/** One-line reminder of the commands; the full list lives in Settings -> Help. */
@Suppress("FunctionNaming")
@Composable
private fun VoiceCommandsHint() {
    val theme = LocalOpenCodeTheme.current
    Column(
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
    ) {
        Text(
            text = stringResource(R.string.voice_commands_title),
            style = MaterialTheme.typography.labelMedium,
            color = theme.textMuted,
        )
        Text(
            text = "\"opencode <question>\" asks in a side chat · \"opencode main thread\" writes here · " +
                "\"opencode plan mode\" · \"opencode change model <name>\" · " +
                "Home mic: \"opencode find chats <words>\" then \"opencode open 1\"",
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = theme.text,
        )
    }
}

@Suppress("FunctionNaming")
@Composable
private fun SectionHeader(title: String) {
    val theme = LocalOpenCodeTheme.current
    Text(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = theme.textMuted,
        modifier = Modifier.padding(horizontal = Spacing.lg, vertical = Spacing.sm),
    )
}

private const val BYTES_PER_MB = 1024.0 * 1024
private const val BYTES_PER_GB = 1024.0 * 1024 * 1024

@Suppress("MagicNumber", "FunctionNaming")
@Composable
private fun SherpaModelRow(
    state: SherpaModelStore.State,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("voice_model_sherpa")
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Streaming Zipformer (English)",
                style = MaterialTheme.typography.bodyMedium,
                color = theme.text,
            )
            Text(
                text = "70 MB · sherpa-onnx · true streaming",
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
            )
        }
        when (state) {
            is SherpaModelStore.State.Ready -> TuiTextButton(
                onClick = onDelete,
                modifier = Modifier.testTag("voice_model_delete_sherpa"),
            ) { Text(stringResource(R.string.voice_model_delete)) }
            is SherpaModelStore.State.Downloading -> Text(
                text = "${(state.bytes * 100 / state.total.coerceAtLeast(1))}%",
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
            )
            is SherpaModelStore.State.Failed -> Column {
                Text(text = state.message, style = MaterialTheme.typography.bodySmall, color = theme.error)
                TuiButton(onClick = onDownload) { Text(stringResource(R.string.voice_model_retry)) }
            }
            SherpaModelStore.State.NotDownloaded -> TuiButton(
                onClick = onDownload,
                modifier = Modifier.testTag("voice_model_download_sherpa"),
            ) { Text(stringResource(R.string.voice_model_download)) }
        }
    }
    HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
}

@Composable
@Suppress("FunctionNaming")
private fun MoonshineModelRow(
    state: MoonshineModelStore.State,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("voice_model_moonshine")
            .padding(horizontal = Spacing.lg, vertical = Spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.voice_model_moonshine_title),
                style = MaterialTheme.typography.bodyMedium,
                color = theme.text,
            )
            Text(
                text = stringResource(R.string.voice_model_moonshine_desc),
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
            )
        }
        when (state) {
            MoonshineModelStore.State.Ready -> TuiTextButton(
                onClick = onDelete,
                modifier = Modifier.testTag("voice_model_delete_moonshine"),
            ) { Text(stringResource(R.string.voice_model_delete)) }
            is MoonshineModelStore.State.Downloading -> Text(
                text = "${(state.progress * 100).toInt()}%",
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
            )
            is MoonshineModelStore.State.Failed -> Column {
                Text(text = state.message, style = MaterialTheme.typography.bodySmall, color = theme.error)
                TuiButton(onClick = onDownload) { Text(stringResource(R.string.voice_model_retry)) }
            }
            MoonshineModelStore.State.NotDownloaded -> TuiButton(
                onClick = onDownload,
                modifier = Modifier.testTag("voice_model_download_moonshine"),
            ) { Text(stringResource(R.string.voice_model_download)) }
        }
    }
    HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= BYTES_PER_GB -> String.format(Locale.US, "%.1f GB", bytes / BYTES_PER_GB)
    else -> String.format(Locale.US, "%.0f MB", bytes / BYTES_PER_MB)
}

/**
 * "Your voice": downloads the speaker-embedding model, records the profile once, and controls how
 * strictly other speakers are rejected.
 */
@Suppress("FunctionNaming", "LongParameterList", "LongMethod", "MagicNumber")
@Composable
private fun VoiceIsolationSection(
    state: SpeakerModelStore.State,
    enrollment: VoiceEnroller.State,
    isolation: SettingsDataStore.VoiceIsolationSettings,
    onDownload: () -> Unit,
    onDeleteModel: () -> Unit,
    onEnroll: () -> Unit,
    onRemove: () -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onThresholdChange: (Float) -> Unit,
) {
    val theme = LocalOpenCodeTheme.current
    Column(modifier = Modifier.padding(horizontal = Spacing.lg).fillMaxWidth()) {
        Text(
            text = "Only your voice reaches voice mode; other people talking in the car are ignored.",
            style = MaterialTheme.typography.bodySmall,
            color = theme.textMuted,
        )
        Spacer(Modifier.height(Spacing.sm))
        when (state) {
            is SpeakerModelStore.State.Ready -> {
                if (!isolation.isEnrolled) {
                    TuiButton(
                        onClick = onEnroll,
                        enabled = enrollment.phase != VoiceEnroller.Phase.Recording &&
                            enrollment.phase != VoiceEnroller.Phase.Processing,
                        modifier = Modifier.testTag("voice_enroll"),
                    ) {
                        Text(
                            when (enrollment.phase) {
                                VoiceEnroller.Phase.Recording ->
                                    "Recording… ${(enrollment.seconds * 10).toInt() / 10f}s"
                                VoiceEnroller.Phase.Processing -> "Building profile…"
                                else -> "Record my voice (10s)"
                            }
                        )
                    }
                } else {
                    Text("Enrolled", style = MaterialTheme.typography.bodyMedium, color = theme.success)
                    Spacer(Modifier.height(Spacing.xs))
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm)) {
                        TuiButton(onClick = onEnroll, modifier = Modifier.testTag("voice_re_enroll")) {
                            Text("Record again")
                        }
                        TuiTextButton(onClick = onRemove, modifier = Modifier.testTag("voice_remove")) {
                            Text("Remove")
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.sm))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text("Voice isolation", style = MaterialTheme.typography.bodyMedium, color = theme.text)
                    TuiSwitch(
                        checked = isolation.enabled,
                        onCheckedChange = onEnabledChange,
                        enabled = isolation.isEnrolled,
                        modifier = Modifier.testTag("voice_isolation_switch"),
                    )
                }
                if (isolation.isEnrolled) {
                    Text(
                        text = "Strictness ${(isolation.threshold * 100).toInt()}%",
                        style = MaterialTheme.typography.bodySmall,
                        color = theme.textMuted,
                    )
                    Slider(
                        value = isolation.threshold,
                        onValueChange = onThresholdChange,
                        valueRange = 0.35f..0.85f,
                        modifier = Modifier.testTag("voice_isolation_threshold"),
                    )
                }
                TuiTextButton(onClick = onDeleteModel) {
                    Text(stringResource(R.string.voice_model_delete))
                }
            }
            is SpeakerModelStore.State.Downloading -> Text(
                text = "Downloading voice model… ${(state.bytes * 100 / state.total.coerceAtLeast(1))}%",
                style = MaterialTheme.typography.bodySmall,
                color = theme.textMuted,
            )
            is SpeakerModelStore.State.Failed -> {
                Text(state.message, style = MaterialTheme.typography.bodySmall, color = theme.error)
                TuiButton(onClick = onDownload) { Text(stringResource(R.string.voice_model_retry)) }
            }
            SpeakerModelStore.State.NotDownloaded -> TuiButton(
                onClick = onDownload,
                modifier = Modifier.testTag("voice_model_download_speaker"),
            ) { Text("Download voice model (27 MB)") }
        }
        enrollment.message?.let { message ->
            Text(message, style = MaterialTheme.typography.bodySmall, color = theme.error)
        }
        Spacer(Modifier.height(Spacing.md))
    }
    HorizontalDivider(thickness = Sizing.dividerThickness, color = theme.borderSubtle)
}

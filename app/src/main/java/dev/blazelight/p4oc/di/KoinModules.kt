package dev.blazelight.p4oc.di

import androidx.lifecycle.SavedStateHandle
import dev.blazelight.p4oc.core.connection.ConnectionForegroundCoordinator
import dev.blazelight.p4oc.core.datastore.SettingsDataStore
import dev.blazelight.p4oc.core.haptic.HapticFeedback
import dev.blazelight.p4oc.core.network.ConnectionManager
import dev.blazelight.p4oc.core.network.MdnsDiscoveryManager
import dev.blazelight.p4oc.core.network.PtyWebSocketClient
import dev.blazelight.p4oc.core.network.ServerConnectionRegistry
import dev.blazelight.p4oc.core.notification.NotificationEventObserver
import dev.blazelight.p4oc.core.notification.NotificationHelper
import dev.blazelight.p4oc.core.security.CredentialStore
import dev.blazelight.p4oc.data.files.FileRepository
import dev.blazelight.p4oc.data.remote.mapper.EventMapper
import dev.blazelight.p4oc.data.remote.mapper.MessageMapper
import dev.blazelight.p4oc.data.server.ActiveServerApiProvider
import dev.blazelight.p4oc.data.server.StaleWorkspaceClientException
import dev.blazelight.p4oc.data.session.FileSessionMessageStore
import dev.blazelight.p4oc.data.session.SessionMessageStore
import dev.blazelight.p4oc.data.session.SessionRepositoryImpl
import dev.blazelight.p4oc.data.session.SessionRepositoryProvider
import dev.blazelight.p4oc.data.sidechat.SideChatState
import dev.blazelight.p4oc.data.vcs.WorkspaceChangesRepository
import dev.blazelight.p4oc.data.workspace.SettingsUserWorkspaceRootsSource
import dev.blazelight.p4oc.data.workspace.UserWorkspaceRootsSource
import dev.blazelight.p4oc.ui.screens.chat.ChatViewModel
import dev.blazelight.p4oc.ui.screens.chat.ModelSelectionCoordinator
import dev.blazelight.p4oc.ui.screens.chat.miniagent.MiniAgentManager
import dev.blazelight.p4oc.ui.screens.files.FilesViewModel
import dev.blazelight.p4oc.ui.screens.licenses.LicensesViewModel
import dev.blazelight.p4oc.ui.screens.projects.ProjectsViewModel
import dev.blazelight.p4oc.ui.screens.server.ServerViewModel
import dev.blazelight.p4oc.ui.screens.sessions.SessionListViewModel
import dev.blazelight.p4oc.ui.screens.settings.AgentsConfigViewModel
import dev.blazelight.p4oc.ui.screens.settings.ChatSettingsViewModel
import dev.blazelight.p4oc.ui.screens.settings.ModelControlsViewModel
import dev.blazelight.p4oc.ui.screens.settings.NotificationSettingsViewModel
import dev.blazelight.p4oc.ui.screens.settings.ProviderConfigViewModel
import dev.blazelight.p4oc.ui.screens.settings.SettingsConnectionContext
import dev.blazelight.p4oc.ui.screens.settings.SettingsViewModel
import dev.blazelight.p4oc.ui.screens.settings.SkillsViewModel
import dev.blazelight.p4oc.ui.screens.settings.VisualSettingsViewModel
import dev.blazelight.p4oc.ui.screens.settings.VoiceSettingsViewModel
import dev.blazelight.p4oc.ui.screens.terminal.TerminalViewModel
import dev.blazelight.p4oc.ui.tabs.TabManager
import dev.blazelight.p4oc.ui.workspace.WorkspaceRepositoryOwner
import dev.blazelight.p4oc.ui.workspace.WorkspaceViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.json.Json
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.core.module.dsl.viewModelOf
import org.koin.core.parameter.parametersOf
import org.koin.dsl.module
import java.io.File

val appModule = module {
    // JSON serialization
    single {
        Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = false
            explicitNulls = false
            coerceInputValues = true
        }
    }

    // Security - must be created before SettingsDataStore (used in migration)
    single { CredentialStore(androidContext()) }

    // Core services
    single { SettingsDataStore(androidContext(), get()) }
    single { NotificationHelper(androidContext()) }
    single { dev.blazelight.p4oc.core.voice.WhisperModelStore(androidContext()) }
    single { dev.blazelight.p4oc.core.voice.SherpaModelStore(androidContext()) }
    single { dev.blazelight.p4oc.core.voice.MoonshineModelStore(androidContext()) }
    single { dev.blazelight.p4oc.core.voice.SpeakerModelStore(androidContext()) }
    single { dev.blazelight.p4oc.core.voice.VoiceEnroller(get()) }
    single<dev.blazelight.p4oc.core.voice.TtsSpeaker> {
        dev.blazelight.p4oc.core.voice.SystemTtsSpeaker(androidContext())
    }
    single<dev.blazelight.p4oc.core.voice.VoiceCue> {
        dev.blazelight.p4oc.core.voice.SystemVoiceCue()
    }
    single { dev.blazelight.p4oc.core.share.ShareInbox() }
    single<dev.blazelight.p4oc.ui.screens.files.upload.UploadSource> {
        dev.blazelight.p4oc.ui.screens.files.upload.ContentResolverUploadSource(
            androidContext().contentResolver,
        )
    }
    single { NotificationEventObserver(get(), get(), get(), get()) }
    single { HapticFeedback(androidContext()) }

    // Tab management (singleton for app lifetime)
    single { SideChatState(get(), CoroutineScope(SupervisorJob() + Dispatchers.IO)) }
    single { MiniAgentManager(get(), get(), get()) }
    single { TabManager(get()) }
    single { ModelSelectionCoordinator() }
}

val networkModule = module {
    // Mappers
    single { MessageMapper() }
    single { EventMapper(get(), get()) }

    // Network
    single { MdnsDiscoveryManager(androidContext()) }
    factory { params -> PtyWebSocketClient(get(), params.get(), params.get()) }
    single {
        ServerConnectionRegistry(
            settingsDataStore = get(),
            connectionManagerFactory = { _, generationIssuer ->
                ConnectionManager(
                    json = get(),
                    eventMapper = get(),
                    settingsDataStore = get(),
                    generationIssuer = generationIssuer,
                )
            },
        )
    }
    single<ActiveServerApiProvider> {
        activeServerApiProvider(get())
    }
    single<UserWorkspaceRootsSource> { SettingsUserWorkspaceRootsSource(get()) }
    single {
        SessionRepositoryProvider(
            get(),
            get(),
            get(),
            userWorkspaceRoots = get(),
            messageStore = get(),
            json = get(),
        )
    }
    single<SessionMessageStore> {
        FileSessionMessageStore(
            rootDir = File(androidContext().filesDir, "session_message_cache"),
            json = get(),
        )
    }
    single { ConnectionForegroundCoordinator(androidContext(), get(), get()) }
}

val viewModelModule = module {
    viewModelOf(::ServerViewModel)
    viewModel { (client: dev.blazelight.p4oc.data.workspace.WorkspaceClient) ->
        ModelControlsViewModel(
            client,
            get(),
            get(),
        )
    }
    viewModel { (client: dev.blazelight.p4oc.data.workspace.WorkspaceClient) -> AgentsConfigViewModel(client, get()) }
    viewModelOf(::VisualSettingsViewModel)
    viewModelOf(::ChatSettingsViewModel)
    viewModel { (client: dev.blazelight.p4oc.data.workspace.WorkspaceClient) -> SkillsViewModel(client, get()) }
    viewModel { params ->
        SettingsViewModel(
            settingsDataStore = get(),
            serverConnectionRegistry = get(),
            connectionContext = params.get<SettingsConnectionContext>(),
        )
    }
    viewModelOf(::NotificationSettingsViewModel)
    viewModelOf(::VoiceSettingsViewModel)
    viewModelOf(::LicensesViewModel)
    viewModel { params ->
        ProviderConfigViewModel(
            params.get<WorkspaceRepositoryOwner>().workspaceClient,
            get(),
            get(),
        )
    }
    viewModel { params -> ProjectsViewModel(params.get(), get()) }
    viewModel { params ->
        WorkspaceViewModel(params.get<WorkspaceRepositoryOwner>())
    }
    viewModel { params ->
        val owner = params.get<WorkspaceRepositoryOwner>()
        ChatViewModel(
            get(),
            owner.workspaceClient,
            owner.sessionRepository,
            owner.uploadCoordinator,
            get(),
            get(),
            get(),
            get<ModelSelectionCoordinator>(),
            get(),
            get(),
            get(),
            get(),
        )
    }
    viewModel { params ->
        SessionListViewModel(params.get<SessionRepositoryImpl>(), get<SavedStateHandle>())
    }
    viewModel { params ->
        FilesViewModel(
            fileRepository = params.get<FileRepository>(),
            workspaceChangesRepository = params.get<WorkspaceChangesRepository>(),
            uploadCoordinator = params.get(),
            savedStateHandle = get<SavedStateHandle>(),
        )
    }
    viewModel { params ->
        val owner = params.get<WorkspaceRepositoryOwner>()
        TerminalViewModel(
            savedStateHandle = get(),
            context = androidContext(),
            ptyWebSocket = get { parametersOf(owner.workspace.server, owner.generation) },
            workspaceOwner = owner,
            serverConnectionRegistry = get(),
        )
    }
}

val allModules = listOf(
    appModule,
    networkModule,
    viewModelModule
)

internal fun activeServerApiProvider(registry: ServerConnectionRegistry): ActiveServerApiProvider =
    ActiveServerApiProvider { serverRef, generation ->
        registry.api(serverRef, generation) ?: throw StaleWorkspaceClientException(
            "No connected API for workspace server ${serverRef.endpointKey} generation=${generation.value}",
        )
    }

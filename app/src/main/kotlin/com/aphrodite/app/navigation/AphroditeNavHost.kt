package com.aphrodite.app.navigation

import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.aphrodite.app.AppViewModel
import com.aphrodite.app.BuildConfig
import com.aphrodite.core.adaptive.AphroditeNavigationScaffold
import com.aphrodite.core.adaptive.DeviceProfile
import com.aphrodite.core.adaptive.LocalDeviceProfile
import com.aphrodite.core.database.entity.UserRole
import com.aphrodite.core.datastore.AppPreferences
import com.aphrodite.designsystem.components.AphroditeTopBar
import com.aphrodite.designsystem.theme.AphroditeThemes
import com.aphrodite.feature.admin.AdminScreen
import com.aphrodite.feature.admin.AdminViewModel
import com.aphrodite.feature.auth.AccountSecurityUiState
import com.aphrodite.feature.auth.AuthViewModel
import com.aphrodite.feature.calendar.CalendarScreen
import com.aphrodite.feature.calendar.CalendarViewModel
import com.aphrodite.feature.chat.ChatScreen
import com.aphrodite.feature.chat.ChatViewModel
import com.aphrodite.feature.compare.CompareScreen
import com.aphrodite.feature.compare.CompareViewModel
import com.aphrodite.feature.contacts.ContactsScreen
import com.aphrodite.feature.contacts.ContactsViewModel
import com.aphrodite.feature.cookbook.CookbookScreen
import com.aphrodite.feature.cookbook.CookbookViewModel
import com.aphrodite.feature.documents.DocumentsScreen
import com.aphrodite.feature.documents.DocumentsViewModel
import com.aphrodite.feature.email.EmailScreen
import com.aphrodite.feature.email.EmailViewModel
import com.aphrodite.feature.gallery.GalleryScreen
import com.aphrodite.feature.gallery.GalleryViewModel
import com.aphrodite.feature.memory.MemoryScreen
import com.aphrodite.feature.memory.MemoryViewModel
import com.aphrodite.feature.notes.NotesScreen
import com.aphrodite.feature.notes.NotesViewModel
import com.aphrodite.feature.research.ResearchScreen
import com.aphrodite.feature.research.ResearchViewModel
import com.aphrodite.feature.search.SearchScreen
import com.aphrodite.feature.search.SearchViewModel
import com.aphrodite.feature.settings.AppearanceHandlers
import com.aphrodite.feature.settings.AppearanceState
import com.aphrodite.feature.settings.BuildInfo
import com.aphrodite.feature.settings.McpHandlers
import com.aphrodite.feature.settings.PresetsHandlers
import com.aphrodite.feature.settings.SecurityHandlers
import com.aphrodite.feature.settings.SecurityState
import com.aphrodite.feature.settings.ServicesHandlers
import com.aphrodite.feature.settings.SettingsCategory
import com.aphrodite.feature.settings.SettingsScreen
import com.aphrodite.feature.settings.SettingsViewModel
import com.aphrodite.feature.skills.SkillsScreen
import com.aphrodite.feature.skills.SkillsViewModel
import com.aphrodite.feature.speech.SpeechScreen
import com.aphrodite.feature.speech.SpeechViewModel
import com.aphrodite.feature.tasks.TasksScreen
import com.aphrodite.feature.tasks.TasksViewModel
import com.aphrodite.feature.tools.ToolsScreen
import com.aphrodite.feature.tools.ToolsViewModel

/** Hosts the navigation graph inside the adaptive shell. */
@Composable
fun AphroditeNavHost(
    viewModel: AppViewModel,
    authViewModel: AuthViewModel,
    biometricAvailable: Boolean = false,
    chatViewModel: ChatViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel = hiltViewModel(),
    notesViewModel: NotesViewModel = hiltViewModel(),
    tasksViewModel: TasksViewModel = hiltViewModel(),
    calendarViewModel: CalendarViewModel = hiltViewModel(),
    contactsViewModel: ContactsViewModel = hiltViewModel(),
    emailViewModel: EmailViewModel = hiltViewModel(),
    documentsViewModel: DocumentsViewModel = hiltViewModel(),
    memoryViewModel: MemoryViewModel = hiltViewModel(),
    skillsViewModel: SkillsViewModel = hiltViewModel(),
    searchViewModel: SearchViewModel = hiltViewModel(),
    speechViewModel: SpeechViewModel = hiltViewModel(),
    compareViewModel: CompareViewModel = hiltViewModel(),
    researchViewModel: ResearchViewModel = hiltViewModel(),
    toolsViewModel: ToolsViewModel = hiltViewModel(),
    adminViewModel: AdminViewModel = hiltViewModel(),
    galleryViewModel: GalleryViewModel = hiltViewModel(),
    cookbookViewModel: CookbookViewModel = hiltViewModel(),
) {
    val preferences by viewModel.state.collectAsStateWithLifecycle()
    val authState by authViewModel.state.collectAsStateWithLifecycle()
    val securityUiState by authViewModel.security.collectAsStateWithLifecycle()
    val chatState by chatViewModel.state.collectAsStateWithLifecycle()
    val servicesState by settingsViewModel.services.collectAsStateWithLifecycle()
    val presetsState by settingsViewModel.presets.collectAsStateWithLifecycle()
    val mcpState by settingsViewModel.mcpState.collectAsStateWithLifecycle()
    val notesState by notesViewModel.state.collectAsStateWithLifecycle()
    val tasksState by tasksViewModel.state.collectAsStateWithLifecycle()
    val calendarState by calendarViewModel.state.collectAsStateWithLifecycle()
    val contactsState by contactsViewModel.state.collectAsStateWithLifecycle()
    val emailState by emailViewModel.state.collectAsStateWithLifecycle()
    val documentsState by documentsViewModel.state.collectAsStateWithLifecycle()
    val memoryState by memoryViewModel.state.collectAsStateWithLifecycle()
    val skillsState by skillsViewModel.state.collectAsStateWithLifecycle()
    val searchState by searchViewModel.state.collectAsStateWithLifecycle()
    val speechState by speechViewModel.state.collectAsStateWithLifecycle()
    val compareState by compareViewModel.state.collectAsStateWithLifecycle()
    val researchState by researchViewModel.state.collectAsStateWithLifecycle()
    val toolsState by toolsViewModel.state.collectAsStateWithLifecycle()
    val adminState by adminViewModel.state.collectAsStateWithLifecycle()
    val galleryState by galleryViewModel.state.collectAsStateWithLifecycle()
    val cookbookState by cookbookViewModel.state.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route ?: Routes.CHAT
    val profile = LocalDeviceProfile.current
    val context = LocalContext.current

    // Providers first: on a fresh install, configuring one is the only thing that matters.
    var settingsCategory by rememberSaveable { mutableStateOf(SettingsCategory.Services) }

    val isAdmin = authState.activeProfile?.role == UserRole.Owner || authState.activeProfile == null
    val destinations = remember(isAdmin) { destinationsFor(isAdmin = isAdmin) }
    val buildInfo = remember(context, isAdmin) { collectBuildInfo(isAdmin) }

    fun navigateTo(route: String) {
        if (route != currentRoute) {
            navController.navigate(route) {
                launchSingleTop = true
                restoreState = true
            }
        }
    }

    AphroditeNavigationScaffold(
        destinations = destinations,
        selectedRoute = currentRoute,
        onNavigate = { route ->
            val target = when (route) {
                Routes.THEMES -> {
                    settingsCategory = SettingsCategory.Appearance
                    Routes.SETTINGS
                }
                else -> route
            }
            navigateTo(target)
        },
        appTitle = "Aphrodite",
        topBar = { openNavigation ->
            AphroditeTopBar(
                title = titleFor(currentRoute),
                showMenuButton = profile == DeviceProfile.Phone,
                onMenuClick = openNavigation,
            )
        },
    ) {
        NavHost(
            navController = navController,
            startDestination = Routes.CHAT,
            modifier = Modifier.fillMaxSize(),
        ) {
            composable(Routes.CHAT) {
                val chatAttachmentPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri -> uri?.let(chatViewModel::attachFile) }
                ChatScreen(
                    state = chatState,
                    onSelectSession = chatViewModel::selectSession,
                    onNewSession = chatViewModel::newSession,
                    onDeleteSession = chatViewModel::deleteSession,
                    onSearchChange = chatViewModel::onSearchChange,
                    onInputChange = chatViewModel::onInputChange,
                    onSend = chatViewModel::send,
                    onStop = chatViewModel::stopStreaming,
                    onDismissError = chatViewModel::dismissError,
                    onOpenProviders = {
                        settingsCategory = SettingsCategory.Services
                        navigateTo(Routes.SETTINGS)
                    },
                    onToggleModelPicker = chatViewModel::toggleModelPicker,
                    onModelQueryChange = chatViewModel::onModelQueryChange,
                    onSelectModel = chatViewModel::selectModel,
                    onAttachFile = { chatAttachmentPicker.launch(arrayOf("image/*", "text/*", "application/pdf", "*/*")) },
                    onRemoveAttachment = chatViewModel::removeAttachment,
                    onToggleDictation = chatViewModel::toggleDictation,
                )
            }
            composable(Routes.CALENDAR) {
                val icsImportPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri -> uri?.let(calendarViewModel::importIcs) }
                val icsExportPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/calendar"),
                ) { uri -> uri?.let(calendarViewModel::exportIcs) }
                CalendarScreen(
                    state = calendarState,
                    onPreviousMonth = calendarViewModel::previousMonth,
                    onNextMonth = calendarViewModel::nextMonth,
                    onSelectDay = calendarViewModel::selectDay,
                    onAdd = calendarViewModel::startAdd,
                    onEdit = calendarViewModel::startEdit,
                    onDelete = calendarViewModel::delete,
                    onDraftChange = calendarViewModel::onDraftChange,
                    onCancelEdit = calendarViewModel::cancelEdit,
                    onSave = calendarViewModel::save,
                    onToggleSyncPanel = calendarViewModel::toggleSyncPanel,
                    onSyncAll = calendarViewModel::syncAll,
                    onAddAccount = calendarViewModel::startAddAccount,
                    onAccountDraftChange = calendarViewModel::onAccountDraftChange,
                    onCancelAccountDraft = calendarViewModel::cancelAccountDraft,
                    onSaveAccount = calendarViewModel::saveAccount,
                    onSyncAccount = calendarViewModel::syncAccount,
                    onDeleteAccount = calendarViewModel::deleteAccount,
                    onImportIcs = { icsImportPicker.launch(arrayOf("text/calendar", "*/*")) },
                    onExportIcs = { icsExportPicker.launch("aphrodite-calendar.ics") },
                    onDismissError = calendarViewModel::dismissError,
                )
            }
            composable(Routes.COOKBOOK) {
                val picker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri -> uri?.let { cookbookViewModel.importFrom(it, null) } }
                CookbookScreen(
                    state = cookbookState,
                    onUrlChange = cookbookViewModel::onUrlChange,
                    onAdd = cookbookViewModel::addFromUrl,
                    onImport = { picker.launch(arrayOf("*/*")) },
                    onDelete = cookbookViewModel::delete,
                    onCancelDownload = cookbookViewModel::cancelDownload,
                    onDismissError = cookbookViewModel::dismissError,
                    onDismissNotice = cookbookViewModel::dismissNotice,
                )
            }
            composable(Routes.GALLERY) {
                val permissionLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.RequestPermission(),
                ) { granted -> galleryViewModel.onPermissionResult(granted) }
                GalleryScreen(
                    state = galleryState,
                    onQueryChange = galleryViewModel::onQueryChange,
                    onOpen = galleryViewModel::open,
                    onClose = galleryViewModel::close,
                    onDelete = galleryViewModel::delete,
                    onPermissionResult = galleryViewModel::onPermissionResult,
                    onRefresh = galleryViewModel::refresh,
                    onDismissError = galleryViewModel::dismissError,
                    onPermissionRequest = { permissionLauncher.launch(galleryViewModel.requiredPermission()) },
                    onEdit = galleryViewModel::startEditing,
                    onCloseEditor = galleryViewModel::stopEditing,
                )
            }
            composable(Routes.COMPARE) {
                CompareScreen(
                    state = compareState,
                    onPromptChange = compareViewModel::onPromptChange,
                    onToggleModel = compareViewModel::toggleModel,
                    onToggleBlindMode = compareViewModel::toggleBlindMode,
                    onVote = compareViewModel::vote,
                    onReveal = compareViewModel::reveal,
                    onResetScoreboard = compareViewModel::resetScoreboard,
                    onRun = compareViewModel::run,
                    onClear = compareViewModel::clearResults,
                    onDismissError = compareViewModel::dismissError,
                )
            }
            composable(Routes.RESEARCH) {
                ResearchScreen(
                    state = researchState,
                    onQueryChange = researchViewModel::onQueryChange,
                    onSourceCountChange = researchViewModel::onSourceCountChange,
                    onSelectModel = researchViewModel::selectModel,
                    onRun = researchViewModel::run,
                    onStop = researchViewModel::stop,
                    onSaveToDocuments = researchViewModel::saveToDocuments,
                    onSaveToNotes = researchViewModel::saveToNotes,
                    onDismiss = researchViewModel::dismissNotice,
                )
            }
            composable(Routes.TOOLS) {
                ToolsScreen(
                    state = toolsState,
                    onQueryChange = toolsViewModel::onQueryChange,
                    onSelect = toolsViewModel::select,
                    onClearSelection = toolsViewModel::clearSelection,
                    onRefresh = toolsViewModel::refresh,
                    onArgumentsChange = toolsViewModel::onArgumentsChange,
                    onRun = toolsViewModel::runSelected,
                    onBraveKeyChange = toolsViewModel::onBraveKeyChange,
                    onSaveBraveKey = toolsViewModel::saveBraveKey,
                    onClearBraveKey = toolsViewModel::clearBraveKey,
                    onDismiss = toolsViewModel::dismiss,
                )
            }
            composable(Routes.ADMIN) {
                val backupExportPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("application/json"),
                ) { uri -> uri?.let(adminViewModel::exportBackup) }
                val backupImportPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri -> uri?.let(adminViewModel::importBackup) }
                AdminScreen(
                    state = adminState,
                    onRefresh = adminViewModel::refreshDiagnostics,
                    onExportBackup = { backupExportPicker.launch("aphrodite-backup.json") },
                    onImportBackup = { backupImportPicker.launch(arrayOf("application/json", "*/*")) },
                    onStartAddProfile = adminViewModel::startAddProfile,
                    onNewProfileChange = adminViewModel::onNewProfileChange,
                    onCancelAddProfile = adminViewModel::cancelAddProfile,
                    onCreateProfile = adminViewModel::createProfile,
                    onToggleRole = adminViewModel::toggleRole,
                    onDeleteProfile = adminViewModel::deleteProfile,
                    onLockNow = adminViewModel::lockNow,
                    onRequestClearSecrets = adminViewModel::requestClearSecrets,
                    onCancelClearSecrets = adminViewModel::cancelClearSecrets,
                    onConfirmClearSecrets = adminViewModel::confirmClearSecrets,
                    onDismiss = adminViewModel::dismiss,
                )
            }
            composable(Routes.SPEECH) {
                SpeechScreen(
                    state = speechState,
                    onSpeakRepliesChange = speechViewModel::onSpeakRepliesChange,
                    onVoiceSelected = speechViewModel::onVoiceSelected,
                    onRateChange = speechViewModel::onRateChange,
                    onPitchChange = speechViewModel::onPitchChange,
                    onPreview = speechViewModel::preview,
                    onStopSpeaking = speechViewModel::stopSpeaking,
                    onToggleDictation = speechViewModel::toggleDictation,
                    onDismissError = speechViewModel::dismissError,
                )
            }
            composable(Routes.SEARCH) {
                SearchScreen(
                    state = searchState,
                    onQueryChange = searchViewModel::onQueryChange,
                    onSelectHit = { hit ->
                        when (hit.kind) {
                            "chat" -> {
                                chatViewModel.selectSession(hit.id)
                                navigateTo(Routes.CHAT)
                            }
                            "note" -> {
                                notesViewModel.edit(hit.id)
                                navigateTo(Routes.NOTES)
                            }
                            "document" -> {
                                documentsViewModel.select(hit.id)
                                navigateTo(Routes.DOCUMENTS)
                            }
                            "memory" -> {
                                memoryViewModel.onQueryChange(hit.title)
                                navigateTo(Routes.MEMORY)
                            }
                            "contact" -> {
                                contactsViewModel.startEdit(hit.id)
                                navigateTo(Routes.CONTACTS)
                            }
                        }
                    },
                    onClear = searchViewModel::clear,
                    onDismissError = searchViewModel::dismissError,
                )
            }
            composable(Routes.SKILLS) {
                SkillsScreen(
                    state = skillsState,
                    onAdd = skillsViewModel::startAdd,
                    onEdit = skillsViewModel::startEdit,
                    onDraftChange = skillsViewModel::onDraftChange,
                    onCancelEdit = skillsViewModel::cancelEdit,
                    onSave = skillsViewModel::save,
                    onToggleEnabled = skillsViewModel::toggleEnabled,
                    onDelete = skillsViewModel::delete,
                    onDismissError = skillsViewModel::dismissError,
                )
            }
            composable(Routes.MEMORY) {
                MemoryScreen(
                    state = memoryState,
                    onQueryChange = memoryViewModel::onQueryChange,
                    onAdd = memoryViewModel::startAdd,
                    onCancelAdd = memoryViewModel::cancelAdd,
                    onDraftChange = memoryViewModel::onDraftChange,
                    onCategoryChange = memoryViewModel::onCategoryChange,
                    onSave = memoryViewModel::save,
                    onTogglePin = memoryViewModel::togglePin,
                    onDelete = memoryViewModel::delete,
                    onDismissError = memoryViewModel::dismissError,
                )
            }
            composable(Routes.DOCUMENTS) {
                val docPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri -> uri?.let(documentsViewModel::importFile) }
                DocumentsScreen(
                    state = documentsState,
                    onAdd = documentsViewModel::startAdd,
                    onImport = {
                        docPicker.launch(
                            arrayOf(
                                "text/*",
                                "application/pdf",
                                "application/json",
                                "application/xml",
                                "application/epub+zip",
                                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                                "application/vnd.oasis.opendocument.text",
                                "*/*",
                            ),
                        )
                    },
                    onSelect = documentsViewModel::select,
                    onEdit = documentsViewModel::startEdit,
                    onCloseDetail = documentsViewModel::clearSelection,
                    onDraftChange = documentsViewModel::onDraftChange,
                    onCancelAdd = documentsViewModel::cancelAdd,
                    onSave = documentsViewModel::save,
                    onReindex = documentsViewModel::reindex,
                    onReindexAll = documentsViewModel::reindexAll,
                    onDelete = documentsViewModel::delete,
                    onToggleEmbeddingSettings = documentsViewModel::toggleEmbeddingSettings,
                    onEmbeddingModelChange = documentsViewModel::setEmbeddingModel,
                    onEmbeddingEndpointChange = documentsViewModel::setEmbeddingEndpoint,
                    onDismiss = documentsViewModel::dismiss,
                )
            }
            composable(Routes.EMAIL) {
                EmailScreen(
                    state = emailState,
                    onAddAccount = emailViewModel::startAddAccount,
                    onEditAccount = emailViewModel::startEditAccount,
                    onDeleteAccount = emailViewModel::deleteAccount,
                    onSelectAccount = emailViewModel::selectAccount,
                    onSelectFolder = emailViewModel::selectFolder,
                    onDraftChange = emailViewModel::onDraftChange,
                    onCancelDraft = emailViewModel::cancelDraft,
                    onTest = emailViewModel::testConnection,
                    onSaveAccount = emailViewModel::saveAccount,
                    onOpenMessage = emailViewModel::open,
                    onCloseMessage = emailViewModel::closeMessage,
                    onCompose = { emailViewModel.startCompose() },
                    onReply = { body -> emailViewModel.startCompose(body) },
                    onComposeChange = emailViewModel::onComposeChange,
                    onCancelCompose = emailViewModel::cancelCompose,
                    onSend = emailViewModel::send,
                    onRefresh = {
                        emailState.activeAccount?.let { emailViewModel.loadMessages(it.id, emailState.folder) }
                    },
                    onDismiss = emailViewModel::dismiss,
                )
            }
            composable(Routes.CONTACTS) {
                val vcfImportPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument(),
                ) { uri -> uri?.let(contactsViewModel::importVcf) }
                val vcfExportPicker = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/vcard"),
                ) { uri -> uri?.let(contactsViewModel::exportVcf) }
                ContactsScreen(
                    state = contactsState,
                    onQueryChange = contactsViewModel::onQueryChange,
                    onAdd = contactsViewModel::startAdd,
                    onEdit = contactsViewModel::startEdit,
                    onDelete = contactsViewModel::delete,
                    onDraftChange = contactsViewModel::onDraftChange,
                    onCancelEdit = contactsViewModel::cancelEdit,
                    onSave = contactsViewModel::save,
                    onOpenCardDav = contactsViewModel::openCardDavSettings,
                    onSyncCardDav = contactsViewModel::syncCardDav,
                    onCardDavDraftChange = contactsViewModel::onCardDavDraftChange,
                    onCancelCardDav = contactsViewModel::cancelCardDavSettings,
                    onSaveCardDav = contactsViewModel::saveCardDavAndSync,
                    onClearCardDav = contactsViewModel::clearCardDav,
                    onImportVcf = { vcfImportPicker.launch(arrayOf("text/vcard", "text/x-vcard", "*/*")) },
                    onExportVcf = { vcfExportPicker.launch("aphrodite-contacts.vcf") },
                    onDismissError = contactsViewModel::dismissError,
                )
            }
            composable(Routes.TASKS) {
                TasksScreen(
                    state = tasksState,
                    onAdd = tasksViewModel::startAdd,
                    onEdit = tasksViewModel::startEdit,
                    onDelete = tasksViewModel::delete,
                    onToggleEnabled = tasksViewModel::setEnabled,
                    onRun = tasksViewModel::run,
                    onDraftChange = tasksViewModel::onDraftChange,
                    onCancelEdit = tasksViewModel::cancelEdit,
                    onSave = tasksViewModel::save,
                    onDismiss = tasksViewModel::dismiss,
                )
            }
            composable(Routes.NOTES) {
                NotesScreen(
                    state = notesState,
                    onQueryChange = notesViewModel::onQueryChange,
                    onToggleArchived = notesViewModel::toggleArchivedView,
                    onNewNote = notesViewModel::newNote,
                    onNewChecklist = notesViewModel::newChecklist,
                    onEdit = notesViewModel::edit,
                    onDelete = notesViewModel::delete,
                    onTogglePin = notesViewModel::togglePinned,
                    onSetArchived = notesViewModel::setArchived,
                    onCloseEditor = notesViewModel::closeEditor,
                    onTitleChange = notesViewModel::onTitleChange,
                    onBodyChange = notesViewModel::onBodyChange,
                    onColorChange = notesViewModel::onColorChange,
                    onReminderChange = notesViewModel::onReminderChange,
                    onTogglePinnedDraft = notesViewModel::togglePinned,
                    onToggleArchivedDraft = notesViewModel::toggleArchived,
                    onAddItem = notesViewModel::addItem,
                    onUpdateItem = notesViewModel::updateItem,
                    onToggleItem = notesViewModel::toggleItem,
                    onRemoveItem = notesViewModel::removeItem,
                    onSave = notesViewModel::save,
                )
            }
            composable(Routes.SETTINGS) {
                SettingsScreen(
                    state = preferences.toAppearanceState(),
                    handlers = viewModel.toAppearanceHandlers(),
                    themes = AphroditeThemes.all,
                    selected = settingsCategory,
                    onSelect = { settingsCategory = it },
                    buildInfo = buildInfo,
                    servicesState = servicesState,
                    servicesHandlers = settingsViewModel.toServicesHandlers(),
                    presetsState = presetsState,
                    presetsHandlers = settingsViewModel.toPresetsHandlers(),
                    mcpState = mcpState,
                    mcpHandlers = settingsViewModel.toMcpHandlers(),
                    securityState = securityUiState.toSecurityState(biometricAvailable),
                    securityHandlers = authViewModel.toSecurityHandlers(),
                )
            }
        }
    }
}

/** Wires the providers panel's callbacks to its view model. */
private fun SettingsViewModel.toServicesHandlers(): ServicesHandlers = ServicesHandlers(
    onStartAdd = ::startAdd,
    onStartEdit = ::startEdit,
    onDraftChange = ::onDraftChange,
    onCancelEdit = ::cancelEdit,
    onSave = ::save,
    onDelete = ::delete,
    onToggleEnabled = ::toggleEnabled,
    onRefreshModels = ::refreshModels,
    onSelectModels = ::selectModels,
    onToggleFavourite = ::toggleFavourite,
    onModelQueryChange = ::onModelQueryChange,
)

/** Wires the presets panel's callbacks to its view model. */
private fun SettingsViewModel.toPresetsHandlers(): PresetsHandlers = PresetsHandlers(
    onActivate = ::activatePreset,
    onEdit = ::editPreset,
    onAdd = ::addPreset,
    onChange = ::onPresetDraftChange,
    onCancel = ::cancelPresetEdit,
    onSave = ::savePreset,
    onDelete = ::deletePreset,
)

/** Wires the MCP panel's callbacks to its view model. */
private fun SettingsViewModel.toMcpHandlers(): McpHandlers = McpHandlers(
    onAdd = ::startAddMcpServer,
    onChange = ::onMcpDraftChange,
    onCancel = ::cancelMcpEdit,
    onSave = ::saveMcpServer,
    onDelete = ::deleteMcpServer,
    onToggle = ::toggleMcpServer,
    onRefresh = ::refreshMcpServer,
    onToggleExpanded = ::toggleMcpExpanded,
)

private fun AccountSecurityUiState.toSecurityState(biometricAvailable: Boolean): SecurityState =
    SecurityState(
        username = username,
        displayName = displayName,
        roleLabel = roleLabel,
        totpEnabled = totpEnabled,
        biometricEnabled = biometricEnabled,
        biometricAvailable = biometricAvailable,
        enrolmentSecret = enrolmentSecret,
        enrolmentUri = enrolmentUri,
        enrolmentConfirmCode = enrolmentConfirmCode,
        visibleBackupCodes = visibleBackupCodes,
        disableTotpPassword = disableTotpPassword,
        currentPassword = currentPassword,
        newPassword = newPassword,
        confirmNewPassword = confirmNewPassword,
        error = error,
        notice = notice,
    )

private fun AuthViewModel.toSecurityHandlers(): SecurityHandlers = SecurityHandlers(
    onSetBiometric = ::setBiometricEnabled,
    onStartTotpEnrolment = ::startTotpEnrolment,
    onEnrolmentCodeChange = ::onEnrolmentCodeChange,
    onConfirmTotp = ::confirmTotpEnrolment,
    onCancelTotp = ::cancelTotpEnrolment,
    onRegenerateBackupCodes = ::regenerateBackupCodes,
    onDisableTotpPasswordChange = ::onDisableTotpPasswordChange,
    onDisableTotp = ::disableTotp,
    onCurrentPasswordChange = ::onCurrentPasswordChange,
    onNewPasswordChange = ::onNewPasswordChange,
    onConfirmNewPasswordChange = ::onConfirmNewPasswordChange,
    onChangePassword = ::changePassword,
    onSignOut = ::signOut,
    onDismiss = ::dismissSecurityMessage,
)

private fun titleFor(route: String): String = when (route) {
    Routes.CHAT -> "Chats"
    Routes.EMAIL -> "Email"
    Routes.NOTES -> "Notes"
    Routes.TASKS -> "Tasks"
    Routes.CALENDAR -> "Calendar"
    Routes.CONTACTS -> "Contacts"
    Routes.DOCUMENTS -> "Documents"
    Routes.GALLERY -> "Gallery"
    Routes.MEMORY -> "Memory"
    Routes.SKILLS -> "Skills"
    Routes.RESEARCH -> "Research"
    Routes.COMPARE -> "Compare"
    Routes.COOKBOOK -> "Cookbook"
    Routes.SEARCH -> "Search"
    Routes.SPEECH -> "Speech"
    Routes.TOOLS -> "Tools"
    Routes.SETTINGS -> "Settings"
    Routes.THEMES -> "Themes"
    Routes.ADMIN -> "Admin"
    else -> "Aphrodite"
}

private fun collectBuildInfo(isAdmin: Boolean): BuildInfo = BuildInfo(
    versionName = BuildConfig.VERSION_NAME,
    versionCode = BuildConfig.VERSION_CODE,
    applicationId = BuildConfig.APPLICATION_ID,
    deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
    androidRelease = Build.VERSION.RELEASE,
    apiLevel = Build.VERSION.SDK_INT,
    isAdmin = isAdmin,
)

/** Copies the stored preferences into the shape the appearance panel renders. */
private fun AppPreferences.toAppearanceState(): AppearanceState = AppearanceState(
    themeId = themeId,
    followSystemTheme = followSystemTheme,
    layoutMode = layoutMode,
    fontId = fontId,
    densityId = densityId,
    backgroundPatternOverride = backgroundPatternOverride,
    showBackgroundPattern = showBackgroundPattern,
    backgroundAnimationEnabled = backgroundAnimationEnabled,
    effectIntensity = effectIntensity,
    effectSpeed = effectSpeed,
    effectSize = effectSize,
    reduceMotion = reduceMotion,
    textScale = textScale,
)

/** Wires the appearance panel's callbacks to the view model. */
private fun AppViewModel.toAppearanceHandlers(): AppearanceHandlers = AppearanceHandlers(
    setTheme = ::setTheme,
    setFollowSystemTheme = ::setFollowSystemTheme,
    setLayoutMode = ::setLayoutMode,
    setFont = ::setFont,
    setDensity = ::setDensity,
    setBackgroundPattern = ::setBackgroundPattern,
    setShowBackgroundPattern = ::setShowBackgroundPattern,
    setBackgroundAnimation = ::setBackgroundAnimation,
    setEffectIntensity = ::setEffectIntensity,
    setEffectSpeed = ::setEffectSpeed,
    setEffectSize = ::setEffectSize,
    setReduceMotion = ::setReduceMotion,
    setTextScale = ::setTextScale,
    reset = ::resetAppearance,
)

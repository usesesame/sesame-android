package app.usesesame.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.autofill.AutofillManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.usesesame.android.ui.SesameAppTheme
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.ui.BackupsRoute
import app.usesesame.android.ui.BackupsViewModel
import app.usesesame.android.ui.AppSettingsRoute
import app.usesesame.android.ui.BringVaultScreen
import app.usesesame.android.ui.CodesScreen
import app.usesesame.android.ui.CodesViewModel
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.Destination
import app.usesesame.android.ui.GeneratorScreen
import app.usesesame.android.ui.GeneratorViewModel
import app.usesesame.android.ui.UnlockScreen
import app.usesesame.android.ui.WelcomeScreen
import app.usesesame.android.ui.HealthRoute
import app.usesesame.android.ui.ImportRoute
import app.usesesame.android.ui.ImportViewModel
import app.usesesame.android.ui.ItemDetailRoute
import app.usesesame.android.ui.ItemEditorRoute
import app.usesesame.android.ui.ItemEditorViewModel
import app.usesesame.android.ui.KindChooserScreen
import app.usesesame.android.ui.FoldersRoute
import app.usesesame.android.ui.FolderPickerRoute
import app.usesesame.android.ui.HistoryRoute
import app.usesesame.android.ui.NavigationViewModel
import app.usesesame.android.ui.Screen
import app.usesesame.android.ui.TrashRoute
import app.usesesame.android.ui.KitFile
import app.usesesame.android.ui.MainFrame
import app.usesesame.android.ui.PasswordChangeRoute
import app.usesesame.android.ui.PasswordChangeViewModel
import app.usesesame.android.ui.RecoveryReplacementViewModel
import app.usesesame.android.ui.RecoveryReplacementRoute
import app.usesesame.android.ui.RemoveVaultRoute
import app.usesesame.android.ui.RemoveVaultStage
import app.usesesame.android.ui.RemoveVaultViewModel
import app.usesesame.android.ui.PasswordScreen
import app.usesesame.android.ui.PcLinkRoute
import app.usesesame.android.ui.PcLinkViewModel
import app.usesesame.android.ui.SettingsScreen
import app.usesesame.android.ui.SyncRoute
import app.usesesame.android.ui.SyncViewModel
import app.usesesame.android.ui.SetupCheckingScreen
import app.usesesame.android.ui.SetupDoneAction
import app.usesesame.android.ui.SetupRoute
import app.usesesame.android.ui.SetupViewModel
import app.usesesame.android.ui.VaultScreen
import app.usesesame.android.ui.VaultViewModel
import app.usesesame.android.ui.applySecureWindow
import app.usesesame.android.ui.endAutofillSession
import app.usesesame.android.ui.rememberPasswordInput
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySecureWindow(hideOverlays = false)
        setContent {
            SesameAppTheme(this) {
                MainRoot()
            }
        }
    }

    override fun onPause() {
        endAutofillSession()
        super.onPause()
    }

    override fun onUserInteraction() {
        super.onUserInteraction()
        applicationContext.sesame.sessions.onUserInteraction()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applicationContext.sesame.clipboard.settle(windowFocused = true)
    }

    override fun finish() {
        endAutofillSession()
        super.finish()
    }
}

private val destinationSaver = Saver<Destination, String>(
    save = { it.name },
    restore = { Destination.valueOf(it) },
)

private fun errorKind(error: Throwable): VaultErrorKind =
    (error as? VaultException)?.kind ?: VaultErrorKind.Internal

@Composable
private fun MainRoot() {
    val context = LocalContext.current
    val app = context.sesame
    val scope = rememberCoroutineScope()
    var hasVault by remember { mutableStateOf(app.repository.hasVault()) }
    var unlocked by remember { mutableStateOf(app.sessions.isUnlocked()) }
    var autofillSelected by remember { mutableStateOf(false) }
    var pickedFile by remember { mutableStateOf<Uri?>(null) }
    var destination by rememberSaveable(stateSaver = destinationSaver) { mutableStateOf(Destination.Vault) }
    var generatorOpen by rememberSaveable { mutableStateOf(false) }
    var importOpen by rememberSaveable { mutableStateOf(false) }
    var backupsOpen by rememberSaveable { mutableStateOf(false) }
    var syncOpen by rememberSaveable { mutableStateOf(false) }
    var pcLinkOpen by rememberSaveable { mutableStateOf(false) }
    var bringVaultOpen by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var recoveryUnlock by remember { mutableStateOf(false) }
    val password = rememberPasswordInput()
    val setup: SetupViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SetupViewModel(app.repository, app.sessions, HandlerSearchScheduler()) }
        },
    )

    val passwordChange: PasswordChangeViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                PasswordChangeViewModel(
                    app.repository,
                    app.sessions,
                    HandlerSearchScheduler(),
                    inSync = app.sync::isJoined,
                )
            }
        },
    )
    val pcLink: PcLinkViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                PcLinkViewModel(app.pcLink, app.sessions, app.repository, HandlerSearchScheduler())
            }
        },
    )

    fun refreshStatus() {
        unlocked = app.sessions.isUnlocked()
        hasVault = app.repository.hasVault()
        val manager = context.getSystemService(AutofillManager::class.java)
        autofillSelected = manager?.hasEnabledAutofillServices() == true
    }

    fun openAutofillSettings() {
        val intent = Intent(
            Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
            Uri.fromParts("package", context.packageName, null),
        )
        try {
            context.startActivity(intent)
            settingsError = null
        } catch (_: ActivityNotFoundException) {
            settingsError = Copy.AUTOFILL_SETTINGS_UNAVAILABLE
        }
    }

    DisposableEffect(app) {
        val remove = app.sessions.addLockListener {
            unlocked = false
            hasVault = app.repository.hasVault()
            recoveryUnlock = false
            destination = Destination.Vault
            generatorOpen = false
            importOpen = false
            backupsOpen = false
            syncOpen = false
            pcLinkOpen = false
            bringVaultOpen = false
        }
        onDispose { remove() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshStatus() }
    LaunchedEffect(setup.step) { refreshStatus() }
    LaunchedEffect(unlocked, setup.step) {
        if (unlocked && setup.step == null) setup.inspect()
    }
    LaunchedEffect(setup.syncKitWaiting) {
        if (setup.syncKitWaiting) {
            bringVaultOpen = false
            destination = Destination.Vault
            syncOpen = true
        }
    }
    LaunchedEffect(pcLink.firstImportComplete) {
        if (pcLink.firstImportComplete) {
            pcLinkOpen = false
            hasVault = app.repository.hasVault()
            unlocked = app.sessions.isUnlocked()
            pcLink.consumeFirstImportComplete()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pickedFile = uri
            error = null
            password.clear()
        }
    }

    val kitSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(KitFile.MIME_TYPE),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        setup.saveKit { bytes ->
            val stream = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
            stream.use { it.write(bytes) }
        }
    }
    BackHandler(enabled = setup.step != null) { setup.back() }

    fun unlock(bytes: ByteArray) {
        scope.launch {
            try {
                withContext(Dispatchers.Default) { app.sessions.unlock(app.repository.vaultPath, bytes) }
                unlocked = true
                error = null
            } catch (failure: Exception) {
                error = Copy.errorMessage(errorKind(failure))
            } finally {
                busy = false
            }
        }
    }

    fun unlockWithRecovery(bytes: ByteArray) {
        val held = bytes.copyOf()
        scope.launch {
            try {
                val epoch = withContext(Dispatchers.Default) { app.sessions.unlockRecovery(app.repository.vaultPath, bytes) }
                app.sessions.withSessionAtEpoch(epoch) {
                    passwordChange.beginRecovery(held.copyOf())
                        recoveryUnlock = false
                    unlocked = true
                    error = null
                }
            } catch (failure: Exception) {
                error = Copy.errorMessage(errorKind(failure))
            } finally {
                held.fill(0)
                busy = false
            }
        }
    }

    val removeVault: RemoveVaultViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                RemoveVaultViewModel(app.sessions, HandlerSearchScheduler(), app.repository::hasVault) { vaultId ->
                    app.pcLink.forgetVault(vaultId)
                }
            }
        },
    )
    LaunchedEffect(removeVault.done) { if (removeVault.done) refreshStatus() }
    val removalResultShown = removeVault.done.not() &&
        (removeVault.stage == RemoveVaultStage.Removed || removeVault.stage == RemoveVaultStage.Stopped)

    when {
        removalResultShown -> RemoveVaultRoute(
            model = removeVault,
            onClose = {},
            onRemoved = { refreshStatus() },
        )

        pcLinkOpen && !unlocked -> PcLinkRoute(
            model = pcLink,
            onClose = { pcLinkOpen = false },
            firstImport = !hasVault,
        )

        setup.step != null -> SetupRoute(
            model = setup,
            autofillSelected = autofillSelected,
            onSaveKit = { kitSaver.launch(KitFile.NAME) },
            onDoneAction = { action ->
                destination = Destination.Vault
                when (action) {
                    SetupDoneAction.Import -> importOpen = true
                    SetupDoneAction.Autofill -> openAutofillSettings()
                    SetupDoneAction.Backups -> backupsOpen = true
                    SetupDoneAction.Sync -> syncOpen = true
                }
            },
        )

        unlocked && !setup.inspected -> SetupCheckingScreen()

        unlocked -> UnlockedRoot(
            destination = destination,
            passwordChange = passwordChange,
            recoveryReset = passwordChange.recoveryUnlockFlow,
            onSelect = {
                generatorOpen = false
                destination = it
            },
            generatorOpen = generatorOpen,
            onSetGeneratorOpen = { generatorOpen = it },
            importOpen = importOpen,
            onSetImportOpen = { importOpen = it },
            backupsOpen = backupsOpen,
            onSetBackupsOpen = { backupsOpen = it },
            syncOpen = syncOpen,
            onSetSyncOpen = { syncOpen = it },
            takeSyncKit = setup::takeSyncKit,
            pcLink = pcLink,
            autofillSelected = autofillSelected,
            settingsError = settingsError,
            removeVault = removeVault,
            onVaultRemoved = { refreshStatus() },
            onLock = { app.sessions.lock() },
            onOpenAutofillSettings = { openAutofillSettings() },
        )

        !hasVault && pickedFile == null && bringVaultOpen -> BringVaultScreen(
            onBack = { bringVaultOpen = false },
            onFromComputer = {
                error = null
                pcLinkOpen = true
            },
            onFromFile = { picker.launch(arrayOf("*/*")) },
            onJoinSync = {
                error = null
                setup.startForSync()
            },
        )

        !hasVault && pickedFile == null -> WelcomeScreen(
            error = error,
            onCreate = {
                error = null
                setup.start()
            },
            onBringVault = {
                error = null
                bringVaultOpen = true
            },
        )

        !hasVault -> PasswordScreen(
            title = Copy.IMPORT_PASSWORD_TITLE,
            body = Copy.IMPORT_PASSWORD_BODY,
            actionLabel = Copy.IMPORT_CONFIRM,
            password = password,
            error = error,
            busy = busy,
            onAction = {
                val uri = pickedFile
                if (uri != null && !password.isEmpty && !busy) {
                    busy = true
                    error = null
                    val forImport = password.consume()
                    val forUnlock = forImport.copyOf()
                    scope.launch {
                        try {
                            withContext(Dispatchers.Default) {
                                app.repository.importFromUri(context.contentResolver, uri, forImport)
                            }
                            pickedFile = null
                            hasVault = true
                            unlock(forUnlock)
                        } catch (failure: Exception) {
                            forUnlock.fill(0)
                            error = Copy.errorMessage(errorKind(failure))
                            busy = false
                        }
                    }
                }
            },
            secondaryLabel = Copy.IMPORT_CHOOSE_ANOTHER,
            onSecondary = { picker.launch(arrayOf("*/*")) },
        )

        else -> UnlockScreen(
            title = if (recoveryUnlock) "Use recovery kit" else Copy.UNLOCK_TITLE,
            body = if (recoveryUnlock) "Enter your recovery kit to open the vault and choose a new master password." else null,
            password = password,
            error = error,
            busy = busy,
            onUnlock = {
                if (!password.isEmpty && !busy) {
                    busy = true
                    error = null
                    if (recoveryUnlock) unlockWithRecovery(password.consume()) else unlock(password.consume())
                }
            },
            secondaryLabel = if (recoveryUnlock) "Use master password" else "Use recovery kit",
            onSecondary = { password.clear(); error = null; recoveryUnlock = !recoveryUnlock },
            fieldLabel = if (recoveryUnlock) Copy.RECOVERY_KIT else Copy.MASTER_PASSWORD,
        )
    }
}

@Composable
private fun UnlockedRoot(
    destination: Destination,
    passwordChange: PasswordChangeViewModel,
    recoveryReset: Boolean,
    onSelect: (Destination) -> Unit,
    generatorOpen: Boolean,
    onSetGeneratorOpen: (Boolean) -> Unit,
    importOpen: Boolean,
    onSetImportOpen: (Boolean) -> Unit,
    backupsOpen: Boolean,
    onSetBackupsOpen: (Boolean) -> Unit,
    syncOpen: Boolean,
    onSetSyncOpen: (Boolean) -> Unit,
    takeSyncKit: () -> ByteArray?,
    pcLink: PcLinkViewModel,
    autofillSelected: Boolean,
    settingsError: String?,
    removeVault: RemoveVaultViewModel,
    onVaultRemoved: () -> Unit,
    onLock: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
) {
    val app = LocalContext.current.sesame
    val sessions = app.sessions
    var appSettingsOpen by remember { mutableStateOf(false) }
    var pcLinkOpen by rememberSaveable { mutableStateOf(false) }
    var removeVaultOpen by remember { mutableStateOf(false) }
    val sync: SyncViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SyncViewModel(app.sync, app.sessions, HandlerSearchScheduler()) }
        },
    )
    if (appSettingsOpen) {
        AppSettingsRoute { appSettingsOpen = false }
        return
    }
    val vault: VaultViewModel = viewModel(
        factory = viewModelFactory {
            initializer { VaultViewModel(sessions, HandlerSearchScheduler()) }
        },
    )
    val generator: GeneratorViewModel = viewModel(
        factory = viewModelFactory {
            initializer { GeneratorViewModel(app.generator, sessions, app.clipboard) }
        },
    )
    val codes: CodesViewModel = viewModel(
        factory = viewModelFactory {
            initializer { CodesViewModel(sessions, HandlerSearchScheduler(), app.clipboard) }
        },
    )
    val navigation: NavigationViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                NavigationViewModel(sessions, HandlerSearchScheduler()) { kind, id ->
                    ItemEditorViewModel(
                        sessions,
                        HandlerSearchScheduler(),
                        app.generator,
                        { generator.passwordOptions },
                        kind,
                        id,
                    )
                }
            }
        },
    )
    val importer: ImportViewModel = viewModel(
        factory = viewModelFactory {
            initializer { ImportViewModel(sessions, HandlerSearchScheduler()) }
        },
    )
    var passwordChangeOpen by rememberSaveable { mutableStateOf(false) }
    val recovery: RecoveryReplacementViewModel = viewModel(
        factory = viewModelFactory { initializer { RecoveryReplacementViewModel(sessions, HandlerSearchScheduler()) } },
    )
    val backups: BackupsViewModel = viewModel(
        factory = viewModelFactory {
            initializer { BackupsViewModel(sessions, HandlerSearchScheduler()) }
        },
    )
    if (importOpen) {
        ImportRoute(importer) { onSetImportOpen(false) }
        return
    }
    if (passwordChangeOpen || recoveryReset) {
        PasswordChangeRoute(passwordChange) { passwordChangeOpen = false }
        return
    }
    if (recovery.active) {
        RecoveryReplacementRoute(recovery, onKit = {
            recovery.leave()
            passwordChange.acceptReplacement(it)
            passwordChangeOpen = true
        }, onClose = {})
        return
    }
    if (backupsOpen) {
        BackupsRoute(backups) { onSetBackupsOpen(false) }
        return
    }
    if (pcLinkOpen) {
        PcLinkRoute(pcLink, { pcLinkOpen = false }, firstImport = false)
        return
    }
    if (syncOpen) {
        LaunchedEffect(sync) { takeSyncKit()?.let(sync::keepRecoveryKit) }
        SyncRoute(sync, { onSetSyncOpen(false) })
        return
    }
    if (removeVaultOpen) {
        RemoveVaultRoute(
            model = removeVault,
            onClose = { removeVaultOpen = false },
            onRemoved = {
                removeVaultOpen = false
                onVaultRemoved()
            },
        )
        return
    }
    var healthOpen by rememberSaveable { mutableStateOf(false) }
    val screen = navigation.current
    LaunchedEffect(screen == null) { if (screen == null) vault.refresh() }
    val leave: (Destination) -> Unit = {
        navigation.reset()
        healthOpen = false
        pcLinkOpen = false
        onSetSyncOpen(false)
        onSelect(it)
    }
    when (screen) {
        is Screen.Detail -> ItemDetailRoute(
            item = screen.item,
            onBack = navigation::back,
            onSelect = leave,
            onEdit = { navigation.edit(screen.item) },
            onHistory = { navigation.openHistory(screen.item) },
            onMove = { navigation.pickFolder(screen.item) },
        )
        Screen.KindChooser -> {
            BackHandler(onBack = navigation::back)
            MainFrame(destination = Destination.Vault, onSelect = leave) {
                KindChooserScreen(onPick = navigation::startNew, onClose = navigation::back)
            }
        }
        is Screen.Editor -> ItemEditorRoute(screen.model, onDone = navigation::back)
        is Screen.History -> HistoryRoute(screen.item, navigation::back, leave)
        is Screen.FolderPicker -> FolderPickerRoute(screen.item, navigation::back)
        Screen.Trash -> TrashRoute(navigation::back, leave)
        Screen.Folders -> FoldersRoute(navigation::back, leave)
        null -> MainFrame(destination = destination, onSelect = leave) {
            when (destination) {
                Destination.Vault -> if (generatorOpen) {
                    GeneratorTab(generator) { onSetGeneratorOpen(false) }
                } else {
                    VaultTab(
                        vault,
                        onOpenItem = navigation::openItem,
                        onOpenGenerator = { onSetGeneratorOpen(true) },
                        onAdd = navigation::chooseKind,
                        onOpenImport = { onSetImportOpen(true) },
                        autofillSelected = autofillSelected,
                        onOpenAutofillSettings = onOpenAutofillSettings,
                        onOpenSync = { onSetSyncOpen(true) },
                    )
                }
                Destination.Codes -> {
                    BackHandler { leave(Destination.Vault) }
                    CodesTab(codes)
                }
                Destination.Settings -> if (healthOpen) {
                    HealthRoute(onBack = { healthOpen = false }, onOpenItem = navigation::openItem)
                } else {
                    LaunchedEffect(Unit) {
                        pcLink.open()
                        sync.open()
                    }
                    BackHandler { leave(Destination.Vault) }
                    SettingsScreen(
                        autofillSelected = autofillSelected,
                        settingsError = settingsError,
                        onLock = onLock,
                        onOpenAutofillSettings = onOpenAutofillSettings,
                        onOpenFolders = navigation::openFolders,
                        onOpenTrash = navigation::openTrash,
                        onOpenHealth = { healthOpen = true },
                        onOpenImport = { onSetImportOpen(true) },
                        onOpenPasswordChange = { passwordChangeOpen = true },
                        onOpenRecovery = recovery::show,
                        onOpenBackups = { onSetBackupsOpen(true) },
                        onOpenPcLink = { pcLinkOpen = true },
                        pcLinkDetail = pcLink.summary,
                        onOpenSync = { onSetSyncOpen(true) },
                        syncDetail = sync.summary,
                        onOpenAppSettings = { appSettingsOpen = true },
                        onRemoveVault = {
                            removeVault.open()
                            removeVaultOpen = true
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun CodesTab(codes: CodesViewModel) {
    LifecycleStartEffect(codes) {
        codes.onShown()
        onStopOrDispose { codes.onLeft() }
    }
    CodesScreen(content = codes.content, notice = codes.notice, onCopy = codes::copy)
}

@Composable
private fun GeneratorTab(generator: GeneratorViewModel, onClose: () -> Unit) {
    LaunchedEffect(generator) { generator.open() }
    BackHandler(onBack = onClose)
    GeneratorScreen(
        mode = generator.mode,
        onSelectMode = generator::selectMode,
        password = generator.passwordOptions,
        onPassword = generator::updatePassword,
        passphrase = generator.passphraseOptions,
        onPassphrase = generator::updatePassphrase,
        value = generator.value,
        entropyBits = generator.entropyBits,
        copied = generator.copied,
        failed = generator.failed,
        onRegenerate = generator::regenerate,
        onCopy = generator::copy,
        onClose = onClose,
    )
}

@Composable
private fun VaultTab(
    vault: VaultViewModel,
    onOpenItem: (ItemSummary) -> Unit,
    onOpenGenerator: () -> Unit,
    onAdd: () -> Unit,
    onOpenImport: () -> Unit,
    autofillSelected: Boolean,
    onOpenAutofillSettings: () -> Unit,
    onOpenSync: () -> Unit,
) {
    LaunchedEffect(vault) { vault.open() }
    LaunchedEffect(vault) {
        snapshotFlow { vault.query.text.toString() }
            .drop(1)
            .collect { vault.queryEdited() }
    }
    BackHandler(enabled = vault.query.text.isNotEmpty() || vault.kind != null) {
        vault.back()
    }
    VaultScreen(
        vaultName = vault.vaultName,
        query = vault.query,
        kind = vault.kind,
        content = vault.content,
        onSelectKind = vault::selectKind,
        onOpenItem = onOpenItem,
        onOpenGenerator = onOpenGenerator,
        onAdd = onAdd,
        onOpenImport = onOpenImport,
        onOpenAutofillSettings = onOpenAutofillSettings,
        onOpenSync = onOpenSync,
        autofillSelected = autofillSelected,
    )
}

package app.usesesame.android

import android.content.ActivityNotFoundException
import android.content.Intent
import android.hardware.biometrics.BiometricManager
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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.usesesame.android.biometric.BiometricAnswer
import app.usesesame.android.biometric.BiometricOutcome
import app.usesesame.android.biometric.BiometricSensor
import app.usesesame.android.biometric.askBiometric
import app.usesesame.android.biometric.biometricSensor
import app.usesesame.android.ui.BiometricCopy
import app.usesesame.android.ui.BiometricRoute
import app.usesesame.android.ui.DoorFrame
import app.usesesame.android.ui.LocalDoor
import app.usesesame.android.ui.LocalRootNav
import app.usesesame.android.ui.RootNav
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
import app.usesesame.android.ui.PresenceScreen
import app.usesesame.android.ui.QuickCopyViewModel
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
import app.usesesame.android.ui.lockBehind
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
                DoorFrame { MainRoot() }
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
    val door = LocalDoor.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var hasVault by remember { mutableStateOf(app.repository.hasVault()) }
    var unlocked by remember { mutableStateOf(app.sessions.isUnlocked()) }
    var autofillSelected by remember { mutableStateOf(false) }
    var pickedFile by remember { mutableStateOf<Uri?>(null) }
    var destination by rememberSaveable(stateSaver = destinationSaver) { mutableStateOf(Destination.Vault) }
    var importOpen by rememberSaveable { mutableStateOf(false) }
    var syncOpen by rememberSaveable { mutableStateOf(false) }
    var pcLinkOpen by rememberSaveable { mutableStateOf(false) }
    var bringVaultOpen by rememberSaveable { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var settingsError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var recoveryUnlock by remember { mutableStateOf(false) }
    var biometricOn by remember { mutableStateOf(app.biometric.isOn) }
    var biometricSensor by remember { mutableStateOf(BiometricSensor.Missing) }
    var askingBiometric by remember { mutableStateOf(false) }
    var offerBiometric by remember { mutableStateOf(true) }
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
        biometricOn = app.biometric.isOn
        biometricSensor = context.biometricSensor()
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

    fun openBiometricEnrollment() {
        val intent = Intent(Settings.ACTION_BIOMETRIC_ENROLL).putExtra(
            Settings.EXTRA_BIOMETRIC_AUTHENTICATORS_ALLOWED,
            BiometricManager.Authenticators.BIOMETRIC_STRONG,
        )
        try {
            context.startActivity(intent)
            settingsError = null
        } catch (_: ActivityNotFoundException) {
            settingsError = BiometricCopy.ENROLL_UNAVAILABLE
        }
    }

    DisposableEffect(app) {
        val remove = app.sessions.addLockListener {
            biometricOn = app.biometric.isOn
            offerBiometric = !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            unlocked = false
            hasVault = app.repository.hasVault()
            recoveryUnlock = false
            destination = Destination.Vault
            importOpen = false
            syncOpen = false
            pcLinkOpen = false
            bringVaultOpen = false
            if (hasVault && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) door?.close()
        }
        onDispose { remove() }
    }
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
    val rootNav = remember {
        RootNav(destination, onOpenSync = { syncOpen = true }, onLock = { scope.lockBehind(door, app.sessions::lock) })
    }

    fun unlock(bytes: ByteArray) {
        scope.launch {
            try {
                withContext(Dispatchers.Default) { app.sessions.unlock(app.repository.vaultPath, bytes) }
                unlocked = true
                door?.open()
                error = null
            } catch (failure: Exception) {
                error = Copy.errorMessage(errorKind(failure))
            } finally {
                busy = false
            }
        }
    }

    fun unlockWithBiometric() {
        if (busy || askingBiometric) return
        askingBiometric = true
        error = null
        scope.launch {
            try {
                val outcome = app.biometric.unlock { cipher ->
                    context.askBiometric(BiometricCopy.PROMPT_TITLE, BiometricCopy.PROMPT_DISMISS, cipher)
                        .also { busy = it is BiometricAnswer.Confirmed }
                }
                if (outcome == BiometricOutcome.Done) {
                    unlocked = true
                    door?.open()
                }
                error = BiometricCopy.message(outcome)
            } catch (failure: VaultException) {
                error = Copy.errorMessage(failure.kind)
            } finally {
                biometricOn = app.biometric.isOn
                askingBiometric = false
                busy = false
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { offerBiometric = true }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshStatus()
        if (offerBiometric && biometricOn && hasVault && !unlocked && !recoveryUnlock) unlockWithBiometric()
        offerBiometric = false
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
                    door?.open()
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
                    SetupDoneAction.Backups -> destination = Destination.Backups
                    SetupDoneAction.Sync -> syncOpen = true
                }
            },
        )

        unlocked && !setup.inspected -> SetupCheckingScreen()

        unlocked -> CompositionLocalProvider(LocalRootNav provides rootNav) {
            UnlockedRoot(
                destination = destination,
                passwordChange = passwordChange,
                recoveryReset = passwordChange.recoveryUnlockFlow,
                onSelect = { destination = it },
                importOpen = importOpen,
                onSetImportOpen = { importOpen = it },
                syncOpen = syncOpen,
                onSetSyncOpen = { syncOpen = it },
                takeSyncKit = setup::takeSyncKit,
                pcLink = pcLink,
                autofillSelected = autofillSelected,
                settingsError = settingsError,
                removeVault = removeVault,
                onVaultRemoved = { refreshStatus() },
                onOpenAutofillSettings = { openAutofillSettings() },
                biometricSensor = biometricSensor,
                biometricOn = biometricOn,
                onEnrollBiometric = { openBiometricEnrollment() },
                onBiometricChanged = { biometricOn = app.biometric.isOn },
            )
        }

        !hasVault && pickedFile == null && bringVaultOpen -> BringVaultScreen(
            onBack = { bringVaultOpen = false },
            onFromComputer = if (pcLink.pairingOffered) {
                {
                    error = null
                    pcLinkOpen = true
                }
            } else {
                null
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
            body = when {
                recoveryUnlock -> "You'll choose a new master password next."
                app.oldQuickUnlock.wasOn -> BiometricCopy.OFF_AFTER_UPDATE
                else -> null
            },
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
            onBiometric = if (biometricOn && !recoveryUnlock) ({ unlockWithBiometric() }) else null,
        )
    }
}

@Composable
private fun UnlockedRoot(
    destination: Destination,
    passwordChange: PasswordChangeViewModel,
    recoveryReset: Boolean,
    onSelect: (Destination) -> Unit,
    importOpen: Boolean,
    onSetImportOpen: (Boolean) -> Unit,
    syncOpen: Boolean,
    onSetSyncOpen: (Boolean) -> Unit,
    takeSyncKit: () -> ByteArray?,
    pcLink: PcLinkViewModel,
    autofillSelected: Boolean,
    settingsError: String?,
    removeVault: RemoveVaultViewModel,
    onVaultRemoved: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    biometricSensor: BiometricSensor,
    biometricOn: Boolean,
    onEnrollBiometric: () -> Unit,
    onBiometricChanged: () -> Unit,
) {
    val app = LocalContext.current.sesame
    val sessions = app.sessions
    var appSettingsOpen by remember { mutableStateOf(false) }
    var biometricOpen by remember { mutableStateOf(false) }
    var pcLinkOpen by rememberSaveable { mutableStateOf(false) }
    var removeVaultOpen by remember { mutableStateOf(false) }
    val sync: SyncViewModel = viewModel(
        factory = viewModelFactory {
            initializer { SyncViewModel(app.sync, app.sessions, HandlerSearchScheduler()) }
        },
    )
    if (biometricOpen) {
        BiometricRoute(app.biometric) {
            biometricOpen = false
            onBiometricChanged()
        }
        return
    }
    if (appSettingsOpen) {
        AppSettingsRoute { appSettingsOpen = false }
        return
    }
    val vault: VaultViewModel = viewModel(
        factory = viewModelFactory {
            initializer { VaultViewModel(sessions, HandlerSearchScheduler()) }
        },
    )
    val quickCopy: QuickCopyViewModel = viewModel(
        factory = viewModelFactory {
            initializer { QuickCopyViewModel(sessions, HandlerSearchScheduler(), app.clipboard) }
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
    quickCopy.prompt?.let { prompt ->
        val password = rememberPasswordInput()
        BackHandler { if (!prompt.busy) quickCopy.dismissPrompt() }
        PresenceScreen(prompt, password, quickCopy::submitPresence, quickCopy::dismissPrompt)
        return
    }
    val screen = navigation.current
    LaunchedEffect(screen == null) { if (screen == null) vault.refresh() }
    val leave: (Destination) -> Unit = {
        navigation.reset()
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
        Screen.Folders -> FoldersRoute(navigation::back, leave)
        null -> {
            BackHandler(enabled = destination != Destination.Vault) { leave(Destination.Vault) }
            when (destination) {
                Destination.Backups -> BackupsRoute(backups, leave)
                Destination.Trash -> TrashRoute(leave)
                else -> MainFrame(destination = destination, onSelect = leave) {
                    when (destination) {
                        Destination.Codes -> CodesTab(codes)
                        Destination.Security -> HealthRoute(onOpenItem = navigation::openItem)
                        Destination.Generator -> GeneratorTab(generator)
                        Destination.Settings -> {
                            LaunchedEffect(Unit) {
                                pcLink.open()
                                sync.open()
                                onBiometricChanged()
                            }
                            SettingsScreen(
                                autofillSelected = autofillSelected,
                                settingsError = settingsError,
                                onOpenAutofillSettings = onOpenAutofillSettings,
                                onOpenFolders = navigation::openFolders,
                                onOpenImport = { onSetImportOpen(true) },
                                onOpenPasswordChange = { passwordChangeOpen = true },
                                onOpenRecovery = recovery::show,
                                onOpenPcLink = if (pcLink.reachable) ({ pcLinkOpen = true }) else null,
                                pcLinkDetail = pcLink.summary,
                                onOpenSync = { onSetSyncOpen(true) },
                                syncDetail = sync.summary,
                                onOpenAppSettings = { appSettingsOpen = true },
                                biometricSensor = biometricSensor,
                                biometricOn = biometricOn,
                                onBiometric = { on ->
                                    if (on) biometricOpen = true else app.biometric.turnOff()
                                    onBiometricChanged()
                                },
                                onEnrollBiometric = onEnrollBiometric,
                                onRemoveVault = {
                                    removeVault.open()
                                    removeVaultOpen = true
                                },
                            )
                        }
                        else -> VaultTab(
                            vault,
                            quickCopy,
                            onOpenItem = navigation::openItem,
                            onAdd = navigation::chooseKind,
                            onOpenImport = { onSetImportOpen(true) },
                            autofillSelected = autofillSelected,
                            onOpenAutofillSettings = onOpenAutofillSettings,
                            onOpenSync = { onSetSyncOpen(true) },
                        )
                    }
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
private fun GeneratorTab(generator: GeneratorViewModel) {
    LaunchedEffect(generator) { generator.open() }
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
    )
}

@Composable
private fun VaultTab(
    vault: VaultViewModel,
    quickCopy: QuickCopyViewModel,
    onOpenItem: (ItemSummary) -> Unit,
    onAdd: () -> Unit,
    onOpenImport: () -> Unit,
    autofillSelected: Boolean,
    onOpenAutofillSettings: () -> Unit,
    onOpenSync: () -> Unit,
) {
    LaunchedEffect(vault) { vault.open() }
    LifecycleStartEffect(quickCopy) { onStopOrDispose { quickCopy.onLeft() } }
    LaunchedEffect(vault) {
        snapshotFlow { vault.query.text.toString() }
            .drop(1)
            .collect { vault.queryEdited() }
    }
    BackHandler(enabled = vault.query.text.isNotEmpty() || vault.kind != null || vault.shelf != null) {
        vault.back()
    }
    VaultScreen(
        query = vault.query,
        kind = vault.kind,
        shelf = vault.shelf,
        content = vault.content,
        onSelectKind = vault::selectKind,
        onSelectShelf = vault::selectShelf,
        onOpenItem = onOpenItem,
        onAdd = onAdd,
        onOpenImport = onOpenImport,
        onOpenAutofillSettings = onOpenAutofillSettings,
        onOpenSync = onOpenSync,
        autofillSelected = autofillSelected,
        notice = quickCopy.notice,
        copyError = quickCopy.failure?.let(Copy::errorMessage),
        copyMenu = quickCopy.menu,
        onHoldItem = quickCopy::hold,
        onCopy = quickCopy::copy,
        onCloseCopyMenu = quickCopy::closeMenu,
    )
}

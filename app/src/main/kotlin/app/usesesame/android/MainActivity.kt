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
import androidx.activity.enableEdgeToEdge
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
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.session.HandlerSearchScheduler
import app.usesesame.android.ui.CodesScreen
import app.usesesame.android.ui.CodesViewModel
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.Destination
import app.usesesame.android.ui.GeneratorScreen
import app.usesesame.android.ui.GeneratorViewModel
import app.usesesame.android.ui.ImportIntroScreen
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
import app.usesesame.android.ui.MainFrame
import app.usesesame.android.ui.PasswordScreen
import app.usesesame.android.ui.SettingsScreen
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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySecureWindow(hideOverlays = false)
        enableEdgeToEdge()
        setContent {
            SesameTheme {
                MainRoot()
            }
        }
    }

    override fun onPause() {
        endAutofillSession()
        super.onPause()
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
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val password = rememberPasswordInput()

    fun refreshStatus() {
        unlocked = app.sessions.isUnlocked()
        hasVault = app.repository.hasVault()
        val manager = context.getSystemService(AutofillManager::class.java)
        autofillSelected = manager?.hasEnabledAutofillServices() == true
    }

    DisposableEffect(app) {
        val remove = app.sessions.addLockListener {
            unlocked = false
            destination = Destination.Vault
            generatorOpen = false
        }
        onDispose { remove() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshStatus() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pickedFile = uri
            error = null
            password.clear()
        }
    }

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

    when {
        unlocked -> UnlockedRoot(
            destination = destination,
            onSelect = {
                generatorOpen = false
                destination = it
            },
            generatorOpen = generatorOpen,
            onSetGeneratorOpen = { generatorOpen = it },
            autofillSelected = autofillSelected,
            onLock = { app.sessions.lock() },
            onOpenAutofillSettings = {
                val intent = Intent(
                    Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE,
                    Uri.fromParts("package", context.packageName, null),
                )
                try {
                    context.startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                }
            },
        )

        !hasVault && pickedFile == null -> ImportIntroScreen(
            error = error,
            onChooseFile = { picker.launch(arrayOf("*/*")) },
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

        else -> PasswordScreen(
            title = Copy.UNLOCK_TITLE,
            body = null,
            actionLabel = Copy.UNLOCK,
            password = password,
            error = error,
            busy = busy,
            onAction = {
                if (!password.isEmpty && !busy) {
                    busy = true
                    error = null
                    unlock(password.consume())
                }
            },
            secondaryLabel = null,
            onSecondary = {},
        )
    }
}

@Composable
private fun UnlockedRoot(
    destination: Destination,
    onSelect: (Destination) -> Unit,
    generatorOpen: Boolean,
    onSetGeneratorOpen: (Boolean) -> Unit,
    autofillSelected: Boolean,
    onLock: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
) {
    val app = LocalContext.current.sesame
    val sessions = app.sessions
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
    val screen = navigation.current
    LaunchedEffect(screen == null) { if (screen == null) vault.refresh() }
    val leave: (Destination) -> Unit = {
        navigation.reset()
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
        null -> MainFrame(destination = destination, onSelect = onSelect) {
            when (destination) {
                Destination.Vault -> if (generatorOpen) {
                    GeneratorTab(generator) { onSetGeneratorOpen(false) }
                } else {
                    VaultTab(
                        vault,
                        onOpenItem = navigation::openItem,
                        onOpenGenerator = { onSetGeneratorOpen(true) },
                        onAdd = navigation::chooseKind,
                    )
                }
                Destination.Codes -> CodesTab(codes)
                Destination.Settings -> SettingsScreen(
                    autofillSelected = autofillSelected,
                    onLock = onLock,
                    onOpenAutofillSettings = onOpenAutofillSettings,
                    onOpenFolders = navigation::openFolders,
                    onOpenTrash = navigation::openTrash,
                )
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
) {
    LaunchedEffect(vault) { vault.open() }
    LaunchedEffect(vault) {
        snapshotFlow { vault.query.text.toString() }
            .drop(1)
            .collect { vault.queryEdited() }
    }
    BackHandler(enabled = vault.query.text.isNotEmpty() || vault.kind != null || vault.browsingAll) {
        vault.back()
    }
    VaultScreen(
        vaultName = vault.vaultName,
        query = vault.query,
        kind = vault.kind,
        content = vault.content,
        onSelectKind = vault::selectKind,
        onOpenAllItems = vault::openAllItems,
        onOpenItem = onOpenItem,
        onOpenGenerator = onOpenGenerator,
        onAdd = onAdd,
    )
}

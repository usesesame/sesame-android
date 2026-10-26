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
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.ImportIntroScreen
import app.usesesame.android.ui.PasswordScreen
import app.usesesame.android.ui.ScreenFrame
import app.usesesame.android.ui.VaultScreen
import app.usesesame.android.ui.applySecureWindow
import app.usesesame.android.ui.encodePassword
import app.usesesame.android.ui.rememberPasswordState
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import kotlinx.coroutines.Dispatchers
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
}

private class VaultView(val name: String, val logins: List<LoginSummary>)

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
    var view by remember { mutableStateOf<VaultView?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val password = rememberPasswordState()

    fun refreshStatus() {
        unlocked = app.sessions.isUnlocked()
        hasVault = app.repository.hasVault()
        val manager = context.getSystemService(AutofillManager::class.java)
        autofillSelected = manager?.hasEnabledAutofillServices() == true
    }

    DisposableEffect(app) {
        val remove = app.sessions.addLockListener {
            unlocked = false
            view = null
        }
        onDispose { remove() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshStatus() }

    LaunchedEffect(unlocked) {
        if (unlocked && view == null) {
            view = try {
                withContext(Dispatchers.Default) {
                    app.sessions.withSession { VaultView(it.vaultName(), it.logins()) }
                }
            } catch (_: VaultException) {
                null
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            pickedFile = uri
            error = null
            password.clearText()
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
                password.clearText()
                busy = false
            }
        }
    }

    val current = view
    when {
        unlocked && current != null -> VaultScreen(
            vaultName = current.name,
            logins = current.logins,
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

        unlocked -> ScreenFrame {}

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
                if (uri != null && password.text.isNotEmpty() && !busy) {
                    busy = true
                    error = null
                    val forImport = encodePassword(password.text)
                    val forUnlock = encodePassword(password.text)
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
                            password.clearText()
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
                if (password.text.isNotEmpty() && !busy) {
                    busy = true
                    error = null
                    unlock(encodePassword(password.text))
                }
            },
            secondaryLabel = null,
            onSecondary = {},
        )
    }
}

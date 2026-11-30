package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import java.io.IOException

@Composable
fun PasswordChangeRoute(model: PasswordChangeViewModel, onClose: () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val keyboard = LocalSoftwareKeyboardController.current
    val close = {
        keyboard?.hide()
        model.leave()
        onClose()
    }
    BackHandler { if (!model.back()) close() }
    val kitSaver = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument(KitFile.MIME_TYPE),
    ) { uri ->
        if (uri != null) {
            model.saveKit { bytes ->
                val stream = resolver.openOutputStream(uri, "wt") ?: throw IOException()
                stream.use { it.write(bytes) }
            }
        }
    }
    when (model.step) {
        PasswordChangeStep.Credentials -> {
            val currentPassword = rememberPasswordInput()
            val recoveryKit = rememberPasswordInput()
            PasswordChangeCredentialsScreen(
                currentPassword = currentPassword,
                recoveryKit = recoveryKit,
                problem = model.problem,
                onContinue = { model.continueFromCredentials(currentPassword.copyBytes(), recoveryKit.copyBytes()) },
                onCancel = close,
            )
        }
        PasswordChangeStep.NewPassword -> {
            val newPassword = rememberPasswordInput()
            val confirmation = rememberPasswordInput()
            val pausesSync = remember { model.pausesSync() }
            PasswordChangeNewPasswordScreen(
                newPassword = newPassword,
                confirmation = confirmation,
                livePolicy = model.livePolicy,
                problem = model.problem,
                busy = model.busy,
                onNewPasswordChanged = { model.checkNewPassword(newPassword.copyBytes()) },
                onChange = { model.submit(newPassword.copyBytes(), confirmation.copyBytes()) },
                onBack = { model.back() },
                pausesSync = pausesSync,
                onCancel = close,
            )
        }
        PasswordChangeStep.Kit -> PasswordChangeKitScreen(
            kit = model.kit,
            replacement = model.replacement,
            readable = model.kitReadable,
            saved = model.kitSaved,
            problem = model.problem,
            onToggleReadable = { if (model.kitReadable) model.stopReadingKit() else model.readKitAloud() },
            onSave = { kitSaver.launch(KitFile.NAME) },
            onContinue = model::continueFromKit,
        )
        PasswordChangeStep.Confirm -> {
            val first = rememberPasswordInput()
            val second = rememberPasswordInput()
            PasswordChangeConfirmScreen(
                groups = model.confirmGroups,
                first = first,
                second = second,
                problem = model.problem,
                onVerify = { model.verify(first.copyBytes(), second.copyBytes()) },
                onShowKit = { model.back() },
            )
        }
        PasswordChangeStep.Done -> PasswordChangeDoneScreen(model.safetyCopiesRemaining, close, model.replacement)
    }
}

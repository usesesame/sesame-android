package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import app.usesesame.android.theme.Spacing

@Composable
fun RemoveVaultRoute(
    model: RemoveVaultViewModel,
    onClose: () -> Unit,
    onRemoved: () -> Unit,
) {
    LaunchedEffect(model.done) { if (model.done) onRemoved() }
    BackHandler { if (model.cancel()) onClose() }
    when (model.stage) {
        RemoveVaultStage.Confirm -> PageScreen(
            header = { PageHeader(RemoveVaultCopy.TITLE, onBack = { if (model.cancel()) onClose() }) },
            bottom = {
                ButtonStack {
                    PrimaryButton(RemoveVaultCopy.CONTINUE, model::requestPassword)
                    SecondaryButton(RemoveVaultCopy.CANCEL, { if (model.cancel()) onClose() })
                }
            },
        ) {
            BodyText(RemoveVaultCopy.BODY)
            Spacer(Modifier.height(Spacing.s3))
            ErrorText(model.error)
        }
        RemoveVaultStage.Password -> {
            val password = rememberPasswordInput()
            PasswordScreen(
                title = RemoveVaultCopy.PASSWORD_TITLE,
                body = RemoveVaultCopy.PASSWORD_BODY,
                actionLabel = if (model.busy) RemoveVaultCopy.REMOVING else RemoveVaultCopy.REMOVE,
                password = password,
                error = model.error,
                busy = model.busy,
                onAction = { if (!model.busy && !password.isEmpty) model.submit(password.consume()) },
                secondaryLabel = null,
                onSecondary = {},
                onBack = if (model.busy) null else model::backToConfirm,
                header = {
                    PageHeader(
                        RemoveVaultCopy.PASSWORD_TITLE,
                        onBack = if (model.busy) null else model::backToConfirm,
                    )
                },
                destructiveAction = true,
            )
        }
    }
}

object RemoveVaultCopy {
    const val TITLE = "Remove local vault"
    const val BODY =
        "This deletes the vault from this phone with its safety copies, attachments, pending recovery kit request, saved PC link and Sync setup. Sesame tells the Sync server that this phone left when it can reach it, and if it cannot, remove this phone from the device list on another device. Encrypted backups you saved elsewhere are kept. This cannot be undone, so export an encrypted backup first if you need the data."
    const val CONTINUE = "Continue"
    const val PASSWORD_TITLE = "Confirm it is you"
    const val PASSWORD_BODY = "Enter the master password to remove this vault from this phone."
    const val REMOVE = "Remove vault"
    const val REMOVING = "Removing the vault"
    const val CANCEL = "Cancel"
}

package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.RemovalResult
import app.usesesame.android.vault.RemovalSyncOutcome
import app.usesesame.android.vault.VaultRemoval

@Composable
fun RemoveVaultRoute(
    model: RemoveVaultViewModel,
    onClose: () -> Unit,
    onRemoved: () -> Unit,
) {
    LaunchedEffect(model.done) { if (model.done) onRemoved() }
    BackHandler {
        if (model.stage == RemoveVaultStage.Removed || model.stage == RemoveVaultStage.Stopped) {
            model.finish()
        } else if (model.cancel()) {
            onClose()
        }
    }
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
        RemoveVaultStage.Removed, RemoveVaultStage.Stopped -> PageScreen(
            header = {
                PageHeader(
                    if (model.stage == RemoveVaultStage.Removed) {
                        RemoveVaultCopy.REMOVED_TITLE
                    } else {
                        RemoveVaultCopy.STOPPED_TITLE
                    },
                )
            },
            bottom = {
                ButtonStack {
                    PrimaryButton(RemoveVaultCopy.DONE, model::finish, enabled = !model.busy)
                }
            },
        ) {
            BodyText(model.notice.orEmpty())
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
        "This deletes the vault, attachments, safety copies and Sync setup from this phone. You can't undo it, so save a backup first."
    const val CONTINUE = "Continue"
    const val PASSWORD_TITLE = "Confirm it's you"
    const val PASSWORD_BODY = "Enter your master password to remove the vault."
    const val REMOVE = "Remove vault"
    const val REMOVING = "Removing the vault"
    const val CANCEL = "Cancel"
    const val REMOVED_TITLE = "Vault removed"
    const val LEFT_SYNC = "This phone also left Sync."
    const val NOT_REACHED = "Sync still lists this phone, so remove it on another device."
    const val STOPPED_TITLE = "Vault not removed"
    const val DONE = "Done"
    private const val KEPT = "Sesame couldn't delete the vault. Unlock it and try again."
    private const val LEFTOVER =
        "The vault is gone, but some files remain. Clear Sesame's storage in Android settings."
    private const val SYNC_NOT_WIPED =
        "Sesame couldn't remove the Sync data, so the vault is still here. Try again."

    fun notice(result: RemovalResult): String? = when (result.vault) {
        VaultRemoval.Removed -> when (result.sync) {
            RemovalSyncOutcome.NotInSync -> null
            RemovalSyncOutcome.Left -> LEFT_SYNC
            RemovalSyncOutcome.NotReached -> NOT_REACHED
        }
        VaultRemoval.Kept -> withSyncSentence(KEPT, result.sync)
        VaultRemoval.LeftoverFiles -> withSyncSentence(LEFTOVER, result.sync)
        VaultRemoval.SyncNotWiped -> withSyncSentence(SYNC_NOT_WIPED, result.sync)
    }

    private fun withSyncSentence(base: String, sync: RemovalSyncOutcome): String = when (sync) {
        RemovalSyncOutcome.NotInSync -> base
        RemovalSyncOutcome.Left -> "$base $LEFT_SYNC"
        RemovalSyncOutcome.NotReached -> "$base $NOT_REACHED"
    }
}

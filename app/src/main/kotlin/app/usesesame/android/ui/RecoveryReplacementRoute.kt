package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.RecoveryReplacementStatus

@Composable
fun RecoveryReplacementRoute(
    model: RecoveryReplacementViewModel,
    onKit: (app.usesesame.android.vault.ChangedMasterPassword) -> Unit,
    onClose: () -> Unit,
) {
    var authorizing by remember { mutableStateOf(false) }
    val close = { model.leave(); onClose() }
    BackHandler { if (!model.busy) { if (authorizing) authorizing = false else close() } }
    LaunchedEffect(model) { model.open() }
    LaunchedEffect(model.result) { model.takeResult()?.let(onKit) }
    val status = model.status
    LaunchedEffect(status) { if (status?.pending == true) authorizing = false }
    RecoveryReplacementScreen(
        status = status,
        error = model.error,
        busy = model.busy,
        authorizing = authorizing,
        onAuthorize = { authorizing = true },
        onBackFromAuthorization = { authorizing = false },
        onPassword = { if (status?.ready == true) model.complete(it) else model.request(it) },
        onCancelRequest = model::cancel,
        onRefresh = model::open,
        onClose = close,
    )
}

@Composable
fun RecoveryReplacementScreen(
    status: RecoveryReplacementStatus?,
    error: VaultErrorKind?,
    busy: Boolean,
    authorizing: Boolean,
    onAuthorize: () -> Unit,
    onBackFromAuthorization: () -> Unit,
    onPassword: (ByteArray) -> Unit,
    onCancelRequest: () -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    val password = rememberPasswordInput()
    if (authorizing) {
        PageScreen(
            header = { PageHeader(Copy.RECOVERY_KIT, onBack = if (busy) null else onBackFromAuthorization) },
            bottom = {
                PrimaryButton("Continue", {
                    if (!password.isEmpty) {
                        onPassword(password.consume())
                    }
                }, enabled = !busy)
            },
        ) {
            BodyText("Enter your master password to continue.")
            Spacer(Modifier.height(Spacing.s4))
            PasswordField(input = password, label = Copy.MASTER_PASSWORD, enabled = !busy, onSubmit = {
                if (!busy && !password.isEmpty) {
                    onPassword(password.consume())
                }
            })
            ErrorText(error?.let(Copy::errorMessage), Modifier.padding(top = Spacing.s2))
            Spacer(Modifier.height(Spacing.s4))
        }
        return
    }
    PageScreen(
        header = { PageHeader(Copy.RECOVERY_KIT, onBack = if (busy) null else onClose) },
        bottom = {
            ButtonStack {
                if (status != null && (!status.pending || status.ready)) {
                    PrimaryButton(if (status.ready) "Get new recovery kit" else "Request a new recovery kit", onAuthorize, enabled = !busy)
                }
                if (status?.pending == true || error == VaultErrorKind.RecoveryRequestInvalid) {
                    SecondaryButton("Cancel request", onCancelRequest, enabled = !busy)
                    TextAction("Refresh", onRefresh, Modifier.fillMaxWidth(), enabled = !busy)
                }
            }
        },
    ) {
        BodyText("Request a new recovery kit if you have lost yours. The request takes 72 hours of phone uptime. If the phone restarts, the wait starts again.")
        Spacer(Modifier.height(Spacing.s3))
        when {
            status == null && error == null -> MetaText(Copy.LOADING)
            status == null -> Unit
            status.ready -> BodyText("Your new recovery kit is ready.")
            status.pending -> BodyText("${recoveryWaitMessage(status.secondsRemaining)} The wait continues while this phone is on.")
            else -> BodyText("There is no recovery kit request.")
        }
        ErrorText(error?.let(Copy::errorMessage), Modifier.padding(top = Spacing.s2))
    }
}

internal fun recoveryWaitHours(seconds: ULong): ULong = (seconds / 3600uL + if (seconds % 3600uL == 0uL) 0uL else 1uL).coerceIn(1uL, 72uL)

internal fun recoveryWaitMessage(seconds: ULong): String {
    val hours = recoveryWaitHours(seconds)
    return if (hours == 1uL) "About 1 hour remains." else "About $hours hours remain."
}

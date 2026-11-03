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
    ScrollingScreenFrame {
        ScreenTitle("Recovery kit")
        Spacer(Modifier.height(Spacing.s3))
        if (authorizing) {
            BodyText("Enter your master password to continue.")
            Spacer(Modifier.height(Spacing.s4))
            val password = rememberPasswordInput()
            PasswordField(input = password, label = Copy.MASTER_PASSWORD, enabled = !model.busy, onSubmit = {
                if (!model.busy && !password.isEmpty) {
                    if (status?.ready == true) model.complete(password.consume()) else model.request(password.consume())
                }
            })
            ErrorText(model.error?.let(Copy::errorMessage), Modifier.padding(top = Spacing.s2))
            Spacer(Modifier.height(Spacing.s4))
            PrimaryButton("Continue", {
                if (!password.isEmpty) {
                    if (status?.ready == true) model.complete(password.consume()) else model.request(password.consume())
                }
            }, enabled = !model.busy)
            TextAction(Copy.BACK, { authorizing = false }, Modifier.fillMaxWidth(), enabled = !model.busy)
        } else {
            BodyText("Request a new recovery kit if you have lost yours. The request takes 72 hours of phone uptime. If the phone restarts, the wait starts again.")
            Spacer(Modifier.height(Spacing.s3))
            when {
                status == null && model.error == null -> MetaText(Copy.LOADING)
                status == null -> Unit
                status.ready -> BodyText("Your new recovery kit is ready.")
                status.pending -> BodyText("Time remaining: ${((status.secondsRemaining + 3599uL) / 3600uL)} hours. The wait continues while this phone is on.")
                else -> BodyText("There is no recovery kit request.")
            }
            ErrorText(model.error?.let(Copy::errorMessage), Modifier.padding(top = Spacing.s2))
            Spacer(Modifier.height(Spacing.s4))
            if (status != null && (!status.pending || status.ready)) {
                PrimaryButton(if (status.ready) "Get new recovery kit" else "Request a new recovery kit", { authorizing = true }, enabled = !model.busy)
            }
            if (status?.pending == true || model.error == VaultErrorKind.RecoveryRequestInvalid) {
                SecondaryButton("Cancel request", model::cancel, enabled = !model.busy)
                TextAction("Refresh", model::open, Modifier.fillMaxWidth(), enabled = !model.busy)
            }
            TextAction(Copy.BACK, close, Modifier.fillMaxWidth(), enabled = !model.busy)
        }
    }
}

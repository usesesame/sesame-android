package app.usesesame.android.ui

import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.PolicyRule

@Composable
fun PasswordChangeCredentialsScreen(
    currentPassword: PasswordInput,
    recoveryKit: PasswordInput,
    problem: PasswordChangeProblem?,
    onContinue: () -> Unit,
    onCancel: () -> Unit,
) {
    PageScreen(
        header = { PageHeader(PasswordChangeCopy.TITLE, onBack = onCancel) },
        bottom = { PrimaryButton(PasswordChangeCopy.CONTINUE, onContinue) },
    ) {
        MetaText(PasswordChangeCopy.STEP_CREDENTIALS)
        Spacer(Modifier.height(Spacing.s3))
        BodyText(PasswordChangeCopy.EXPLANATION)
        Spacer(Modifier.height(Spacing.s5))
        PasswordField(
            input = recoveryKit,
            label = PasswordChangeCopy.RECOVERY_KIT,
            autoFocus = false,
            imeAction = EditorInfo.IME_ACTION_NEXT,
        )
        Spacer(Modifier.height(Spacing.s2))
        MetaText(PasswordChangeCopy.RECOVERY_KIT_NOTE)
        Spacer(Modifier.height(Spacing.s4))
        PasswordField(
            input = currentPassword,
            label = PasswordChangeCopy.CURRENT_PASSWORD,
            autoFocus = false,
            onSubmit = onContinue,
        )
        Spacer(Modifier.height(Spacing.s2))
        MetaText(PasswordChangeCopy.CURRENT_PASSWORD_NOTE)
        ErrorText(problem?.let(PasswordChangeCopy::problem), Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
fun PasswordChangeNewPasswordScreen(
    newPassword: PasswordInput,
    confirmation: PasswordInput,
    livePolicy: PolicyRule?,
    problem: PasswordChangeProblem?,
    busy: Boolean,
    onNewPasswordChanged: () -> Unit,
    onChange: () -> Unit,
    onBack: () -> Unit,
    pausesSync: Boolean = false,
    onCancel: () -> Unit = {},
) {
    PageScreen(
        header = { PageHeader(PasswordChangeCopy.TITLE, onBack = if (busy) null else onBack) },
        bottom = { PrimaryButton(PasswordChangeCopy.ACTION, onChange, enabled = !busy) },
    ) {
        MetaText(PasswordChangeCopy.STEP_NEW_PASSWORD)
        Spacer(Modifier.height(Spacing.s5))
        if (pausesSync) {
            BodyText(PasswordChangeCopy.SYNC_PAUSE_BODY)
            Spacer(Modifier.height(Spacing.s3))
            SecondaryButton(PasswordChangeCopy.SYNC_PAUSE_CANCEL, onCancel, enabled = !busy)
            Spacer(Modifier.height(Spacing.s5))
        }
        PasswordField(
            input = newPassword,
            label = PasswordChangeCopy.NEW_PASSWORD,
            enabled = !busy,
            imeAction = EditorInfo.IME_ACTION_NEXT,
            onChanged = onNewPasswordChanged,
        )
        Spacer(Modifier.height(Spacing.s4))
        PasswordField(
            input = confirmation,
            label = PasswordChangeCopy.CONFIRM_NEW_PASSWORD,
            enabled = !busy,
            autoFocus = false,
            onSubmit = { if (!busy) onChange() },
        )
        Spacer(Modifier.height(Spacing.s2))
        MetaText(PasswordChangeCopy.NEW_PASSWORD_HINT)
        val message = problem?.let(PasswordChangeCopy::problem) ?: livePolicy?.let(Copy::policyMessage)
        ErrorText(message, Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
fun PasswordChangeKitScreen(
    kit: ByteArray?,
    replacement: Boolean = false,
    readable: Boolean,
    saved: Boolean,
    problem: PasswordChangeProblem?,
    onToggleReadable: () -> Unit,
    onSave: () -> Unit,
    onContinue: () -> Unit,
) {
    KitPage(
        title = PasswordChangeCopy.KIT_TITLE,
        body = if (replacement) "This kit replaces your old one. Sesame will not show it again." else PasswordChangeCopy.KIT_BODY,
        kit = kit,
        readable = readable,
        saved = saved,
        error = problem?.let(PasswordChangeCopy::problem),
        onToggleReadable = onToggleReadable,
        onSave = onSave,
        onContinue = onContinue,
    )
}

@Composable
fun PasswordChangeConfirmScreen(
    groups: List<Int>,
    first: PasswordInput,
    second: PasswordInput,
    problem: PasswordChangeProblem?,
    onVerify: () -> Unit,
    onShowKit: () -> Unit,
) {
    ConfirmKitPage(
        groups = groups,
        first = first,
        second = second,
        error = problem?.let(PasswordChangeCopy::problem),
        busy = false,
        onVerify = onVerify,
        onShowKit = onShowKit,
    )
}

@Composable
fun PasswordChangeDoneScreen(safetyCopiesRemaining: UInt?, onDone: () -> Unit, replacement: Boolean = false) {
    PageScreen(
        header = { PageHeader(if (replacement) "Recovery kit replaced" else PasswordChangeCopy.DONE_TITLE) },
        bottom = { PrimaryButton(PasswordChangeCopy.DONE_ACTION, onDone) },
    ) {
        BodyText(if (replacement) "Your new recovery kit is the only one that works now." else PasswordChangeCopy.DONE_BODY)
        PasswordChangeCopy.leftoverCopies(safetyCopiesRemaining)?.let {
            Spacer(Modifier.height(Spacing.s3))
            ErrorText(it)
        }
    }
}

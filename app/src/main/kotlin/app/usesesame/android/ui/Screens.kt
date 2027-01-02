package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import app.usesesame.android.R
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.LoginSummary

private val WelcomeStepIcons = listOf(
    R.drawable.ic_onboard_password,
    R.drawable.ic_onboard_kit,
    R.drawable.ic_onboard_check,
)

@Composable
fun WelcomeScreen(
    error: String?,
    onCreate: () -> Unit,
    onBringVault: () -> Unit,
) {
    DoorScreen(Copy.WELCOME_TITLE) {
        BodyText(Copy.WELCOME_BODY, textAlign = TextAlign.Center)
        Column(Modifier.padding(vertical = Spacing.s3)) {
            Copy.WELCOME_STEPS.forEachIndexed { index, step ->
                IconLine(WelcomeStepIcons[index], step, order = index + 1)
            }
        }
        ErrorText(error, Modifier.padding(bottom = Spacing.s2))
        ButtonStack {
            PrimaryButton(Copy.WELCOME_CREATE, onCreate)
            SecondaryButton(Copy.WELCOME_HAVE_VAULT, onBringVault)
        }
    }
}

@Composable
fun UnlockScreen(
    title: String,
    body: String?,
    password: PasswordInput,
    error: String?,
    busy: Boolean,
    onUnlock: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    fieldLabel: String = Copy.MASTER_PASSWORD,
    onBiometric: (() -> Unit)? = null,
) {
    DoorScreen(title, turning = busy) {
        if (body != null) BodyText(body, Modifier.padding(bottom = Spacing.s2), textAlign = TextAlign.Center)
        PasswordField(
            input = password,
            label = fieldLabel,
            modifier = Modifier.shakeOn(error),
            enabled = !busy,
            autoFocus = onBiometric == null,
            onSubmit = { if (!busy) onUnlock() },
        )
        ErrorText(error, Modifier.fillMaxWidth().padding(top = Spacing.s2))
        PrimaryButton(Copy.UNLOCK, onUnlock, Modifier.padding(top = Spacing.s3), enabled = !busy)
        if (onBiometric != null) {
            SecondaryButton(BiometricCopy.USE, onBiometric, Modifier.padding(top = Spacing.s2), enabled = !busy)
        }
        TextAction(secondaryLabel, onSecondary, Modifier.padding(top = Spacing.s1), enabled = !busy)
    }
}

@Composable
fun BringVaultScreen(
    onBack: () -> Unit,
    onFromComputer: (() -> Unit)?,
    onFromFile: () -> Unit,
    onJoinSync: (() -> Unit)? = null,
) {
    BackHandler(onBack = onBack)
    PageScreen(header = { PageHeader(Copy.BRING_TITLE, onBack = onBack) }) {
        Spacer(Modifier.height(Spacing.s2))
        CardList(
            listOfNotNull<@Composable () -> Unit>(
                onFromComputer?.let { open ->
                    { NavigationRow(Copy.BRING_COMPUTER, open, Modifier, Copy.BRING_COMPUTER_DETAIL, R.drawable.ic_onboard_computer) }
                },
                { NavigationRow(Copy.BRING_FILE, onFromFile, Modifier, Copy.BRING_FILE_DETAIL, R.drawable.ic_onboard_file) },
                onJoinSync?.let { join ->
                    { NavigationRow(Copy.BRING_SYNC, join, Modifier, Copy.BRING_SYNC_DETAIL, R.drawable.ic_onboard_sync) }
                },
            ),
        ) { row -> row() }
    }
}

@Composable
fun PasswordScreen(
    title: String,
    body: String?,
    actionLabel: String,
    password: PasswordInput,
    error: String?,
    busy: Boolean,
    onAction: () -> Unit,
    secondaryLabel: String?,
    onSecondary: () -> Unit,
    header: (@Composable () -> Unit)? = null,
    fieldLabel: String = Copy.MASTER_PASSWORD,
    onBack: (() -> Unit)? = null,
    subtitle: String? = null,
    destructiveAction: Boolean = false,
    autoFocus: Boolean = true,
) {
    PageScreen(
        header = {
            Column {
                if (header == null) {
                    PageHeader(title, onBack = onBack)
                } else {
                    header()
                }
                subtitle?.let { MetaText(it, Modifier.padding(bottom = Spacing.s2)) }
            }
        },
        bottom = {
            ButtonStack {
                if (destructiveAction) {
                    DangerButton(actionLabel, onAction, enabled = !busy)
                } else {
                    PrimaryButton(actionLabel, onAction, enabled = !busy)
                }
                if (secondaryLabel != null) {
                    TextAction(secondaryLabel, onSecondary, Modifier.fillMaxWidth(), enabled = !busy)
                }
            }
        },
    ) {
        if (body != null) {
            BodyText(body)
            Spacer(Modifier.height(Spacing.s3))
        }
        PasswordField(
            input = password,
            label = fieldLabel,
            modifier = Modifier.shakeOn(error),
            enabled = !busy,
            autoFocus = autoFocus,
            onSubmit = { if (!busy) onAction() },
        )
        Spacer(Modifier.height(Spacing.s2))
        ErrorText(error)
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
fun FillHeader(appLabel: String, packageName: String, onBack: (() -> Unit)? = null) {
    Column {
        PageHeader(Copy.fillTitle(appLabel), onBack = onBack)
        MetaText(packageName, Modifier.padding(top = Spacing.s1))
    }
}

@Composable
fun FillPickScreen(
    appLabel: String,
    packageName: String,
    logins: List<LoginSummary>,
    filter: TextFieldState,
    error: String?,
    onPick: (LoginSummary) -> Unit,
    onCancel: () -> Unit,
    emptyMessage: String = Copy.NO_MATCHES,
) {
    val query = filter.text.toString().trim()
    val shown = if (query.isEmpty()) {
        logins
    } else {
        logins.filter {
            it.title.contains(query, ignoreCase = true) ||
                it.username.contains(query, ignoreCase = true) ||
                it.site.contains(query, ignoreCase = true)
        }
    }
    PageScreen(
        header = { FillHeader(appLabel, packageName) },
        scrolls = false,
        bottom = { TextAction(Copy.CANCEL, onCancel, Modifier.fillMaxWidth()) },
    ) {
        if (logins.isEmpty()) {
            ErrorText(error, Modifier.padding(top = Spacing.s2))
            BodyText(emptyMessage, Modifier.padding(vertical = Spacing.s3))
            Spacer(Modifier.weight(1f))
            return@PageScreen
        }
        FilterField(filter, Copy.FILTER)
        ErrorText(error, Modifier.padding(top = Spacing.s2))
        Spacer(Modifier.height(Spacing.s3))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        if (shown.isEmpty()) {
            MetaText(Copy.NO_MATCHES, Modifier.padding(vertical = Spacing.s4))
            Spacer(Modifier.weight(1f))
        } else {
            LoginList(shown, onPick, Modifier.weight(1f))
        }
    }
}

@Composable
fun FillConfirmScreen(
    appLabel: String,
    packageName: String,
    login: LoginSummary,
    fillsPassword: Boolean,
    error: String?,
    busy: Boolean,
    onFill: () -> Unit,
    onCancel: () -> Unit,
) {
    val who = login.username.ifEmpty { login.title }
    PageScreen(
        header = { PageHeader(Copy.confirmTitle(who, appLabel)) },
        bottom = {
            ButtonStack {
                PrimaryButton(Copy.FILL, onFill, enabled = !busy)
                SecondaryButton(Copy.CANCEL, onCancel, enabled = !busy)
            }
        },
    ) {
        BodyText(Copy.confirmBody(packageName, fillsPassword))
        Spacer(Modifier.height(Spacing.s2))
        ErrorText(error)
    }
}

@Composable
fun FillRefusedScreen(message: String, onClose: () -> Unit) {
    PageScreen(
        header = { PageHeader(Copy.REFUSED_TITLE) },
        bottom = { PrimaryButton(Copy.CLOSE, onClose) },
    ) {
        BodyText(message)
    }
}

package app.usesesame.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.LoginSummary

@Composable
fun ImportIntroScreen(
    error: String?,
    onChooseFile: () -> Unit,
    onCreate: (() -> Unit)? = null,
    onLinkPc: (() -> Unit)? = null,
) {
    PageScreen(
        header = { PageHeader(Copy.IMPORT_TITLE) },
        bottom = {
            ErrorText(error)
            Spacer(Modifier.height(Spacing.s2))
            ButtonStack {
                PrimaryButton(Copy.IMPORT_CHOOSE, onChooseFile)
                if (onLinkPc != null) SecondaryButton(PcLinkCopy.FIRST_SETUP_TITLE, onLinkPc)
                if (onCreate != null) SecondaryButton(Copy.CREATE_VAULT, onCreate)
            }
        },
    ) {
        BodyText(Copy.IMPORT_BODY)
        if (onLinkPc != null) {
            Spacer(Modifier.height(Spacing.s3))
            BodyText(PcLinkCopy.INTRO_FIRST)
        }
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
) {
    PageScreen(
        header = {
            if (header == null) {
                PageHeader(title, onBack = onBack)
            } else {
                header()
            }
            subtitle?.let { MetaText(it) }
        },
        bottom = {
            ButtonStack {
                if (destructiveAction) {
                    TextAction(
                        actionLabel,
                        onAction,
                        Modifier.fillMaxWidth(),
                        enabled = !busy,
                        destructive = true,
                    )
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
            enabled = !busy,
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
        BodyText(Copy.confirmBody(login.title, packageName))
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

package app.usesesame.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.LoginSummary

@Composable
fun ImportIntroScreen(error: String?, onChooseFile: () -> Unit) {
    ScreenFrame {
        ScreenTitle(Copy.IMPORT_TITLE)
        Spacer(Modifier.height(Spacing.s3))
        BodyText(Copy.IMPORT_BODY)
        Spacer(Modifier.height(Spacing.s5))
        ErrorText(error)
        Spacer(Modifier.height(Spacing.s3))
        PrimaryButton(Copy.IMPORT_CHOOSE, onChooseFile)
    }
}

@Composable
fun PasswordScreen(
    title: String,
    body: String?,
    actionLabel: String,
    password: TextFieldState,
    error: String?,
    busy: Boolean,
    onAction: () -> Unit,
    secondaryLabel: String?,
    onSecondary: () -> Unit,
    header: @Composable () -> Unit = { ScreenTitle(title) },
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    ScreenFrame {
        header()
        if (body != null) {
            Spacer(Modifier.height(Spacing.s3))
            BodyText(body)
        }
        Spacer(Modifier.height(Spacing.s5))
        PasswordField(
            state = password,
            label = Copy.MASTER_PASSWORD,
            enabled = !busy,
            onSubmit = { if (!busy) onAction() },
            focusRequester = focus,
        )
        Spacer(Modifier.height(Spacing.s2))
        ErrorText(error)
        Spacer(Modifier.height(Spacing.s4))
        ButtonStack {
            PrimaryButton(actionLabel, onAction, enabled = !busy)
            if (secondaryLabel != null) TextAction(secondaryLabel, onSecondary, Modifier.fillMaxWidth(), enabled = !busy)
        }
    }
}

@Composable
fun VaultScreen(
    vaultName: String,
    logins: List<LoginSummary>,
    autofillSelected: Boolean,
    onLock: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
) {
    ScreenFrame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScreenTitle(vaultName, Modifier.weight(1f))
            TextAction(Copy.LOCK, onLock)
        }
        Spacer(Modifier.height(Spacing.s4))
        SectionLabel(Copy.AUTOFILL)
        Spacer(Modifier.height(Spacing.s1))
        BodyText(if (autofillSelected) Copy.AUTOFILL_SELECTED else Copy.AUTOFILL_NOT_SELECTED)
        Spacer(Modifier.height(Spacing.s3))
        SecondaryButton(Copy.AUTOFILL_SETTINGS, onOpenAutofillSettings)
        Spacer(Modifier.height(Spacing.s5))
        Row(verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(Copy.LOGINS, Modifier.weight(1f))
            MetaText(Copy.loginCount(logins.size))
        }
        Spacer(Modifier.height(Spacing.s2))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        if (logins.isEmpty()) {
            MetaText(Copy.NO_LOGINS, Modifier.padding(vertical = Spacing.s4))
        } else {
            LoginList(logins, onPick = null, modifier = Modifier.weight(1f))
        }
    }
}

@Composable
fun FillHeader(appLabel: String, packageName: String) {
    Column {
        ScreenTitle(Copy.fillTitle(appLabel))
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
    ScreenFrame {
        FillHeader(appLabel, packageName)
        Spacer(Modifier.height(Spacing.s4))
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
        TextAction(Copy.CANCEL, onCancel, Modifier.fillMaxWidth())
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
    ScreenFrame {
        ScreenTitle(Copy.confirmTitle(who, appLabel))
        Spacer(Modifier.height(Spacing.s3))
        BodyText(Copy.confirmBody(login.title, packageName))
        Spacer(Modifier.height(Spacing.s2))
        ErrorText(error)
        Spacer(Modifier.weight(1f))
        ButtonStack {
            PrimaryButton(Copy.FILL, onFill, enabled = !busy)
            SecondaryButton(Copy.CANCEL, onCancel, enabled = !busy)
        }
    }
}

@Composable
fun FillRefusedScreen(message: String, onClose: () -> Unit) {
    ScreenFrame {
        ScreenTitle(Copy.REFUSED_TITLE)
        Spacer(Modifier.height(Spacing.s3))
        BodyText(message)
        Spacer(Modifier.weight(1f))
        PrimaryButton(Copy.CLOSE, onClose)
    }
}

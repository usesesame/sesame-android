package app.usesesame.android.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.VaultErrorKind

enum class PreviewScreen {
    ImportIntro,
    ImportPassword,
    Unlock,
    Vault,
    FillUnlock,
    FillPick,
    FillConfirm,
    FillRefused,
}

private val previewLogins = listOf(
    LoginSummary("1", "Example Login", "river.otter@example.test", "login.example.test"),
    LoginSummary("2", "Example Mail", "river.otter", "mail.example.test"),
    LoginSummary("3", "Example Shop", "otter.river@example.test", "shop.example.test"),
)

@Composable
fun PreviewGallery(screen: PreviewScreen, dark: Boolean = false, fontScale: Float = 1f) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        SesameTheme(dark = dark) {
            val password = remember { TextFieldState("fictional") }
            val filter = remember { TextFieldState() }
            when (screen) {
                PreviewScreen.ImportIntro -> ImportIntroScreen(null) {}
                PreviewScreen.ImportPassword -> PasswordScreen(
                    title = Copy.IMPORT_PASSWORD_TITLE,
                    body = Copy.IMPORT_PASSWORD_BODY,
                    actionLabel = Copy.IMPORT_CONFIRM,
                    password = password,
                    error = Copy.errorMessage(VaultErrorKind.UnlockFailed),
                    busy = false,
                    onAction = {},
                    secondaryLabel = Copy.IMPORT_CHOOSE_ANOTHER,
                    onSecondary = {},
                )
                PreviewScreen.Unlock -> PasswordScreen(
                    title = Copy.UNLOCK_TITLE,
                    body = null,
                    actionLabel = Copy.UNLOCK,
                    password = password,
                    error = null,
                    busy = false,
                    onAction = {},
                    secondaryLabel = null,
                    onSecondary = {},
                )
                PreviewScreen.Vault -> VaultScreen("Example vault", previewLogins, false, {}, {})
                PreviewScreen.FillUnlock -> PasswordScreen(
                    title = Copy.fillTitle("Example Login"),
                    body = null,
                    actionLabel = Copy.UNLOCK,
                    password = password,
                    error = null,
                    busy = false,
                    onAction = {},
                    secondaryLabel = Copy.CANCEL,
                    onSecondary = {},
                    header = { FillHeader("Example Login", "app.usesesame.android.filltarget") },
                )
                PreviewScreen.FillPick -> FillPickScreen(
                    appLabel = "Example Login",
                    packageName = "app.usesesame.android.filltarget",
                    logins = previewLogins,
                    filter = filter,
                    error = null,
                    onPick = {},
                    onCancel = {},
                )
                PreviewScreen.FillConfirm -> FillConfirmScreen(
                    appLabel = "Example Login",
                    packageName = "app.usesesame.android.filltarget",
                    login = previewLogins.first(),
                    error = null,
                    busy = false,
                    onFill = {},
                    onCancel = {},
                )
                PreviewScreen.FillRefused -> FillRefusedScreen(
                    Copy.refusalMessage(FillRefusal.UnsafeRequester(RefusalReason.OwnPackage)),
                    onClose = {},
                )
            }
        }
    }
}

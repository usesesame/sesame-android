package app.usesesame.android.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.generator.PassphraseOptions
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.VaultErrorKind

enum class PreviewScreen {
    ImportIntro,
    ImportPassword,
    Unlock,
    Vault,
    VaultAll,
    VaultSearch,
    VaultKind,
    VaultNoResults,
    Codes,
    Settings,
    Generator,
    GeneratorPassphrase,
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

private val previewItems = listOf(
    ItemSummary("1", ItemKind.Login, "Example mail", "river.otter@example.test", true, 900UL),
    ItemSummary("2", ItemKind.Login, "Example shop", "otter.river", false, 800UL),
    ItemSummary("3", ItemKind.Card, "Example card", "Fictional Visa", true, null),
    ItemSummary("4", ItemKind.SecureNote, "Example note", "", false, 700UL),
    ItemSummary("5", ItemKind.Identity, "Example identity", "River Otter", false, null),
    ItemSummary("6", ItemKind.WifiNetwork, "Example router", "ExampleNet", false, null),
    ItemSummary("7", ItemKind.SshKey, "Example server", "ed25519", false, 600UL),
    ItemSummary("8", ItemKind.SoftwareLicense, "Example editor", "Example Studio", false, null),
    ItemSummary("9", ItemKind.Document, "Example permit", "Residence card", false, null),
    ItemSummary("10", ItemKind.CustomRecord, "Example locker", "", false, null),
)

private val previewHome = VaultContent.Home(
    favourites = previewItems.filter { it.favourite },
    recent = previewItems.filter { it.lastUsedAt != null }.sortedByDescending { it.lastUsedAt },
)

@Composable
fun PreviewGallery(screen: PreviewScreen, dark: Boolean = false, fontScale: Float = 1f) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        SesameTheme(dark = dark) {
            val password = remember { PasswordInput("fictional") }
            val filter = remember { TextFieldState() }
            val search = remember { TextFieldState("river") }
            val noResults = remember { TextFieldState("zzz") }
            val empty = remember { TextFieldState() }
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
                PreviewScreen.Vault -> PreviewFrame(Destination.Vault) {
                    VaultScreen("Example vault", empty, null, previewHome, {}, {})
                }
                PreviewScreen.VaultAll -> PreviewFrame(Destination.Vault) {
                    VaultScreen("Example vault", empty, null, VaultContent.Items(previewItems, false), {}, {})
                }
                PreviewScreen.VaultSearch -> PreviewFrame(Destination.Vault) {
                    VaultScreen(
                        "Example vault",
                        search,
                        null,
                        VaultContent.Items(previewItems.filter { "${it.title} ${it.subtitle}".contains("river", ignoreCase = true) }, true),
                        {},
                        {},
                    )
                }
                PreviewScreen.VaultKind -> PreviewFrame(Destination.Vault) {
                    VaultScreen(
                        "Example vault",
                        empty,
                        ItemKind.Login,
                        VaultContent.Items(previewItems.filter { it.kind == ItemKind.Login }, false),
                        {},
                        {},
                    )
                }
                PreviewScreen.VaultNoResults -> PreviewFrame(Destination.Vault) {
                    VaultScreen("Example vault", noResults, ItemKind.Card, VaultContent.Items(emptyList(), true), {}, {})
                }
                PreviewScreen.Codes -> PreviewFrame(Destination.Codes) { CodesScreen() }
                PreviewScreen.Settings -> PreviewFrame(Destination.Settings) {
                    SettingsScreen(autofillSelected = false, onLock = {}, onOpenAutofillSettings = {})
                }
                PreviewScreen.Generator -> PreviewFrame(Destination.Vault) {
                    GeneratorScreen(
                        mode = GeneratorMode.Password,
                        onSelectMode = {},
                        password = PasswordOptions(),
                        onPassword = {},
                        passphrase = PassphraseOptions(),
                        onPassphrase = {},
                        value = "k7Vq-Pm4#xTr9Ww2eHc6",
                        entropyBits = 126,
                        copied = true,
                        failed = false,
                        onRegenerate = {},
                        onCopy = {},
                        onClose = {},
                    )
                }
                PreviewScreen.GeneratorPassphrase -> PreviewFrame(Destination.Vault) {
                    GeneratorScreen(
                        mode = GeneratorMode.Passphrase,
                        onSelectMode = {},
                        password = PasswordOptions(),
                        onPassword = {},
                        passphrase = PassphraseOptions(),
                        onPassphrase = {},
                        value = "Cactus-Lantern-Meadow7-Orbit-Quill-Harbor",
                        entropyBits = 83,
                        copied = false,
                        failed = false,
                        onRegenerate = {},
                        onCopy = {},
                        onClose = {},
                    )
                }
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

@Composable
private fun PreviewFrame(destination: Destination, content: @Composable () -> Unit) {
    MainFrame(destination = destination, onSelect = {}, content = content)
}

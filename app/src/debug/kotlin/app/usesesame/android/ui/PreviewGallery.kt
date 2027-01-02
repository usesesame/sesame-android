package app.usesesame.android.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.usesesame.android.autofill.FillRefusal
import app.usesesame.android.autofill.RefusalReason
import app.usesesame.android.biometric.BiometricSensor
import app.usesesame.android.generator.PassphraseOptions
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.sync.SyncBlocker
import app.usesesame.android.sync.SyncOverview
import app.usesesame.android.sync.SyncRunSummary
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.HistoryEntry
import app.usesesame.android.vault.TrashEntry
import app.usesesame.android.vault.VersionOperation
import app.usesesame.android.vault.FindingKind
import app.usesesame.android.vault.HealthCategory
import app.usesesame.android.vault.HealthItem
import app.usesesame.android.vault.HealthReport
import app.usesesame.android.vault.FidelityCounts
import app.usesesame.android.vault.ImportAccounting
import app.usesesame.android.vault.ImportFidelity
import app.usesesame.android.vault.ImportFormat
import app.usesesame.android.vault.ImportPreview
import app.usesesame.android.vault.ImportReason
import app.usesesame.android.vault.ImportReasonCount
import app.usesesame.android.vault.ImportResult
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.ReuseGroup
import app.usesesame.android.vault.SafetyCopy
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemField
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.LoginPasskey
import app.usesesame.android.vault.SecretSlot
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.PolicyRule
import app.usesesame.android.vault.VaultErrorKind
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictDetails
import uniffi.sesame_mobile.SyncConflictSide
import uniffi.sesame_mobile.SyncInspection
import uniffi.sesame_mobile.SyncOutcome

enum class PreviewScreen {
    Welcome,
    BringVault,
    CreateVault,
    CreateVaultProblem,
    CreateVaultSync,
    SetupKit,
    SetupKitSaved,
    SetupVerify,
    SetupDone,
    SetupDoneAutofill,
    SetupStuck,
    PasswordChangeCredentials,
    PasswordChangeNewPassword,
    PasswordChangeKit,
    PasswordChangeConfirm,
    PasswordChangeDone,
    RecoveryUnlock,
    ReplacementAuthorization,
    ReplacementKit,
    ReplacementStatus,
    ReplacementWait,
    ReplacementReady,
    ImportPassword,
    Unlock,
    UnlockBiometric,
    Vault,
    VaultFavourites,
    VaultFilter,
    MoreMenu,
    VaultEmpty,
    VaultSearch,
    VaultKind,
    VaultNoResults,
    Codes,
    DetailLogin,
    DetailCard,
    DetailSshKey,
    DetailCustomRecord,
    GrantPrompt,
    Settings,
    SettingsNothingEnrolled,
    BiometricPassword,
    Health,
    ImportChoose,
    ImportChooseKeepassCsv,
    ImportDatabasePassword,
    ImportDatabaseWrong,
    ImportReview,
    ImportDatabaseReview,
    ImportDone,
    Backups,
    BackupsUnknown,
    BackupsSafetyCopies,
    BackupsPassword,
    BackupsReviewSame,
    BackupsReviewFork,
    BackupsReviewDifferent,
    Generator,
    GeneratorPassphrase,
    FillUnlock,
    FillUnlockBiometric,
    FillPick,
    FillNoMatch,
    FillConfirm,
    FillRefused,
    KindChooser,
    Trash,
    History,
    HistoryRestore,
    Folders,
    FoldersRename,
    FolderDelete,
    FolderChoiceError,
    EditorLoginNew,
    EditorCardEdit,
    EditorWifiNew,
    EditorSshNew,
    EditorCustomNew,
    EditorDiscard,
    SyncLoading,
    SyncNotLinked,
    SyncSelfHosted,
    SyncLinked,
    SyncWaiting,
    SyncJoined,
    SyncConflict,
    SyncNeedsKey,
    SyncKit,
    SyncBackups,
    SyncRestore,
    SyncLeave,
    SyncUnlink,
    SyncIdentityLost,
    SyncRemoved,
    SyncIncompatible,
    SyncOffline,
    SyncServerRefused,
    SyncFork,
    SyncWaitingForKey,
}

private val previewFormats = listOf(
    ImportFormat("bitwarden-json", "Bitwarden JSON (recommended)", false, "json"),
    ImportFormat("bitwarden-csv", "Bitwarden CSV", false, "csv"),
    ImportFormat("onepassword-csv", "1Password CSV", false, "csv"),
    ImportFormat("keepass-kdbx", "KeePassXC", false, "kdbx"),
    ImportFormat("keepass-csv", "KeePass CSV", false, "csv"),
    ImportFormat("aegis-json", "Aegis JSON", true, "json"),
    ImportFormat("2fas-json", "2FAS JSON", true, "json"),
)

private val previewFidelity = FidelityCounts(12, 2, 1, 1, 0)

private val previewImport = ImportPreview(
    token = "preview",
    totalEntries = 14,
    alreadySaved = 3,
    duplicateEntries = 0,
    missingUrls = 3,
    invalidUrls = 1,
    noTotp = 11,
    invalidTotp = 0,
    preservedLegacyFields = 4,
    secureNotes = 3,
    cards = 1,
    identities = 1,
    sshKeys = 1,
    documents = 0,
    partsNotImported = 0,
    referencesNotFollowed = 0,
    codesKeptHidden = 0,
    passkeysNotImported = 2,
    intentionallyOmittedItems = 1,
    accounting = ImportAccounting(
        supplied = 22,
        accepted = 20,
        retained = 0,
        unsupported = 1,
        malformed = 1,
        reasons = listOf(
            ImportReasonCount(ImportReason.UnsupportedItemType, 1),
            ImportReasonCount(ImportReason.UnreadableRow, 1),
        ),
    ),
    fidelity = ImportFidelity(
        previewFidelity,
        previewFidelity,
        previewFidelity,
        previewFidelity,
        previewFidelity,
        previewFidelity,
        previewFidelity,
    ),
)

private val previewDatabaseFile = PickedExport(name = { "home.kdbx" }, read = { ByteArray(0) })

private val previewDatabase = previewImport.copy(
    invalidUrls = 0,
    secureNotes = 0,
    cards = 0,
    identities = 0,
    sshKeys = 0,
    documents = 2,
    partsNotImported = 1,
    referencesNotFollowed = 1,
    codesKeptHidden = 1,
    passkeysNotImported = 1,
    accounting = ImportAccounting(14, 14, 0, 0, 0, emptyList()),
)

private val noImportActions = ImportActions({}, {}, {}, {}, {}, {}, {}, {})

private fun importUi(stage: ImportStage, format: String = "bitwarden-json", error: String? = null) = ImportUi(
    stage = stage,
    formats = previewFormats,
    selectedId = format,
    skipExactDuplicates = true,
    error = error,
)

private val previewBackupStatus = BackupStatus(
    vaultName = "Example vault",
    revision = 12UL,
    itemCount = 24,
    changedOnPhone = false,
    baselineKnown = true,
    baselineSetAt = 1_793_000_000UL,
)

private val previewBackupUnknown = BackupStatus(
    vaultName = "Example vault",
    revision = 12UL,
    itemCount = 24,
    changedOnPhone = true,
    baselineKnown = false,
    baselineSetAt = null,
)

private val previewSafetyCopies = listOf(
    SafetyCopy("sesame-before-restore-1.sesame", "restore", 1_793_100_000UL, 8_192UL),
    SafetyCopy("sesame-before-import-2.sesame", "import", 1_792_900_000UL, 7_168UL),
    SafetyCopy("sesame-before-migration-3.sesame", "migration", 1_792_000_000UL, 6_144UL),
)

private fun previewInspection(case: ReplaceCase, backupIsOlder: Boolean = false, setupComplete: Boolean = true) =
    BackupInspection(
        token = "preview",
        vaultName = if (case == ReplaceCase.DifferentVault) "Example travel vault" else "Example vault",
        itemCount = 31,
        loginCount = 22,
        backupRevision = if (backupIsOlder) 9UL else 12UL,
        phoneRevision = 12UL,
        sameVault = case != ReplaceCase.DifferentVault,
        changedOnPhone = case == ReplaceCase.SameVaultChangedOnPhone,
        backupIsOlder = backupIsOlder,
        setupComplete = setupComplete,
        case = case,
    )

private val noBackupsActions = BackupsActions({}, {}, {}, {}, {}, {}, {}, {}, {}, {})

private fun backupsUi(
    stage: BackupsStage = BackupsStage.Overview,
    status: BackupStatus? = previewBackupStatus,
    deleteCandidate: SafetyCopy? = null,
    passwordError: String? = null,
    notice: String? = null,
) = BackupsUi(
    stage = stage,
    status = status,
    safetyCopies = previewSafetyCopies,
    error = null,
    notice = notice,
    passwordError = passwordError,
    saving = false,
    deleteCandidate = deleteCandidate,
    deleting = false,
)

private val previewKit = "ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2".toByteArray()

private val previewLogins = listOf(
    LoginSummary("1", "Example Login", "river.otter@example.test", "login.example.test", likely = true),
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
    allItems = previewItems.sortedBy { it.title.lowercase() },
)

private fun previewDetail(
    kind: ItemKind,
    title: String,
    fields: List<ItemField>,
    secrets: List<SecretSlot>,
    folderName: String? = "Travel desk",
    tags: List<String> = emptyList(),
    hasTotp: Boolean = false,
    passkeys: List<LoginPasskey> = emptyList(),
) = ItemDetail(
    id = "preview",
    kind = kind,
    revision = 1u,
    title = title,
    favourite = true,
    folderId = folderName?.let { "folder" },
    folderName = folderName,
    tags = tags,
    createdAt = 0UL,
    updatedAt = 0UL,
    fields = fields,
    secrets = secrets,
    hasTotp = hasTotp,
    passkeys = passkeys,
)

private fun detailField(key: String, value: String, label: String = "") = ItemField(key, label, value)

private fun detailSlot(key: String, label: String = "") = SecretSlot(key, label, true)

private val previewLoginDetail = previewDetail(
    kind = ItemKind.Login,
    title = "Example mail",
    fields = listOf(
        detailField("username", "river.otter"),
        detailField("email", "river@mailbox.example.test"),
        detailField("url", "https://mail.example.test"),
        detailField("recoveryEmail", "backup@mailbox.example.test"),
        detailField("backupCodeCount", "8"),
        detailField("notes", "Fictional notes about this login."),
    ),
    secrets = listOf(detailSlot("password"), detailSlot("backupCodes")),
    tags = listOf("daily", "shared"),
    hasTotp = true,
    passkeys = listOf(
        LoginPasskey("river.otter", null, 1_780_000_000UL),
        LoginPasskey("river@mailbox.example.test", "id.example.test", 1_780_000_000UL),
    ),
)

private val previewCardDetail = previewDetail(
    kind = ItemKind.Card,
    title = "Example card",
    fields = listOf(
        detailField("cardholderName", "River Otter"),
        detailField("expiryMonth", "04"),
        detailField("expiryYear", "29"),
        detailField("brand", "Fictional Visa"),
    ),
    secrets = listOf(detailSlot("number"), detailSlot("securityCode")),
    folderName = null,
)

private val previewSshDetail = previewDetail(
    kind = ItemKind.SshKey,
    title = "Example server",
    fields = listOf(
        detailField("keyType", "ed25519"),
        detailField("publicKey", "ssh-ed25519 AAAAexamplekey river@example.test"),
    ),
    secrets = listOf(detailSlot("privateKey"), detailSlot("passphrase")),
)

private val previewCustomDetail = previewDetail(
    kind = ItemKind.CustomRecord,
    title = "Example locker",
    fields = listOf(
        detailField("field:0", "Row 4", "Locker row"),
        detailField("notes", "Fictional combination notes."),
    ),
    secrets = listOf(detailSlot("field:1", "Spare code")),
)

private fun previewDetailUi(
    detail: ItemDetail,
    revealed: Map<String, String> = emptyMap(),
    code: CurrentCode? = null,
    notice: String? = null,
) = DetailUi(
    content = DetailContent.Loaded(detail, DetailLayouts.of(detail)),
    revealed = revealed,
    code = code,
    codeUnavailable = false,
    notice = notice,
    failure = null,
)

private val previewDetailActions = DetailActions({}, {}, {}, {}, { _, _ -> }, {})

private val previewCodeRows = listOf(
    CodeRow("1", "Example bank", "river.otter", CurrentCode("482913", 21, 30)),
    CodeRow("2", "Example mail", "river@mailbox.example.test", CurrentCode("075318", 4, 30)),
)

private val previewHealth = HealthReport(
    loginCount = 12,
    cleanCount = 6,
    categories = listOf(
        HealthCategory(
            FindingKind.Reused,
            3,
            listOf(
                HealthItem("1", "Example mail", "river.otter@example.test", listOf(FindingKind.Reused)),
                HealthItem("2", "Example shop", "otter.river", listOf(FindingKind.Reused)),
                HealthItem("3", "Example forum", "river", listOf(FindingKind.Reused, FindingKind.Old)),
            ),
        ),
        HealthCategory(FindingKind.CompromisedPattern, 0, emptyList()),
        HealthCategory(
            FindingKind.Weak,
            1,
            listOf(HealthItem("4", "Example router login", "admin", listOf(FindingKind.Weak, FindingKind.Common))),
        ),
        HealthCategory(
            FindingKind.Common,
            1,
            listOf(HealthItem("4", "Example router login", "admin", listOf(FindingKind.Weak, FindingKind.Common))),
        ),
        HealthCategory(
            FindingKind.Old,
            1,
            listOf(HealthItem("3", "Example forum", "river", listOf(FindingKind.Reused, FindingKind.Old))),
        ),
        HealthCategory(
            FindingKind.Duplicate,
            1,
            listOf(HealthItem("5", "Example shop", "otter.river", listOf(FindingKind.Duplicate))),
        ),
        HealthCategory(
            FindingKind.MissingWebsite,
            1,
            listOf(HealthItem("6", "Example library", "river.otter", listOf(FindingKind.MissingWebsite))),
        ),
        HealthCategory(
            FindingKind.MissingTwoFactor,
            1,
            listOf(HealthItem("7", "Example bank", "river.otter", listOf(FindingKind.MissingTwoFactor))),
        ),
        HealthCategory(
            FindingKind.MissingRecovery,
            1,
            listOf(HealthItem("8", "Example forum", "river.otter", listOf(FindingKind.MissingRecovery))),
        ),
        HealthCategory(
            FindingKind.ExpiredCard,
            1,
            listOf(HealthItem("9", "Example travel card", "Fictional debit", listOf(FindingKind.ExpiredCard), ItemKind.Card)),
        ),
        HealthCategory(
            FindingKind.ExpiringCard,
            1,
            listOf(HealthItem("10", "Example shop card", "Fictional credit", listOf(FindingKind.ExpiringCard), ItemKind.Card)),
        ),
        HealthCategory(
            FindingKind.TwoFactorSite,
            1,
            listOf(HealthItem("11", "Example shop", "shop.example.test", listOf(FindingKind.TwoFactorSite))),
        ),
    ),
    reuseGroups = listOf(ReuseGroup(1, listOf("1", "2", "3"))),
)

private val previewTrash = listOf(
    TrashEntry(ItemSummary("1", ItemKind.Login, "Example mail", "river.otter@example.test", false, null), 1_700_000_000UL),
    TrashEntry(ItemSummary("3", ItemKind.Card, "Example card", "Fictional Visa", false, null), 1_699_000_000UL),
)

private val previewHistory = listOf(
    HistoryEntry("v2", 1_700_000_000UL, VersionOperation.Edit, listOf("password", "notes")),
)

private val previewFolderList = listOf(Folder("folder-travel", "Travel desk"), Folder("folder-home", "Home and family"))

@Composable
fun PreviewGallery(screen: PreviewScreen, dark: Boolean = false, fontScale: Float = 1f) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
        SesameTheme(dark = dark) {
            val password = remember { PasswordInput("fictional") }
            val confirmation = remember { PasswordInput("fictional") }
            val setupName = remember { TextFieldState(Copy.DEFAULT_VAULT_NAME) }
            val filter = remember { TextFieldState() }
            val search = remember { TextFieldState("river") }
            val noResults = remember { TextFieldState("zzz") }
            val empty = remember { TextFieldState() }
            val renameFolder = remember { TextFieldState("Travel desk") }
            when (screen) {
                PreviewScreen.Welcome -> WelcomeScreen(error = null, onCreate = {}, onBringVault = {})
                PreviewScreen.BringVault -> BringVaultScreen(
                    onBack = {},
                    onFromComputer = {},
                    onFromFile = {},
                    onJoinSync = {},
                )
                PreviewScreen.CreateVault -> CreateVaultScreen(
                    name = setupName,
                    password = password,
                    confirmation = confirmation,
                    problem = null,
                    busy = false,
                    onCreate = {},
                    onCancel = {},
                )
                PreviewScreen.CreateVaultSync -> CreateVaultScreen(
                    name = setupName,
                    password = password,
                    confirmation = confirmation,
                    problem = null,
                    busy = false,
                    onCreate = {},
                    onCancel = {},
                    forSync = true,
                )
                PreviewScreen.CreateVaultProblem -> CreateVaultScreen(
                    name = setupName,
                    password = password,
                    confirmation = confirmation,
                    problem = SetupProblem.Policy(PolicyRule.TooWeak),
                    busy = false,
                    onCreate = {},
                    onCancel = {},
                )
                PreviewScreen.SetupKit -> KitScreen(previewKit, readable = false, saved = false, problem = null, onToggleReadable = {}, onSave = {}, onContinue = {})
                PreviewScreen.SetupKitSaved -> KitScreen(previewKit, readable = true, saved = true, problem = null, onToggleReadable = {}, onSave = {}, onContinue = {})
                PreviewScreen.SetupVerify -> ConfirmKitScreen(
                    groups = listOf(1, 3),
                    first = password,
                    second = confirmation,
                    problem = SetupProblem.GroupsDiffer,
                    busy = false,
                    onVerify = {},
                    onShowKit = {},
                )
                PreviewScreen.SetupDone -> SetupDoneScreen(
                    autofillSelected = false,
                    onOpen = {},
                    onAction = {},
                )
                PreviewScreen.SetupDoneAutofill -> SetupDoneScreen(
                    autofillSelected = true,
                    onOpen = {},
                    onAction = {},
                )
                PreviewScreen.SetupStuck -> SetupStuckScreen(
                    problem = SetupProblem.Vault(VaultErrorKind.SetupNotResumable),
                    canRetry = false,
                    onRetry = {},
                    onLock = {},
                )
                PreviewScreen.PasswordChangeCredentials -> PasswordChangeCredentialsScreen(
                    currentPassword = password,
                    recoveryKit = confirmation,
                    problem = PasswordChangeProblem.Vault(VaultErrorKind.WrongRecoveryKit),
                    onContinue = {},
                    onCancel = {},
                )
                PreviewScreen.PasswordChangeNewPassword -> PasswordChangeNewPasswordScreen(
                    newPassword = password,
                    confirmation = confirmation,
                    livePolicy = PolicyRule.TooWeak,
                    problem = null,
                    busy = false,
                    onNewPasswordChanged = {},
                    onChange = {},
                    onBack = {},
                )
                PreviewScreen.PasswordChangeKit -> PasswordChangeKitScreen(
                    kit = previewKit,
                    readable = false,
                    saved = true,
                    problem = null,
                    onToggleReadable = {},
                    onSave = {},
                    onContinue = {},
                )
                PreviewScreen.PasswordChangeConfirm -> PasswordChangeConfirmScreen(
                    groups = listOf(1, 3),
                    first = password,
                    second = confirmation,
                    problem = PasswordChangeProblem.GroupsDiffer,
                    onVerify = {},
                    onShowKit = {},
                )
                PreviewScreen.PasswordChangeDone -> PasswordChangeDoneScreen(safetyCopiesRemaining = 2u, onDone = {})
                PreviewScreen.ReplacementKit -> PasswordChangeKitScreen(
                    kit = previewKit,
                    replacement = true,
                    readable = false,
                    saved = false,
                    problem = null,
                    onToggleReadable = {},
                    onSave = {},
                    onContinue = {},
                )
                PreviewScreen.ReplacementStatus, PreviewScreen.ReplacementWait, PreviewScreen.ReplacementReady, PreviewScreen.ReplacementAuthorization -> RecoveryReplacementScreen(
                    status = when (screen) {
                        PreviewScreen.ReplacementWait -> app.usesesame.android.vault.RecoveryReplacementStatus(true, 172800uL, false)
                        PreviewScreen.ReplacementReady -> app.usesesame.android.vault.RecoveryReplacementStatus(true, 0uL, true)
                        else -> app.usesesame.android.vault.RecoveryReplacementStatus(false, 0uL, false)
                    },
                    error = null,
                    busy = false,
                    authorizing = screen == PreviewScreen.ReplacementAuthorization,
                    onAuthorize = {},
                    onBackFromAuthorization = {},
                    onPassword = {},
                    onCancelRequest = {},
                    onRefresh = {},
                    onClose = {},
                )
                PreviewScreen.RecoveryUnlock -> UnlockScreen(
                    title = "Use recovery kit",
                    body = "You'll choose a new master password next.",
                    password = password,
                    error = null,
                    busy = false,
                    onUnlock = {},
                    secondaryLabel = "Use master password",
                    onSecondary = {},
                    fieldLabel = "Recovery kit",
                )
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
                PreviewScreen.Unlock -> UnlockScreen(
                    title = Copy.UNLOCK_TITLE,
                    body = null,
                    password = password,
                    error = null,
                    busy = false,
                    onUnlock = {},
                    secondaryLabel = "Use recovery kit",
                    onSecondary = {},
                )
                PreviewScreen.UnlockBiometric -> UnlockScreen(
                    title = Copy.UNLOCK_TITLE,
                    body = null,
                    password = password,
                    error = null,
                    busy = false,
                    onUnlock = {},
                    secondaryLabel = "Use recovery kit",
                    onSecondary = {},
                    onBiometric = {},
                )
                PreviewScreen.Vault -> PreviewFrame(Destination.Vault) {
                    VaultScreen(empty, null, null, previewHome, {}, {})
                }
                PreviewScreen.VaultFavourites -> PreviewFrame(Destination.Vault) {
                    VaultScreen(
                        empty,
                        null,
                        VaultShelf.Favourites,
                        VaultContent.Items(previewItems.filter { it.favourite }, false),
                        {},
                        {},
                    )
                }
                PreviewScreen.VaultEmpty -> PreviewFrame(Destination.Vault) {
                    VaultScreen(
                        empty,
                        null,
                        null,
                        VaultContent.Home(emptyList(), emptyList()),
                        {},
                        {},
                        autofillSelected = false,
                    )
                }
                PreviewScreen.VaultSearch -> PreviewFrame(Destination.Vault) {
                    VaultScreen(
                        search,
                        null,
                        null,
                        VaultContent.Items(previewItems.filter { "${it.title} ${it.subtitle}".contains("river", ignoreCase = true) }, true),
                        {},
                        {},
                    )
                }
                PreviewScreen.VaultKind -> PreviewFrame(Destination.Vault) {
                    VaultScreen(
                        empty,
                        ItemKind.Login,
                        null,
                        VaultContent.Items(previewItems.filter { it.kind == ItemKind.Login }, false),
                        {},
                        {},
                    )
                }
                PreviewScreen.VaultNoResults -> PreviewFrame(Destination.Vault) {
                    VaultScreen(noResults, ItemKind.Card, null, VaultContent.Items(emptyList(), true), {}, {})
                }
                PreviewScreen.VaultFilter -> Box(Modifier.fillMaxSize()) {
                    PreviewFrame(Destination.Vault) { VaultScreen(empty, null, null, previewHome, {}, {}) }
                    MenuSurface(
                        rises = false,
                        width = 400.dp,
                        modifier = Modifier.padding(start = 22.dp, top = 68.dp, end = 22.dp),
                    ) { ShelfRows(null, null, {}, {}, {}) }
                }
                PreviewScreen.MoreMenu -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
                    PreviewFrame(Destination.Settings) {
                        SettingsScreen(autofillSelected = false, onOpenAutofillSettings = {})
                    }
                    MenuSurface(rises = true, width = 220.dp, modifier = Modifier.padding(end = 6.dp, bottom = 74.dp)) {
                        MoreRows(Destination.Settings, remember { RootNav(Destination.Settings, {}, {}) }, {}, {})
                    }
                }
                PreviewScreen.Codes -> PreviewFrame(Destination.Codes) {
                    CodesScreen(CodesContent.Loaded(previewCodeRows), null) {}
                }
                PreviewScreen.DetailLogin -> PreviewFrame(Destination.Vault) {
                    ItemDetailScreen(
                        previewDetailUi(
                            previewLoginDetail,
                            code = CurrentCode("482913", 21, 30),
                            notice = Copy.copied("Username"),
                        ),
                        previewDetailActions,
                    )
                }
                PreviewScreen.DetailCard -> PreviewFrame(Destination.Vault) {
                    ItemDetailScreen(
                        previewDetailUi(previewCardDetail, mapOf("number" to "4000 0000 0000 0002")),
                        previewDetailActions,
                    )
                }
                PreviewScreen.DetailSshKey -> PreviewFrame(Destination.Vault) {
                    ItemDetailScreen(
                        previewDetailUi(
                            previewSshDetail,
                            mapOf("privateKey" to "-----BEGIN EXAMPLE KEY-----\nZXhhbXBsZQ==\n-----END EXAMPLE KEY-----"),
                        ),
                        previewDetailActions,
                    )
                }
                PreviewScreen.DetailCustomRecord -> PreviewFrame(Destination.Vault) {
                    ItemDetailScreen(previewDetailUi(previewCustomDetail), previewDetailActions)
                }
                PreviewScreen.GrantPrompt -> PasswordScreen(
                    title = Copy.PRESENCE_TITLE,
                    body = Copy.presenceBody("Password"),
                    actionLabel = Copy.PRESENCE_CONFIRM,
                    password = password,
                    error = Copy.errorMessage(VaultErrorKind.PasswordIncorrect),
                    busy = false,
                    onAction = {},
                    secondaryLabel = Copy.CANCEL,
                    onSecondary = {},
                )
                PreviewScreen.Settings -> PreviewFrame(Destination.Settings) {
                    SettingsScreen(
                        autofillSelected = false,
                        onOpenAutofillSettings = {},
                        syncDetail = SyncCopy.SUMMARY_JOINED,
                        biometricSensor = BiometricSensor.Ready,
                        biometricOn = true,
                    )
                }
                PreviewScreen.SettingsNothingEnrolled -> PreviewFrame(Destination.Settings) {
                    SettingsScreen(
                        autofillSelected = true,
                        onOpenAutofillSettings = {},
                        biometricSensor = BiometricSensor.NothingEnrolled,
                    )
                }
                PreviewScreen.BiometricPassword -> BiometricPasswordScreen(
                    password = password,
                    error = null,
                    busy = false,
                    onTurnOn = {},
                    onBack = {},
                )
                PreviewScreen.Health -> PreviewFrame(Destination.Security) {
                    HealthScreen(
                        content = HealthContent.Loaded(previewHealth, healthLayout(previewHealth)),
                        onOpenItem = {},
                    )
                }
                PreviewScreen.ImportChoose -> ImportScreen(importUi(ImportStage.Choose), password, noImportActions)
                PreviewScreen.ImportChooseKeepassCsv ->
                    ImportScreen(importUi(ImportStage.Choose, "keepass-csv"), password, noImportActions)
                PreviewScreen.ImportDatabasePassword -> ImportScreen(
                    importUi(ImportStage.Password(previewDatabaseFile, "home.kdbx"), "keepass-kdbx"),
                    password,
                    noImportActions,
                )
                PreviewScreen.ImportDatabaseWrong -> ImportScreen(
                    importUi(
                        ImportStage.Password(previewDatabaseFile, "home.kdbx"),
                        "keepass-kdbx",
                        Copy.errorMessage(VaultErrorKind.KeepassWrongPassword),
                    ),
                    password,
                    noImportActions,
                )
                PreviewScreen.ImportDatabaseReview -> ImportScreen(
                    importUi(ImportStage.Review(previewDatabase, "home.kdbx"), "keepass-kdbx"),
                    password,
                    noImportActions,
                )
                PreviewScreen.ImportReview -> ImportScreen(
                    importUi(ImportStage.Review(previewImport, "fictional-export.json")),
                    password,
                    noImportActions,
                )
                PreviewScreen.ImportDone -> ImportScreen(
                    importUi(ImportStage.Done(ImportResult(12, 3, 1, 1, 1, 0, 2, "sesame-before-import-1.sesame"))),
                    password,
                    noImportActions,
                )
                PreviewScreen.Backups -> BackupsScreen(
                    backupsUi(notice = BackupCopy.SAVED),
                    password,
                    noBackupsActions,
                    {},
                )
                PreviewScreen.BackupsUnknown -> BackupsScreen(
                    backupsUi(status = previewBackupUnknown),
                    password,
                    noBackupsActions,
                    {},
                )
                PreviewScreen.BackupsSafetyCopies -> BackupsScreen(
                    backupsUi(deleteCandidate = previewSafetyCopies[1]),
                    password,
                    noBackupsActions,
                    {},
                )
                PreviewScreen.BackupsPassword -> BackupsScreen(
                    backupsUi(
                        stage = BackupsStage.Password(
                            BackupSource.File("Sesame backup 2026-11-02.sesame", PickedExport({ "" }, { ByteArray(0) })),
                        ),
                        passwordError = Copy.errorMessage(VaultErrorKind.BackupWrongSecret),
                    ),
                    password,
                    noBackupsActions,
                    {},
                )
                PreviewScreen.BackupsReviewSame -> BackupsScreen(
                    backupsUi(BackupsStage.Review(previewInspection(ReplaceCase.SameVault, backupIsOlder = true))),
                    password,
                    noBackupsActions,
                    {},
                )
                PreviewScreen.BackupsReviewFork -> BackupsScreen(
                    backupsUi(
                        BackupsStage.Review(
                            previewInspection(ReplaceCase.SameVaultChangedOnPhone, setupComplete = false),
                        ),
                    ),
                    password,
                    noBackupsActions,
                    {},
                )
                PreviewScreen.BackupsReviewDifferent -> BackupsScreen(
                    backupsUi(BackupsStage.Review(previewInspection(ReplaceCase.DifferentVault))),
                    password,
                    noBackupsActions,
                    {},
                )
                PreviewScreen.Generator -> PreviewFrame(Destination.Generator) {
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
                    )
                }
                PreviewScreen.GeneratorPassphrase -> PreviewFrame(Destination.Generator) {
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
                PreviewScreen.FillUnlockBiometric -> PasswordScreen(
                    title = Copy.fillTitle("Example Login"),
                    body = null,
                    actionLabel = Copy.UNLOCK,
                    password = password,
                    error = null,
                    busy = false,
                    onAction = {},
                    secondaryLabel = BiometricCopy.USE,
                    onSecondary = {},
                    header = { FillHeader("Example Login", "app.usesesame.android.filltarget", onBack = {}) },
                    autoFocus = false,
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
                PreviewScreen.FillNoMatch -> FillPickScreen(
                    appLabel = "mail.example.test",
                    packageName = "https://mail.example.test in Chrome",
                    logins = emptyList(),
                    filter = filter,
                    error = null,
                    onPick = {},
                    onCancel = {},
                    emptyMessage = Copy.noLoginToFill("mail.example.test", previewLogins.take(1)),
                )
                PreviewScreen.FillConfirm -> FillConfirmScreen(
                    appLabel = "Example Login",
                    packageName = "app.usesesame.android.filltarget",
                    login = previewLogins.first(),
                    fillsPassword = true,
                    error = null,
                    busy = false,
                    onFill = {},
                    onCancel = {},
                )
                PreviewScreen.FillRefused -> FillRefusedScreen(
                    Copy.refusalMessage(FillRefusal.UnsafeRequester(RefusalReason.OwnPackage)),
                    onClose = {},
                )
                PreviewScreen.KindChooser -> PreviewFrame(Destination.Vault) {
                    KindChooserScreen(onPick = {}, onClose = {})
                }
                PreviewScreen.Trash -> PreviewFrame(Destination.Trash) {
                    TrashScreen(
                        content = ListContent.Loaded(previewTrash),
                        notice = null,
                        failure = null,
                        restoringId = null,
                        onRestore = {},
                    )
                }
                PreviewScreen.History -> PreviewFrame(Destination.Vault) {
                    HistoryScreen(
                        itemTitle = "Example mail",
                        content = ListContent.Loaded(previewHistory),
                        failure = null,
                        onRestore = {},
                        onBack = {},
                    )
                }
                PreviewScreen.HistoryRestore -> ConfirmFrame(
                    title = Copy.RESTORE_VERSION_TITLE,
                    body = Copy.RESTORE_VERSION_BODY,
                    error = null,
                ) {
                    PrimaryButton(Copy.RESTORE_VERSION, {})
                    SecondaryButton(Copy.CANCEL, {})
                }
                PreviewScreen.Folders -> PreviewFrame(Destination.Settings) {
                    FoldersScreen(
                        content = ListContent.Loaded(previewFolderList),
                        newName = empty,
                        renameName = empty,
                        renaming = null,
                        failure = null,
                        working = false,
                        onCreate = {},
                        onStartRename = {},
                        onSaveRename = {},
                        onCancelRename = {},
                        onDelete = {},
                        onBack = {},
                    )
                }
                PreviewScreen.FoldersRename -> PreviewFrame(Destination.Settings) {
                    FoldersScreen(
                        content = ListContent.Loaded(previewFolderList),
                        newName = empty,
                        renameName = renameFolder,
                        renaming = previewFolderList.first(),
                        failure = null,
                        working = false,
                        onCreate = {},
                        onStartRename = {},
                        onSaveRename = {},
                        onCancelRename = {},
                        onDelete = {},
                        onBack = {},
                    )
                }
                PreviewScreen.FolderDelete -> ConfirmFrame(
                    title = Copy.folderDeleteTitle("Travel desk"),
                    body = Copy.FOLDER_DELETE_BODY,
                    error = Copy.errorMessage(VaultErrorKind.StorageFailed),
                ) {
                    DangerButton(Copy.DELETE, {})
                    SecondaryButton(Copy.CANCEL, {})
                }
                PreviewScreen.FolderChoiceError -> FolderChoiceScreen(
                    title = Copy.MOVE_TO_FOLDER,
                    folders = previewFolderList,
                    currentId = "folder-travel",
                    onPick = {},
                    onClose = {},
                    error = Copy.errorMessage(VaultErrorKind.StorageFailed),
                )
                PreviewScreen.EditorLoginNew -> PreviewEditor(::newLoginEditor)
                PreviewScreen.EditorCardEdit -> PreviewEditor(::existingCardEditor)
                PreviewScreen.EditorWifiNew -> PreviewEditor(::newWifiEditor)
                PreviewScreen.EditorSshNew -> PreviewEditor(::newSshEditor)
                PreviewScreen.EditorCustomNew -> PreviewEditor(::newCustomEditor)
                PreviewScreen.EditorDiscard -> PreviewEditor(::discardingEditor)
                PreviewScreen.SyncLoading,
                PreviewScreen.SyncNotLinked,
                PreviewScreen.SyncSelfHosted,
                PreviewScreen.SyncLinked,
                PreviewScreen.SyncWaiting,
                PreviewScreen.SyncJoined,
                PreviewScreen.SyncConflict,
                PreviewScreen.SyncNeedsKey,
                PreviewScreen.SyncKit,
                PreviewScreen.SyncBackups,
                PreviewScreen.SyncRestore,
                PreviewScreen.SyncLeave,
                PreviewScreen.SyncUnlink,
                PreviewScreen.SyncIdentityLost,
                PreviewScreen.SyncRemoved,
                PreviewScreen.SyncIncompatible,
                PreviewScreen.SyncOffline,
                PreviewScreen.SyncServerRefused,
                PreviewScreen.SyncFork,
                PreviewScreen.SyncWaitingForKey,
                -> SyncPreview(syncPreviewStage(screen))
            }
        }
    }
}

private val previewSyncOverview = SyncOverview(
    configured = true,
    joined = true,
    identityPresent = true,
    official = true,
    serverAddress = null,
    serverName = null,
    serverFingerprint = null,
    connectionState = "connected",
    deviceName = "Android phone",
    syncAvailable = true,
    blocker = SyncBlocker.None,
)

private val previewSyncInspection = SyncInspection(
    address = "https://sync.example.test",
    name = "Example Sync",
    version = "1.0.0",
    fingerprint = "9f393513565e92a03b73bcc4c89d3be9014ad28c8dc023911089ca8f3e319c32",
    fingerprintInLink = false,
    codeInLink = false,
    plainHttp = false,
)

private val previewSyncRun = SyncRunSummary(
    outcome = SyncOutcome.UP_TO_DATE,
    revision = 12UL,
    deviceCount = 3,
    lastConfirmedAt = 1_793_880_000UL,
    peerConfirmedAt = 1_793_870_000UL,
)

private val previewSyncConflict = SyncConflictDetails(
    thisDevice = SyncConflictSide("This device", 12UL, "2026-11-13T09:30:00Z", 24UL),
    otherDevice = SyncConflictSide("Work desktop", 11UL, "2026-11-13T09:20:00Z", 23UL),
)

private val previewSyncBackups = listOf(
    SyncConflictBackup(
        "sync-conflict-this-device-12-1793880000.sesame",
        "this-device",
        12UL,
        24UL,
        "1793880000",
        true,
    ),
    SyncConflictBackup(
        "sync-conflict-other-device-11-1793879000.sesame",
        "other-device",
        11UL,
        23UL,
        "1793879000",
        true,
    ),
)

private fun syncPreviewStage(screen: PreviewScreen): SyncStage = when (screen) {
    PreviewScreen.SyncLoading -> SyncStage.Loading
    PreviewScreen.SyncNotLinked -> SyncStage.NotLinked()
    PreviewScreen.SyncSelfHosted -> SyncStage.NotLinked(
        choice = SyncServerChoice.SelfHosted,
        inspection = previewSyncInspection,
    )
    PreviewScreen.SyncLinked -> SyncStage.LinkedNotJoined(previewSyncOverview.copy(joined = false))
    PreviewScreen.SyncWaiting -> SyncStage.LinkedNotJoined(
        previewSyncOverview.copy(joined = false),
        waiting = true,
    )
    PreviewScreen.SyncJoined -> SyncStage.Joined(previewSyncOverview, previewSyncRun)
    PreviewScreen.SyncConflict -> SyncStage.Conflict(previewSyncConflict)
    PreviewScreen.SyncNeedsKey -> SyncStage.NeedsNewKey()
    PreviewScreen.SyncKit -> SyncStage.ShowKit(previewKit, SyncKitKind.NewKey)
    PreviewScreen.SyncBackups -> SyncStage.Backups(backups = previewSyncBackups)
    PreviewScreen.SyncRestore -> SyncStage.Backups(
        backups = previewSyncBackups,
        confirming = previewSyncBackups.first(),
    )
    PreviewScreen.SyncLeave -> SyncStage.Leave()
    PreviewScreen.SyncUnlink -> SyncStage.Unlink()
    PreviewScreen.SyncIdentityLost -> SyncStage.Problem(SyncProblemKind.IdentityLost)
    PreviewScreen.SyncRemoved -> SyncStage.Problem(SyncProblemKind.Removed)
    PreviewScreen.SyncIncompatible -> SyncStage.Problem(SyncProblemKind.Incompatible)
    PreviewScreen.SyncOffline -> SyncStage.Problem(SyncProblemKind.Offline)
    PreviewScreen.SyncServerRefused -> SyncStage.Problem(SyncProblemKind.ServerRefused)
    PreviewScreen.SyncFork -> SyncStage.Problem(SyncProblemKind.Fork)
    PreviewScreen.SyncWaitingForKey -> SyncStage.Problem(
        SyncProblemKind.WaitingForNewKey,
        SyncCopy.retryIn(300UL),
    )
    else -> SyncStage.Loading
}

@Composable
private fun SyncPreview(stage: SyncStage) {
    val address = remember { TextFieldState("https://sync.example.test") }
    val websiteCode = remember { PasswordInput("fictional-website-code") }
    val pairingCode = remember { PasswordInput("ABCDEFGHJK") }
    val joinPassword = remember { PasswordInput("fictional") }
    val keyPassword = remember { PasswordInput("fictional") }
    val leavePassword = remember { PasswordInput("fictional") }
    SyncScreen(
        ui = SyncUi(stage = stage, kitReadable = true, kitSaved = true),
        actions = SyncActions(
            onBack = {},
            onSelectServer = { _ -> },
            onCheckServer = {},
            onLinkOfficial = {},
            onLinkSelfHosted = {},
            onJoin = {},
            onCancelJoin = {},
            onSyncNow = {},
            onShowBackups = {},
            onRequestLeave = {},
            onStopJoining = {},
            onRequestUnlink = {},
            onRetry = {},
            onReset = {},
            onConfirmLeave = {},
            onConfirmUnlink = {},
            onTakeKey = {},
            onToggleKitReadable = {},
            onSaveKit = {},
            onContinueKit = {},
            onKeepThisPhone = {},
            onKeepOtherDevice = {},
            onReloadConflict = {},
            onRestore = { _ -> },
            onConfirmRestore = {},
            onCancelRestore = {},
        ),
        address = address,
        websiteCode = websiteCode,
        pairingCode = pairingCode,
        joinPassword = joinPassword,
        keyPassword = keyPassword,
        leavePassword = leavePassword,
    )
}

@Composable
private fun PreviewFrame(destination: Destination, content: @Composable () -> Unit) {
    MainFrame(destination = destination, onSelect = {}, content = content)
}

@Composable
private fun PreviewEditor(create: () -> ItemEditorViewModel) {
    val model = remember { create() }
    DisposableEffect(model) { onDispose { model.release() } }
    ItemEditorScreen(model)
}

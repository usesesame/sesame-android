package app.usesesame.android.vault

data class FillTarget(
    val packageName: String,
    val signingCertSha256: List<String>,
    val webOrigin: String? = null,
)

data class LoginSummary(
    val id: String,
    val title: String,
    val username: String,
    val site: String,
    val likely: Boolean = false,
)

enum class ItemKind {
    Login,
    Identity,
    SecureNote,
    Card,
    WifiNetwork,
    SshKey,
    SoftwareLicense,
    Document,
    CustomRecord,
}

data class ItemSummary(
    val id: String,
    val kind: ItemKind,
    val title: String,
    val subtitle: String,
    val favourite: Boolean,
    val lastUsedAt: ULong?,
)

data class VaultHome(
    val favourites: List<ItemSummary>,
    val recent: List<ItemSummary>,
)

data class ItemField(
    val key: String,
    val label: String,
    val value: String,
)

data class SecretSlot(
    val key: String,
    val label: String,
    val filled: Boolean,
)

data class LoginPasskey(
    val username: String,
    val otherSite: String?,
    val createdAt: ULong,
)

data class ItemDetail(
    val id: String,
    val kind: ItemKind,
    val revision: UInt,
    val title: String,
    val favourite: Boolean,
    val folderId: String?,
    val folderName: String?,
    val tags: List<String>,
    val createdAt: ULong,
    val updatedAt: ULong,
    val fields: List<ItemField>,
    val secrets: List<SecretSlot>,
    val hasTotp: Boolean,
    val passkeys: List<LoginPasskey> = emptyList(),
)

data class CodeSummary(
    val id: String,
    val title: String,
    val subtitle: String,
)

data class CurrentCode(
    val code: String,
    val secondsLeft: Int,
    val period: Int,
)

class ReleasedLogin(
    val username: ByteArray,
    val password: ByteArray,
) {
    fun wipe() {
        username.fill(0)
        password.fill(0)
    }
}

enum class FindingKind(val urgent: Boolean = false) {
    Weak(urgent = true),
    Common(urgent = true),
    Reused(urgent = true),
    CompromisedPattern(urgent = true),
    ExpiredCard(urgent = true),
    ExpiringCard,
    Old,
    Duplicate,
    MissingWebsite,
    MissingTwoFactor,
    MissingRecovery,
    TwoFactorSite,
}

data class HealthItem(
    val id: String,
    val title: String,
    val subtitle: String,
    val kinds: List<FindingKind>,
    val itemKind: ItemKind = ItemKind.Login,
)

data class HealthCategory(
    val kind: FindingKind,
    val count: Int,
    val items: List<HealthItem>,
)

data class ReuseGroup(
    val group: Int,
    val itemIds: List<String>,
)

data class HealthReport(
    val loginCount: Int,
    val cleanCount: Int,
    val categories: List<HealthCategory>,
    val reuseGroups: List<ReuseGroup>,
)

data class PasswordStrength(
    val score: Int,
    val kinds: List<FindingKind>,
)

enum class PolicyRule {
    TooShort,
    KnownPattern,
    TooWeak,
}

data class PolicyResult(
    val passed: Boolean,
    val failedRule: PolicyRule?,
)

data class ImportedVault(
    val vaultName: String,
    val loginCount: ULong,
)

class ChangedMasterPassword(
    val recoveryKit: ByteArray,
    val safetyCopiesRemaining: UInt?,
)

class NewVault(
    val session: VaultSessionHandle,
    val recoveryKit: ByteArray,
)

enum class VaultErrorKind {
    InvalidInput,
    UnlockFailed,
    StorageFailed,
    Locked,
    ItemNotFound,
    ReleaseRefused,
    TooManyPendingReleases,
    TooLarge,
    PresenceRequired,
    PresenceCooldown,
    PasswordIncorrect,
    DeviceKeyStale,
    WrongKind,
    UnknownSlot,
    EmptySlot,
    CodeUnavailable,
    DestinationExists,
    PolicyFailed,
    WrongRecoveryKit,
    RecoveryKitRequired,
    CurrentPasswordRequired,
    RecoveryClockUnavailable,
    RecoveryRequestInvalid,
    RecoveryNotReady,
    SetupAlreadyComplete,
    SetupNotResumable,
    Internal,
    RevisionConflict,
    IdTaken,
    Validation,
    ImportUnknownFormat,
    ImportTooLarge,
    ImportParseFailed,
    ImportStale,
    ImportVaultDamaged,
    KeepassWrongPassword,
    KeepassRefused,
    BackupUnreadable,
    BackupWrongSecret,
    BackupNewerFormat,
    BackupNotUpgradable,
    BackupStale,
    BackupCaseMismatch,
    PcVaultMismatch,
    SafetyCopyNotFound,
    VaultNewerFormat,
    UpgradeNotSaved,
    VaultDamaged,
    VaultUnreadable,
    VaultChangedOnDisk,
}

class VaultException(
    val kind: VaultErrorKind,
    cause: Throwable? = null,
    val reason: ValidationReason? = null,
    val fieldKey: String? = null,
    val rule: PolicyRule? = null,
    val explanation: String? = null,
) : Exception(kind.name, cause)

enum class RemovalSyncOutcome { NotInSync, Left, NotReached }

enum class VaultRemoval { Removed, Kept, LeftoverFiles, SyncNotWiped }

data class RemovalResult(val sync: RemovalSyncOutcome, val vault: VaultRemoval)

data class RecoveryReplacementStatus(val pending: Boolean, val secondsRemaining: ULong, val ready: Boolean)

interface VaultSessionHandle : AutoCloseable, ImportOps, BackupOps, AttachmentOps {
    fun isLocked(): Boolean
    fun vaultName(): String
    fun vaultId(): String?
    fun deleteLocalVault(masterPassword: ByteArray): RemovalResult
    fun setupComplete(): Boolean
    fun resumeRecoverySetup(): ByteArray
    fun completeRecoverySetup(kit: ByteArray)
    fun logins(): List<LoginSummary>
    fun loginsFor(target: FillTarget, appLabel: String): List<LoginSummary>
    fun loginsKeptToOneAddress(target: FillTarget): List<LoginSummary>
    fun items(kind: ItemKind?): List<ItemSummary>
    fun home(): VaultHome
    fun search(query: String, kind: ItemKind?, limit: Int): List<ItemSummary>
    fun itemDetail(id: String): ItemDetail
    fun recoveryReplacementStatus(): RecoveryReplacementStatus
    fun requestRecoveryReplacement(): RecoveryReplacementStatus
    fun cancelRecoveryReplacement()
    fun completeRecoveryReplacement(masterPassword: ByteArray): ChangedMasterPassword
    fun grantPresence(masterPassword: ByteArray)
    fun deviceUnlockKey(masterPassword: ByteArray): ByteArray
    fun changeMasterPassword(
        currentPassword: ByteArray?,
        recoveryKit: ByteArray?,
        newPassword: ByteArray,
    ): ChangedMasterPassword
    fun revealField(id: String, kind: ItemKind, key: String): ByteArray
    fun codes(): List<CodeSummary>
    fun currentCode(id: String): CurrentCode
    fun health(): HealthReport
    fun beginRelease(itemId: String, target: FillTarget): String
    fun redeem(ticket: String, target: FillTarget): ReleasedLogin
    fun cancel(ticket: String)
    fun saveItem(draft: ItemDraft): ItemSummary
    fun deleteItem(id: String, expectedRevision: UInt)
    fun trash(): List<TrashEntry>
    fun restoreItem(id: String): ItemSummary
    fun setFavourite(id: String, value: Boolean)
    fun recordItemUse(id: String)
    fun folders(): List<Folder>
    fun createFolder(name: String): Folder
    fun renameFolder(id: String, name: String)
    fun deleteFolder(id: String)
    fun setItemFolder(id: String, folderId: String?)
    fun addTag(id: String, tag: String)
    fun removeTag(id: String, tag: String)
    fun history(id: String): List<HistoryEntry>
    fun restoreVersion(id: String, version: String): ItemSummary
    fun lock()
}

interface VaultEngine {
    fun importVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
    ): ImportedVault

    fun importPcVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
        expectedVaultId: String,
    ): ImportedVault

    fun createVault(destination: String, vaultName: String, masterPassword: ByteArray): NewVault

    fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle

    fun unlockRecovery(path: String, recoveryKit: ByteArray): VaultSessionHandle

    fun unlockWithDeviceKey(path: String, unlockKey: ByteArray): VaultSessionHandle

    fun passwordStrength(password: ByteArray): PasswordStrength

    fun checkMasterPassword(password: ByteArray): PolicyResult
}

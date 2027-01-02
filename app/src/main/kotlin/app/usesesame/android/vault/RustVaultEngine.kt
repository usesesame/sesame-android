package app.usesesame.android.vault

import uniffi.sesame_mobile.InternalException
import uniffi.sesame_mobile.MobileException
import uniffi.sesame_mobile.SyncLeaveResult
import uniffi.sesame_mobile.SyncService
import uniffi.sesame_mobile.VaultSession
import uniffi.sesame_mobile.DraftField as RustDraftField
import uniffi.sesame_mobile.DraftSecret as RustDraftSecret
import uniffi.sesame_mobile.FillTarget as RustFillTarget
import uniffi.sesame_mobile.Folder as RustFolder
import uniffi.sesame_mobile.HistoryEntry as RustHistoryEntry
import uniffi.sesame_mobile.ItemDraft as RustItemDraft
import uniffi.sesame_mobile.ItemKind as RustItemKind
import uniffi.sesame_mobile.ItemDetail as RustItemDetail
import uniffi.sesame_mobile.ItemSummary as RustItemSummary
import uniffi.sesame_mobile.LoginSummary as RustLoginSummary
import uniffi.sesame_mobile.createVault as rustCreateVault
import uniffi.sesame_mobile.FindingKind as RustFindingKind
import uniffi.sesame_mobile.HealthReport as RustHealthReport
import uniffi.sesame_mobile.PolicyRule as RustPolicyRule
import uniffi.sesame_mobile.checkMasterPassword as rustCheckMasterPassword
import uniffi.sesame_mobile.TrashEntry as RustTrashEntry
import uniffi.sesame_mobile.ValidationReason as RustValidationReason
import uniffi.sesame_mobile.VersionOperation as RustVersionOperation
import uniffi.sesame_mobile.importPcVault as rustImportPcVault
import uniffi.sesame_mobile.importVault as rustImportVault
import uniffi.sesame_mobile.passwordStrength as rustPasswordStrength

class RustVaultEngine(
    private val syncService: () -> SyncService? = { null },
) : VaultEngine {
    override fun importVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
    ): ImportedVault = guarded {
        val imported = rustImportVault(source, masterPassword, destination)
        ImportedVault(imported.vaultName, imported.loginCount)
    }

    override fun importPcVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
        expectedVaultId: String,
    ): ImportedVault = guarded {
        val imported = rustImportPcVault(source, masterPassword, destination, expectedVaultId)
        ImportedVault(imported.vaultName, imported.loginCount)
    }

    override fun createVault(
        destination: String,
        vaultName: String,
        masterPassword: ByteArray,
    ): NewVault = guarded {
        val created = rustCreateVault(destination, vaultName, masterPassword)
        NewVault(RustSession(created.session, syncService), created.recoveryKit)
    }

    override fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle = guarded {
        val sync = syncService()
        val session = if (sync == null) {
            VaultSession.unlock(path, masterPassword)
        } else {
            VaultSession.unlockWithSync(path, masterPassword, sync)
        }
        RustSession(session, syncService)
    }

    override fun unlockRecovery(path: String, recoveryKit: ByteArray): VaultSessionHandle = guarded {
        try {
            val sync = syncService()
            val session = if (sync == null) {
                VaultSession.unlockRecovery(path, recoveryKit)
            } else {
                VaultSession.unlockRecoveryWithSync(path, recoveryKit, sync)
            }
            RustSession(session, syncService)
        } finally {
            recoveryKit.fill(0)
        }
    }

    override fun unlockWithDeviceKey(path: String, unlockKey: ByteArray): VaultSessionHandle = guarded {
        RustSession(VaultSession.unlockWithDeviceKey(path, unlockKey, syncService()), syncService)
    }

    override fun passwordStrength(password: ByteArray): PasswordStrength = guarded {
        val strength = rustPasswordStrength(password)
        PasswordStrength(strength.score.toInt(), strength.kinds.map { it.toDomain() })
    }

    override fun checkMasterPassword(password: ByteArray): PolicyResult = guarded {
        val result = rustCheckMasterPassword(password)
        PolicyResult(result.passed, result.failedRule?.toDomain())
    }
}

private class RustSession(
    private val session: VaultSession,
    private val syncService: () -> SyncService?,
) :
    VaultSessionHandle,
    ImportOps by RustImportOps(session),
    BackupOps by RustBackupOps(session),
    AttachmentOps by RustAttachmentOps(session),
    SyncSessionSource {
    override fun syncSession(): VaultSession = session

    override fun isLocked(): Boolean = guarded { session.isLocked() }

    override fun vaultName(): String = guarded { session.vaultName() }

    override fun vaultId(): String? = guarded { session.vaultId() }

    override fun deleteLocalVault(masterPassword: ByteArray): RemovalResult = guarded {
        try {
            val outcome = session.deleteLocalVault(masterPassword, syncService())
            RemovalResult(
                when (outcome.sync) {
                    SyncLeaveResult.NOT_IN_SYNC -> RemovalSyncOutcome.NotInSync
                    SyncLeaveResult.LEFT -> RemovalSyncOutcome.Left
                    SyncLeaveResult.NOT_REACHED -> RemovalSyncOutcome.NotReached
                },
                when (outcome.vault) {
                    uniffi.sesame_mobile.VaultRemoval.REMOVED -> VaultRemoval.Removed
                    uniffi.sesame_mobile.VaultRemoval.KEPT -> VaultRemoval.Kept
                    uniffi.sesame_mobile.VaultRemoval.LEFTOVER_FILES -> VaultRemoval.LeftoverFiles
                    uniffi.sesame_mobile.VaultRemoval.SYNC_NOT_WIPED -> VaultRemoval.SyncNotWiped
                },
            )
        } finally {
            masterPassword.fill(0)
        }
    }

    override fun setupComplete(): Boolean = guarded { session.setupComplete() }

    override fun resumeRecoverySetup(): ByteArray = guarded { session.resumeRecoverySetup() }

    override fun completeRecoverySetup(kit: ByteArray) = guarded { session.completeRecoverySetup(kit) }

    override fun logins(): List<LoginSummary> = guarded {
        session.logins().map { it.toDomain() }
    }

    override fun loginsFor(target: FillTarget, appLabel: String): List<LoginSummary> = guarded {
        session.loginsFor(target.toRust(), appLabel).map { it.toDomain() }
    }

    override fun loginsKeptToOneAddress(target: FillTarget): List<LoginSummary> = guarded {
        session.loginsKeptToOneAddress(target.toRust()).map { it.toDomain() }
    }

    override fun items(kind: ItemKind?): List<ItemSummary> = guarded {
        session.items(kind?.toRust()).map { it.toDomain() }
    }

    override fun home(): VaultHome = guarded {
        val home = session.home()
        VaultHome(home.favourites.map { it.toDomain() }, home.recent.map { it.toDomain() })
    }

    override fun search(query: String, kind: ItemKind?, limit: Int): List<ItemSummary> = guarded {
        session.search(query, kind?.toRust(), limit.coerceAtLeast(0).toUInt()).map { it.toDomain() }
    }

    override fun itemDetail(id: String): ItemDetail = guarded { session.itemDetail(id).toDomain() }

    override fun recoveryReplacementStatus(): RecoveryReplacementStatus = guarded {
        session.recoveryReplacementStatus().let { RecoveryReplacementStatus(it.pending, it.secondsRemaining, it.ready) }
    }

    override fun requestRecoveryReplacement(): RecoveryReplacementStatus = guarded {
        session.requestRecoveryReplacement().let { RecoveryReplacementStatus(it.pending, it.secondsRemaining, it.ready) }
    }

    override fun cancelRecoveryReplacement() = guarded { session.cancelRecoveryReplacement() }

    override fun completeRecoveryReplacement(masterPassword: ByteArray): ChangedMasterPassword = guarded {
        try {
            session.completeRecoveryReplacement(masterPassword).let {
                ChangedMasterPassword(it.recoveryKit, it.safetyCopiesRemaining)
            }
        } finally {
            masterPassword.fill(0)
        }
    }

    override fun grantPresence(masterPassword: ByteArray) = guarded {
        session.grantPresence(masterPassword)
    }

    override fun deviceUnlockKey(masterPassword: ByteArray): ByteArray = guarded {
        session.deviceUnlockKey(masterPassword)
    }

    override fun changeMasterPassword(
        currentPassword: ByteArray?,
        recoveryKit: ByteArray?,
        newPassword: ByteArray,
    ): ChangedMasterPassword = guarded {
        try {
            val changed = session.changeMasterPassword(currentPassword, recoveryKit, newPassword)
            ChangedMasterPassword(changed.recoveryKit, changed.safetyCopiesRemaining)
        } finally {
            currentPassword?.fill(0)
            recoveryKit?.fill(0)
            newPassword.fill(0)
        }
    }

    override fun revealField(id: String, kind: ItemKind, key: String): ByteArray = guarded {
        session.revealField(id, kind.toRust(), key)
    }

    override fun codes(): List<CodeSummary> = guarded {
        session.codes().map { CodeSummary(it.id, it.title, it.subtitle) }
    }

    override fun currentCode(id: String): CurrentCode = guarded {
        val current = session.currentCode(id)
        CurrentCode(current.code, current.secondsLeft.toInt(), current.period.toInt())
    }

    override fun health(): HealthReport = guarded { session.health().toDomain() }

    override fun beginRelease(itemId: String, target: FillTarget): String = guarded {
        session.beginRelease(itemId, target.toRust())
    }

    override fun redeem(ticket: String, target: FillTarget): ReleasedLogin = guarded {
        val released = session.redeem(ticket, target.toRust())
        ReleasedLogin(released.username, released.password)
    }

    override fun cancel(ticket: String) = guarded { session.cancel(ticket) }

    override fun saveItem(draft: ItemDraft): ItemSummary = guarded {
        try {
            session.saveItem(draft.toRust()).toDomain()
        } finally {
            draft.wipe()
        }
    }

    override fun deleteItem(id: String, expectedRevision: UInt) =
        guarded { session.deleteItem(id, expectedRevision) }

    override fun trash(): List<TrashEntry> = guarded {
        session.trash().map { it.toDomain() }
    }

    override fun restoreItem(id: String): ItemSummary = guarded {
        session.restoreItem(id).toDomain()
    }

    override fun setFavourite(id: String, value: Boolean) =
        guarded { session.setFavourite(id, value) }

    override fun recordItemUse(id: String) = guarded { session.recordItemUse(id) }

    override fun folders(): List<Folder> = guarded {
        session.folders().map { it.toDomain() }
    }

    override fun createFolder(name: String): Folder = guarded {
        session.createFolder(name).toDomain()
    }

    override fun renameFolder(id: String, name: String) =
        guarded { session.renameFolder(id, name) }

    override fun deleteFolder(id: String) = guarded { session.deleteFolder(id) }

    override fun setItemFolder(id: String, folderId: String?) =
        guarded { session.setItemFolder(id, folderId) }

    override fun addTag(id: String, tag: String) = guarded { session.addTag(id, tag) }

    override fun removeTag(id: String, tag: String) = guarded { session.removeTag(id, tag) }

    override fun history(id: String): List<HistoryEntry> = guarded {
        session.history(id).map { it.toDomain() }
    }

    override fun restoreVersion(id: String, version: String): ItemSummary = guarded {
        session.restoreVersion(id, version).toDomain()
    }

    override fun lock() = guarded { session.lock() }

    override fun close() = session.close()
}

private fun FillTarget.toRust() = RustFillTarget(packageName, signingCertSha256, webOrigin)

private fun ItemKind.toRust(): RustItemKind = when (this) {
    ItemKind.Login -> RustItemKind.LOGIN
    ItemKind.Identity -> RustItemKind.IDENTITY
    ItemKind.SecureNote -> RustItemKind.SECURE_NOTE
    ItemKind.Card -> RustItemKind.CARD
    ItemKind.WifiNetwork -> RustItemKind.WIFI_NETWORK
    ItemKind.SshKey -> RustItemKind.SSH_KEY
    ItemKind.SoftwareLicense -> RustItemKind.SOFTWARE_LICENSE
    ItemKind.Document -> RustItemKind.DOCUMENT
    ItemKind.CustomRecord -> RustItemKind.CUSTOM_RECORD
}

private fun RustLoginSummary.toDomain() = LoginSummary(id, title, username, site, likely)

private fun RustItemKind.toDomain(): ItemKind = when (this) {
    RustItemKind.LOGIN -> ItemKind.Login
    RustItemKind.IDENTITY -> ItemKind.Identity
    RustItemKind.SECURE_NOTE -> ItemKind.SecureNote
    RustItemKind.CARD -> ItemKind.Card
    RustItemKind.WIFI_NETWORK -> ItemKind.WifiNetwork
    RustItemKind.SSH_KEY -> ItemKind.SshKey
    RustItemKind.SOFTWARE_LICENSE -> ItemKind.SoftwareLicense
    RustItemKind.DOCUMENT -> ItemKind.Document
    RustItemKind.CUSTOM_RECORD -> ItemKind.CustomRecord
}

private fun RustFindingKind.toDomain(): FindingKind = when (this) {
    RustFindingKind.REUSED -> FindingKind.Reused
    RustFindingKind.COMPROMISED_PATTERN -> FindingKind.CompromisedPattern
    RustFindingKind.WEAK -> FindingKind.Weak
    RustFindingKind.COMMON -> FindingKind.Common
    RustFindingKind.OLD -> FindingKind.Old
    RustFindingKind.DUPLICATE -> FindingKind.Duplicate
    RustFindingKind.MISSING_WEBSITE -> FindingKind.MissingWebsite
    RustFindingKind.MISSING_TWO_FACTOR -> FindingKind.MissingTwoFactor
    RustFindingKind.MISSING_RECOVERY -> FindingKind.MissingRecovery
    RustFindingKind.EXPIRED_CARD -> FindingKind.ExpiredCard
    RustFindingKind.EXPIRING_CARD -> FindingKind.ExpiringCard
    RustFindingKind.TWO_FACTOR_SITE -> FindingKind.TwoFactorSite
}

private fun RustPolicyRule.toDomain(): PolicyRule = when (this) {
    RustPolicyRule.TOO_SHORT -> PolicyRule.TooShort
    RustPolicyRule.KNOWN_PATTERN -> PolicyRule.KnownPattern
    RustPolicyRule.TOO_WEAK -> PolicyRule.TooWeak
}

private fun RustHealthReport.toDomain() = HealthReport(
    loginCount = loginCount.toInt(),
    cleanCount = cleanCount.toInt(),
    categories = categories.map { category ->
        HealthCategory(
            kind = category.kind.toDomain(),
            count = category.count.toInt(),
            items = category.items.map { item ->
                HealthItem(item.id, item.title, item.subtitle, item.kinds.map { it.toDomain() }, item.itemKind.toDomain())
            },
        )
    },
    reuseGroups = reuseGroups.map { ReuseGroup(it.group.toInt(), it.itemIds) },
)

private fun RustItemSummary.toDomain() =
    ItemSummary(id, kind.toDomain(), title, subtitle, favourite, lastUsedAt)

private fun ItemDraft.toRust() = RustItemDraft(
    id,
    kind.toRust(),
    expectedRevision,
    title,
    folderId,
    tags,
    fields.map { RustDraftField(it.key, it.value) },
    secrets.map { RustDraftSecret(it.key, it.value) },
    totp,
)

private fun RustTrashEntry.toDomain() = TrashEntry(item.toDomain(), deletedAt)

private fun RustFolder.toDomain() = Folder(id, name)

private fun RustHistoryEntry.toDomain() =
    HistoryEntry(version, capturedAt, operation.toDomain(), changed)

private fun RustVersionOperation.toDomain(): VersionOperation = when (this) {
    RustVersionOperation.EDIT -> VersionOperation.Edit
    RustVersionOperation.RESTORE -> VersionOperation.Restore
}

private fun RustValidationReason.toDomain(): ValidationReason = when (this) {
    RustValidationReason.REQUIRED -> ValidationReason.Required
    RustValidationReason.TOO_LONG -> ValidationReason.TooLong
    RustValidationReason.TOO_MANY -> ValidationReason.TooMany
    RustValidationReason.INVALID -> ValidationReason.Invalid
    RustValidationReason.UNKNOWN -> ValidationReason.Unknown
    RustValidationReason.DUPLICATE -> ValidationReason.Duplicate
    RustValidationReason.FOLDER_MISSING -> ValidationReason.FolderMissing
    RustValidationReason.KIND_MISMATCH -> ValidationReason.KindMismatch
    RustValidationReason.VAULT_FULL -> ValidationReason.VaultFull
}

private fun RustItemDetail.toDomain() = ItemDetail(
    id = id,
    kind = kind.toDomain(),
    revision = revision,
    title = title,
    favourite = favourite,
    folderId = folderId,
    folderName = folderName,
    tags = tags,
    createdAt = createdAt,
    updatedAt = updatedAt,
    fields = fields.map { ItemField(it.key, it.label, it.value) },
    secrets = secrets.map { SecretSlot(it.key, it.label, it.filled) },
    hasTotp = hasTotp,
    passkeys = passkeys.map { LoginPasskey(it.username, it.otherSite, it.createdAt) },
)

internal inline fun <T> guarded(block: () -> T): T = try {
    block()
} catch (error: MobileException) {
    throw error.toException()
} catch (error: InternalException) {
    throw VaultException(VaultErrorKind.Internal, error)
}

private fun MobileException.toException(): VaultException = when (this) {
    is MobileException.Validation ->
        VaultException(VaultErrorKind.Validation, this, reason.toDomain(), key)
    is MobileException.PolicyFailed ->
        VaultException(VaultErrorKind.PolicyFailed, this, rule = rule.toDomain())
    is MobileException.KeepassRefused ->
        VaultException(VaultErrorKind.KeepassRefused, this, explanation = explanation)
    else -> VaultException(toKind(), this)
}

private fun MobileException.toKind(): VaultErrorKind = when (this) {
    is MobileException.InvalidInput -> VaultErrorKind.InvalidInput
    is MobileException.UnlockFailed -> VaultErrorKind.UnlockFailed
    is MobileException.StorageFailed -> VaultErrorKind.StorageFailed
    is MobileException.Locked -> VaultErrorKind.Locked
    is MobileException.ItemNotFound -> VaultErrorKind.ItemNotFound
    is MobileException.ReleaseRefused -> VaultErrorKind.ReleaseRefused
    is MobileException.TooManyPendingReleases -> VaultErrorKind.TooManyPendingReleases
    is MobileException.PresenceRequired -> VaultErrorKind.PresenceRequired
    is MobileException.PresenceCooldown -> VaultErrorKind.PresenceCooldown
    is MobileException.PasswordIncorrect -> VaultErrorKind.PasswordIncorrect
    is MobileException.DeviceKeyStale -> VaultErrorKind.DeviceKeyStale
    is MobileException.WrongKind -> VaultErrorKind.WrongKind
    is MobileException.UnknownSlot -> VaultErrorKind.UnknownSlot
    is MobileException.EmptySlot -> VaultErrorKind.EmptySlot
    is MobileException.CodeUnavailable -> VaultErrorKind.CodeUnavailable
    is MobileException.DestinationExists -> VaultErrorKind.DestinationExists
    is MobileException.PolicyFailed -> VaultErrorKind.PolicyFailed
    is MobileException.WrongRecoveryKit -> VaultErrorKind.WrongRecoveryKit
    is MobileException.RecoveryKitRequired -> VaultErrorKind.RecoveryKitRequired
    is MobileException.CurrentPasswordRequired -> VaultErrorKind.CurrentPasswordRequired
    is MobileException.RecoveryClockUnavailable -> VaultErrorKind.RecoveryClockUnavailable
    is MobileException.RecoveryRequestInvalid -> VaultErrorKind.RecoveryRequestInvalid
    is MobileException.RecoveryNotReady -> VaultErrorKind.RecoveryNotReady
    is MobileException.SetupAlreadyComplete -> VaultErrorKind.SetupAlreadyComplete
    is MobileException.SetupNotResumable -> VaultErrorKind.SetupNotResumable
    is MobileException.Internal -> VaultErrorKind.Internal
    is MobileException.RevisionConflict -> VaultErrorKind.RevisionConflict
    is MobileException.IdTaken -> VaultErrorKind.IdTaken
    is MobileException.ImportUnknownFormat -> VaultErrorKind.ImportUnknownFormat
    is MobileException.ImportTooLarge -> VaultErrorKind.ImportTooLarge
    is MobileException.ImportParseFailed -> VaultErrorKind.ImportParseFailed
    is MobileException.ImportStale -> VaultErrorKind.ImportStale
    is MobileException.ImportVaultDamaged -> VaultErrorKind.ImportVaultDamaged
    is MobileException.KeepassWrongPassword -> VaultErrorKind.KeepassWrongPassword
    is MobileException.KeepassRefused -> VaultErrorKind.KeepassRefused
    is MobileException.BackupUnreadable -> VaultErrorKind.BackupUnreadable
    is MobileException.BackupWrongSecret -> VaultErrorKind.BackupWrongSecret
    is MobileException.BackupNewerFormat -> VaultErrorKind.BackupNewerFormat
    is MobileException.BackupNotUpgradable -> VaultErrorKind.BackupNotUpgradable
    is MobileException.BackupStale -> VaultErrorKind.BackupStale
    is MobileException.BackupCaseMismatch -> VaultErrorKind.BackupCaseMismatch
    is MobileException.SyncStale -> VaultErrorKind.Internal
    is MobileException.PcVaultMismatch -> VaultErrorKind.PcVaultMismatch
    is MobileException.SafetyCopyNotFound -> VaultErrorKind.SafetyCopyNotFound
    is MobileException.VaultNewerFormat -> VaultErrorKind.VaultNewerFormat
    is MobileException.UpgradeNotSaved -> VaultErrorKind.UpgradeNotSaved
    is MobileException.VaultDamaged -> VaultErrorKind.VaultDamaged
    is MobileException.VaultUnreadable -> VaultErrorKind.VaultUnreadable
    is MobileException.VaultChangedOnDisk -> VaultErrorKind.VaultChangedOnDisk
    is MobileException.Validation -> VaultErrorKind.Validation
}

package app.usesesame.android.session

import app.usesesame.android.vault.AttachmentOps
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupOps
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.ChangedMasterPassword
import app.usesesame.android.vault.DocumentAttachment
import app.usesesame.android.vault.FillTarget
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.HistoryEntry
import app.usesesame.android.vault.ImportFormat
import app.usesesame.android.vault.ImportOps
import app.usesesame.android.vault.ImportPreview
import app.usesesame.android.vault.ImportResult
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemDraft
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.RecoveryReplacementStatus
import app.usesesame.android.vault.RemovalResult
import app.usesesame.android.vault.ReleasedLogin
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.ReplaceOutcome
import app.usesesame.android.vault.SafetyCopy
import app.usesesame.android.vault.SyncSessionSource
import app.usesesame.android.vault.TrashEntry
import app.usesesame.android.vault.VaultHome
import app.usesesame.android.vault.VaultRemoval
import app.usesesame.android.vault.VaultSessionHandle
import uniffi.sesame_mobile.VaultSession

internal class NotifyingVaultSession(
    private val delegate: VaultSessionHandle,
    private val onWrite: () -> Unit,
    private val onUnlockRetired: () -> Unit,
) : VaultSessionHandle,
    ImportOps by delegate,
    BackupOps by delegate,
    AttachmentOps by delegate,
    SyncSessionSource {
    override fun syncSession(): VaultSession? = (delegate as? SyncSessionSource)?.syncSession()

    override fun isLocked(): Boolean = delegate.isLocked()

    override fun vaultName(): String = delegate.vaultName()

    override fun vaultId(): String? = delegate.vaultId()

    override fun deleteLocalVault(masterPassword: ByteArray): RemovalResult =
        delegate.deleteLocalVault(masterPassword).also {
            onWrite()
            if (it.vault == VaultRemoval.Removed || it.vault == VaultRemoval.LeftoverFiles) onUnlockRetired()
        }

    override fun setupComplete(): Boolean = delegate.setupComplete()

    override fun resumeRecoverySetup(): ByteArray =
        delegate.resumeRecoverySetup().also { onWrite() }

    override fun completeRecoverySetup(kit: ByteArray) {
        delegate.completeRecoverySetup(kit)
        onWrite()
    }

    override fun logins(): List<LoginSummary> = delegate.logins()

    override fun loginsFor(target: FillTarget, appLabel: String): List<LoginSummary> =
        delegate.loginsFor(target, appLabel)

    override fun loginsKeptToOneAddress(target: FillTarget): List<LoginSummary> =
        delegate.loginsKeptToOneAddress(target)

    override fun items(kind: ItemKind?): List<ItemSummary> = delegate.items(kind)

    override fun home(): VaultHome = delegate.home()

    override fun search(query: String, kind: ItemKind?, limit: Int): List<ItemSummary> =
        delegate.search(query, kind, limit)

    override fun itemDetail(id: String): ItemDetail = delegate.itemDetail(id)

    override fun recoveryReplacementStatus(): RecoveryReplacementStatus =
        delegate.recoveryReplacementStatus()

    override fun requestRecoveryReplacement(): RecoveryReplacementStatus =
        delegate.requestRecoveryReplacement()

    override fun cancelRecoveryReplacement() = delegate.cancelRecoveryReplacement()

    override fun completeRecoveryReplacement(masterPassword: ByteArray): ChangedMasterPassword =
        delegate.completeRecoveryReplacement(masterPassword).also {
            onWrite()
            onUnlockRetired()
        }

    override fun grantPresence(masterPassword: ByteArray) = delegate.grantPresence(masterPassword)

    override fun deviceUnlockKey(masterPassword: ByteArray): ByteArray = delegate.deviceUnlockKey(masterPassword)

    override fun changeMasterPassword(
        currentPassword: ByteArray?,
        recoveryKit: ByteArray?,
        newPassword: ByteArray,
    ): ChangedMasterPassword =
        delegate.changeMasterPassword(currentPassword, recoveryKit, newPassword).also {
            onWrite()
            onUnlockRetired()
        }

    override fun revealField(id: String, kind: ItemKind, key: String): ByteArray =
        delegate.revealField(id, kind, key)

    override fun codes() = delegate.codes()

    override fun currentCode(id: String) = delegate.currentCode(id)

    override fun health() = delegate.health()

    override fun beginRelease(itemId: String, target: FillTarget): String =
        delegate.beginRelease(itemId, target)

    override fun redeem(ticket: String, target: FillTarget): ReleasedLogin =
        delegate.redeem(ticket, target)

    override fun cancel(ticket: String) = delegate.cancel(ticket)

    override fun saveItem(draft: ItemDraft): ItemSummary =
        delegate.saveItem(draft).also { onWrite() }

    override fun deleteItem(id: String, expectedRevision: UInt) {
        delegate.deleteItem(id, expectedRevision)
        onWrite()
    }

    override fun trash(): List<TrashEntry> = delegate.trash()

    override fun restoreItem(id: String): ItemSummary =
        delegate.restoreItem(id).also { onWrite() }

    override fun setFavourite(id: String, value: Boolean) {
        delegate.setFavourite(id, value)
        onWrite()
    }

    override fun recordItemUse(id: String) {
        delegate.recordItemUse(id)
        onWrite()
    }

    override fun folders(): List<Folder> = delegate.folders()

    override fun createFolder(name: String): Folder = delegate.createFolder(name).also { onWrite() }

    override fun renameFolder(id: String, name: String) {
        delegate.renameFolder(id, name)
        onWrite()
    }

    override fun deleteFolder(id: String) {
        delegate.deleteFolder(id)
        onWrite()
    }

    override fun setItemFolder(id: String, folderId: String?) {
        delegate.setItemFolder(id, folderId)
        onWrite()
    }

    override fun addTag(id: String, tag: String) {
        delegate.addTag(id, tag)
        onWrite()
    }

    override fun removeTag(id: String, tag: String) {
        delegate.removeTag(id, tag)
        onWrite()
    }

    override fun history(id: String): List<HistoryEntry> = delegate.history(id)

    override fun restoreVersion(id: String, version: String): ItemSummary =
        delegate.restoreVersion(id, version).also { onWrite() }

    override fun lock() = delegate.lock()

    override fun importFormats(): List<ImportFormat> = delegate.importFormats()

    override fun previewImport(format: String, content: ByteArray): ImportPreview =
        delegate.previewImport(format, content)

    override fun previewKeepassImport(database: ByteArray, password: ByteArray): ImportPreview =
        delegate.previewKeepassImport(database, password)

    override fun commitImport(token: String, skipExactDuplicates: Boolean): ImportResult =
        delegate.commitImport(token, skipExactDuplicates).also { onWrite() }

    override fun cancelImport() = delegate.cancelImport()

    override fun backupStatus(): BackupStatus = delegate.backupStatus()

    override fun exportBackup(): ByteArray = delegate.exportBackup()

    override fun inspectBackup(content: ByteArray, masterPassword: ByteArray): BackupInspection =
        delegate.inspectBackup(content, masterPassword)

    override fun inspectPcBackup(
        content: ByteArray,
        masterPassword: ByteArray,
        expectedVaultId: String,
    ): BackupInspection = delegate.inspectPcBackup(content, masterPassword, expectedVaultId)

    override fun inspectSafetyCopy(name: String, masterPassword: ByteArray): BackupInspection =
        delegate.inspectSafetyCopy(name, masterPassword)

    override fun replaceFromBackup(token: String, confirmed: ReplaceCase): ReplaceOutcome =
        delegate.replaceFromBackup(token, confirmed).also { onWrite() }

    override fun cancelReplace() = delegate.cancelReplace()

    override fun safetyCopies(): List<SafetyCopy> = delegate.safetyCopies()

    override fun deleteSafetyCopy(name: String) = delegate.deleteSafetyCopy(name)

    override fun documentAttachments(id: String): List<DocumentAttachment> =
        delegate.documentAttachments(id)

    override fun addDocumentAttachment(
        id: String,
        revision: UInt,
        filename: String,
        contentType: String,
        content: ByteArray,
    ) {
        delegate.addDocumentAttachment(id, revision, filename, contentType, content)
        onWrite()
    }

    override fun removeDocumentAttachment(id: String, attachmentId: String, revision: UInt) {
        delegate.removeDocumentAttachment(id, attachmentId, revision)
        onWrite()
    }

    override fun readDocumentAttachment(id: String, attachmentId: String, revision: UInt): ByteArray =
        delegate.readDocumentAttachment(id, attachmentId, revision)

    override fun close() = delegate.close()
}

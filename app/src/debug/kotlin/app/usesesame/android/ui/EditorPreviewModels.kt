package app.usesesame.android.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.usesesame.android.generator.GeneratorEngine
import app.usesesame.android.generator.PassphraseOptions
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.session.IdleScheduler
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.ChangedMasterPassword
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.ReplaceOutcome
import app.usesesame.android.vault.SafetyCopy
import app.usesesame.android.vault.CodeSummary
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.FillTarget
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.HealthReport
import app.usesesame.android.vault.HistoryEntry
import app.usesesame.android.vault.ImportFormat
import app.usesesame.android.vault.ImportPreview
import app.usesesame.android.vault.ImportResult
import app.usesesame.android.vault.ImportedVault
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemDraft
import app.usesesame.android.vault.ItemField
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.LoginSummary
import app.usesesame.android.vault.NewVault
import app.usesesame.android.vault.PasswordStrength
import app.usesesame.android.vault.PolicyResult
import app.usesesame.android.vault.ReleasedLogin
import app.usesesame.android.vault.SecretSlot
import app.usesesame.android.vault.TrashEntry
import app.usesesame.android.vault.VaultEngine
import app.usesesame.android.vault.VaultHome
import app.usesesame.android.vault.VaultSessionHandle

private const val PREVIEW_CARD_ID = "preview-card"

internal val previewEditorFolders = listOf(
    Folder("folder-travel", "Travel desk"),
    Folder("folder-home", "Home and family"),
)

private val previewEditorCard = ItemDetail(
    id = PREVIEW_CARD_ID,
    kind = ItemKind.Card,
    revision = 3u,
    title = "Example card",
    favourite = false,
    folderId = null,
    folderName = null,
    tags = listOf("travel", "shared"),
    createdAt = 0UL,
    updatedAt = 0UL,
    fields = listOf(
        ItemField("cardholderName", "", "River Otter"),
        ItemField("expiryMonth", "", "04"),
        ItemField("expiryYear", "", "2029"),
        ItemField("brand", "", "Fictional Visa"),
        ItemField("notes", "", "Fictional card notes."),
    ),
    secrets = listOf(SecretSlot("number", "", true), SecretSlot("securityCode", "", true)),
    hasTotp = false,
)

private fun unused(): Nothing = error("The editor previews do not call this")

private class PreviewSession : VaultSessionHandle {
    override fun isLocked() = false
    override fun vaultName() = "Example vault"
    override fun vaultId() = "fictional-vault-id"
    override fun deleteLocalVault(masterPassword: ByteArray) = unused()
    override fun setupComplete() = true
    override fun resumeRecoverySetup(): ByteArray = unused()
    override fun completeRecoverySetup(kit: ByteArray) = unused()
    override fun logins(): List<LoginSummary> = unused()
    override fun loginsFor(target: FillTarget, appLabel: String): List<LoginSummary> = unused()
    override fun loginsKeptToOneAddress(target: FillTarget): List<LoginSummary> = unused()
    override fun items(kind: ItemKind?): List<ItemSummary> = unused()
    override fun home(): VaultHome = unused()
    override fun search(query: String, kind: ItemKind?, limit: Int): List<ItemSummary> = unused()
    override fun itemDetail(id: String): ItemDetail = previewEditorCard
    override fun recoveryReplacementStatus(): app.usesesame.android.vault.RecoveryReplacementStatus = unused()
    override fun requestRecoveryReplacement(): app.usesesame.android.vault.RecoveryReplacementStatus = unused()
    override fun cancelRecoveryReplacement() = unused()
    override fun completeRecoveryReplacement(masterPassword: ByteArray): app.usesesame.android.vault.ChangedMasterPassword = unused()
    override fun grantPresence(masterPassword: ByteArray) = unused()
    override fun deviceUnlockKey(masterPassword: ByteArray): ByteArray = unused()
    override fun changeMasterPassword(
        currentPassword: ByteArray?,
        recoveryKit: ByteArray?,
        newPassword: ByteArray,
    ): ChangedMasterPassword = unused()
    override fun revealField(id: String, kind: ItemKind, key: String): ByteArray = unused()
    override fun codes(): List<CodeSummary> = unused()
    override fun currentCode(id: String): CurrentCode = unused()
    override fun health(): HealthReport = unused()
    override fun beginRelease(itemId: String, target: FillTarget): String = unused()
    override fun redeem(ticket: String, target: FillTarget): ReleasedLogin = unused()
    override fun cancel(ticket: String) = unused()
    override fun saveItem(draft: ItemDraft): ItemSummary = unused()
    override fun deleteItem(id: String, expectedRevision: UInt) = unused()
    override fun trash(): List<TrashEntry> = unused()
    override fun restoreItem(id: String): ItemSummary = unused()
    override fun setFavourite(id: String, value: Boolean) = unused()
    override fun recordItemUse(id: String) = unused()
    override fun folders() = previewEditorFolders
    override fun createFolder(name: String): Folder = unused()
    override fun renameFolder(id: String, name: String) = unused()
    override fun deleteFolder(id: String) = unused()
    override fun setItemFolder(id: String, folderId: String?) = unused()
    override fun addTag(id: String, tag: String) = unused()
    override fun removeTag(id: String, tag: String) = unused()
    override fun history(id: String): List<HistoryEntry> = unused()
    override fun restoreVersion(id: String, version: String): ItemSummary = unused()
    override fun lock() = Unit
    override fun close() = Unit
    override fun importFormats(): List<ImportFormat> = unused()
    override fun previewImport(format: String, content: ByteArray): ImportPreview = unused()
    override fun previewKeepassImport(database: ByteArray, password: ByteArray): ImportPreview = unused()
    override fun commitImport(token: String, skipExactDuplicates: Boolean): ImportResult = unused()
    override fun cancelImport() = unused()
    override fun backupStatus(): BackupStatus = unused()
    override fun exportBackup(): ByteArray = unused()
    override fun inspectBackup(content: ByteArray, masterPassword: ByteArray): BackupInspection = unused()
    override fun inspectPcBackup(content: ByteArray, masterPassword: ByteArray, expectedVaultId: String): BackupInspection = unused()
    override fun inspectSafetyCopy(name: String, masterPassword: ByteArray): BackupInspection = unused()
    override fun replaceFromBackup(token: String, confirmed: ReplaceCase): ReplaceOutcome = unused()
    override fun cancelReplace() = unused()
    override fun safetyCopies(): List<SafetyCopy> = unused()
    override fun deleteSafetyCopy(name: String) = unused()
}

private class PreviewEngine : VaultEngine {
    override fun importVault(source: ByteArray, masterPassword: ByteArray, destination: String): ImportedVault = unused()
    override fun importPcVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
        expectedVaultId: String,
    ): ImportedVault = unused()
    override fun createVault(destination: String, vaultName: String, masterPassword: ByteArray): NewVault = unused()
    override fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle = unused()
    override fun unlockRecovery(path: String, recoveryKit: ByteArray): VaultSessionHandle = unused()
    override fun unlockWithDeviceKey(path: String, unlockKey: ByteArray): VaultSessionHandle = unused()
    override fun passwordStrength(password: ByteArray): PasswordStrength = unused()
    override fun checkMasterPassword(password: ByteArray): PolicyResult = unused()
}

private object ImmediateScheduler : SearchScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit): () -> Unit = {}
    override fun runInBackground(work: () -> Unit) = work()
    override fun runOnMain(action: () -> Unit) = action()
    override fun shutdown() = Unit
}

private object NoIdleTimer : IdleScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
    override fun cancel() = Unit
}

private object PreviewGenerator : GeneratorEngine {
    override fun generatePassword(options: PasswordOptions): String = unused()
    override fun generatePassphrase(options: PassphraseOptions): String = unused()
    override fun passwordEntropyBits(options: PasswordOptions): Int = unused()
    override fun passphraseEntropyBits(options: PassphraseOptions): Int = unused()
}

private fun previewEditor(kind: ItemKind, itemId: String?): ItemEditorViewModel {
    val sessions = SessionHolder(PreviewEngine(), { 0L }, NoIdleTimer)
    sessions.adopt(PreviewSession(), sessions.currentEpoch())
    val model = ItemEditorViewModel(sessions, ImmediateScheduler, PreviewGenerator, { PasswordOptions() }, kind, itemId)
    model.open()
    return model
}

internal fun newLoginEditor(): ItemEditorViewModel = previewEditor(ItemKind.Login, null).also { model ->
    model.texts.getValue(TITLE_KEY).setTextAndPlaceCursorAtEnd("Example mail")
    model.texts.getValue("url").setTextAndPlaceCursorAtEnd("https://mail.example.test")
    model.texts.getValue("username").setTextAndPlaceCursorAtEnd("river.otter@example.test")
}

internal fun existingCardEditor(): ItemEditorViewModel = previewEditor(ItemKind.Card, PREVIEW_CARD_ID)

internal fun newWifiEditor(): ItemEditorViewModel = previewEditor(ItemKind.WifiNetwork, null).also { model ->
    model.texts.getValue(TITLE_KEY).setTextAndPlaceCursorAtEnd("Example home network")
    model.texts.getValue("ssid").setTextAndPlaceCursorAtEnd("Fictional network")
}

internal fun newSshEditor(): ItemEditorViewModel = previewEditor(ItemKind.SshKey, null).also { model ->
    model.texts.getValue(TITLE_KEY).setTextAndPlaceCursorAtEnd("Example deploy key")
    model.texts.getValue("publicKey").setTextAndPlaceCursorAtEnd("ssh-ed25519 fictional-public-key")
}

internal fun newCustomEditor(): ItemEditorViewModel = previewEditor(ItemKind.CustomRecord, null).also { model ->
    model.texts.getValue(TITLE_KEY).setTextAndPlaceCursorAtEnd("Example locker")
    model.addRow()
    model.addRow()
    model.rows[0].label.setTextAndPlaceCursorAtEnd("Locker row")
    model.rows[0].value.setTextAndPlaceCursorAtEnd("Row 4")
    model.rows[1].label.setTextAndPlaceCursorAtEnd("Spare code")
    model.setRowKind(model.rows[1], CustomKind.Secret)
}

internal fun discardingEditor(): ItemEditorViewModel = newLoginEditor().also { it.requestClose() }

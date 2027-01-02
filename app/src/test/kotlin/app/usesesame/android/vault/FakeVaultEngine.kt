package app.usesesame.android.vault

class FakeVaultEngine : VaultEngine {
    var correctPassword = "correct horse".toByteArray()
    var logins = listOf(
        LoginSummary("1", "Example mail", "ada@example.test", "mail.example.test"),
        LoginSummary("2", "Example shop", "ada", "shop.example.test"),
    )
    var items = listOf(
        ItemSummary("1", ItemKind.Login, "Example mail", "ada@example.test", true, 300UL),
        ItemSummary("2", ItemKind.Login, "Example shop", "ada", false, 100UL),
        ItemSummary("3", ItemKind.Identity, "Example identity", "Ada Example", false, null),
        ItemSummary("4", ItemKind.SecureNote, "Example note", "", false, 200UL),
        ItemSummary("5", ItemKind.Card, "Example card", "Fictional Visa", true, null),
        ItemSummary("6", ItemKind.WifiNetwork, "Example router", "ExampleNet", false, null),
        ItemSummary("7", ItemKind.SshKey, "Example server", "ed25519", false, null),
        ItemSummary("8", ItemKind.SoftwareLicense, "Example editor", "Example Studio", false, null),
        ItemSummary("9", ItemKind.Document, "Example permit", "Residence card", false, null),
        ItemSummary("10", ItemKind.CustomRecord, "Example locker", "", false, null),
    )
    var details = mapOf<String, ItemDetail>()
    var secrets = mapOf<Pair<String, String>, ByteArray>()
    var codeList = listOf<CodeSummary>()
    var currentCodes = mapOf<String, CurrentCode>()
    var onUnlock: (() -> Unit)? = null
    val sessions = mutableListOf<FakeSession>()
    val imports = mutableListOf<ImportCall>()
    var importFailure: VaultException? = null
    val pcImports = mutableListOf<PcImportCall>()
    var pcImportFailure: VaultException? = null
    var pcImportGate: (() -> Unit)? = null
    var unlockedSetupComplete = true
    var createFailure: VaultException? = null
    var createGate: (() -> Unit)? = null
    val creations = mutableListOf<CreateCall>()
    val createdSessions = mutableListOf<FakeSession>()

    class CreateCall(val destination: String, val name: String, val password: ByteArray)
    var healthReport = HealthReport(0, 0, emptyList(), emptyList())
    var strength = PasswordStrength(0, emptyList())
    var policy = PolicyResult(true, null)
    var policyFailure: VaultException? = null
    val strengthCalls = mutableListOf<ByteArray>()
    val policyCalls = mutableListOf<ByteArray>()

    class ImportCall(val source: ByteArray, val password: ByteArray, val destination: String)

    class PcImportCall(
        val source: ByteArray,
        val password: ByteArray,
        val destination: String,
        val expectedVaultId: String,
    )

    override fun importPcVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
        expectedVaultId: String,
    ): ImportedVault {
        pcImports.add(PcImportCall(source.copyOf(), masterPassword.copyOf(), destination, expectedVaultId))
        pcImportGate?.invoke()
        pcImportFailure?.let { throw it }
        return ImportedVault("Example vault", logins.size.toULong())
    }

    override fun importVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
    ): ImportedVault {
        imports.add(ImportCall(source.copyOf(), masterPassword.copyOf(), destination))
        importFailure?.let { throw it }
        return ImportedVault("Example vault", logins.size.toULong())
    }

    override fun createVault(
        destination: String,
        vaultName: String,
        masterPassword: ByteArray,
    ): NewVault {
        creations.add(CreateCall(destination, vaultName, masterPassword.copyOf()))
        createGate?.invoke()
        createFailure?.let { throw it }
        val session = FakeSession(emptyList(), emptyList()).also {
            it.masterPassword = masterPassword.copyOf()
            it.setupComplete = false
            it.issuedKit = SETUP_KIT.toByteArray()
            createdSessions.add(it)
        }
        return NewVault(session, SETUP_KIT.toByteArray())
    }

    override fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle {
        onUnlock?.invoke()
        if (!masterPassword.contentEquals(correctPassword)) {
            throw VaultException(VaultErrorKind.UnlockFailed)
        }
        return FakeSession(logins, items).also {
            it.masterPassword = correctPassword.copyOf()
            it.setupComplete = unlockedSetupComplete
            it.deviceUnlockKey = deviceUnlockKey
            it.details = details
            it.secrets = secrets
            it.codeList = codeList
            it.currentCodes = currentCodes
            it.healthReport = healthReport
            sessions.add(it)
        }
    }

    override fun unlockRecovery(path: String, recoveryKit: ByteArray): VaultSessionHandle {
        if (!recoveryKit.contentEquals(SETUP_KIT.toByteArray())) throw VaultException(VaultErrorKind.WrongRecoveryKit)
        return unlock(path, correctPassword.copyOf()).also { (it as FakeSession).presenceGranted = false }
    }

    var deviceUnlockKey = "fictional-device-unlock-key".toByteArray()
    val deviceUnlockCalls = mutableListOf<ByteArray>()

    override fun unlockWithDeviceKey(path: String, unlockKey: ByteArray): VaultSessionHandle {
        deviceUnlockCalls.add(unlockKey)
        if (!unlockKey.contentEquals(deviceUnlockKey)) throw VaultException(VaultErrorKind.DeviceKeyStale)
        return unlock(path, correctPassword.copyOf())
    }

    override fun passwordStrength(password: ByteArray): PasswordStrength {
        strengthCalls.add(password)
        return strength
    }

    override fun checkMasterPassword(password: ByteArray): PolicyResult {
        policyCalls.add(password)
        policyFailure?.let { throw it }
        return policy
    }
}

const val SETUP_KIT = "ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2"
const val RESUMED_KIT = "23456-789AB-CDEFG-HJKLM-NPQRS"
const val ROTATED_KIT = "HJKLM-NPQRS-TUVWX-YZ234-56789"

class ChangeCall(
    val currentPassword: ByteArray?,
    val recoveryKit: ByteArray?,
    val newPassword: ByteArray,
    val currentPasswordCopy: ByteArray?,
    val recoveryKitCopy: ByteArray?,
    val newPasswordCopy: ByteArray,
)

class SavedDraft(
    val id: String?,
    val kind: ItemKind,
    val expectedRevision: UInt?,
    val title: String,
    val folderId: String?,
    val tags: List<String>,
    val fields: List<DraftField>,
    val secrets: Map<String, ByteArray?>,
    val totp: ByteArray?,
)

class FakeSession(
    private val logins: List<LoginSummary>,
    items: List<ItemSummary> = emptyList(),
) : VaultSessionHandle {
    private val store = items.toMutableList()
    private val revisions = mutableMapOf<String, UInt>()
    private val trashed = mutableListOf<TrashEntry>()
    private val folderList = mutableListOf<Folder>()
    private val itemFolders = mutableMapOf<String, String?>()
    private val itemTags = mutableMapOf<String, MutableList<String>>()
    private var created = 0
    val savedDrafts = mutableListOf<SavedDraft>()
    var versions = mapOf<String, List<HistoryEntry>>()
    var writeFailure: VaultException? = null
    var vaultIdValue: String? = "fictional-vault-id"
    var deleteLocalVaultFailure: VaultException? = null
    var deleteLocalVaultCalls = 0
    var removalSyncOutcome = RemovalSyncOutcome.NotInSync
    var vaultRemoval = VaultRemoval.Removed
    var deletedLocally = false
    var duringDelete: (() -> Unit)? = null
    var failAfterDeleting: VaultException? = null
    var locked = false
    var closed = false
    var lockCalls = 0
    val begun = mutableListOf<Pair<String, FillTarget>>()
    val redeemed = mutableListOf<Pair<String, FillTarget>>()
    val cancelled = mutableListOf<String>()
    var redeemFailure: VaultException? = null
    val searchCalls = mutableListOf<Triple<String, ItemKind?, Int>>()
    var homeCalls = 0
    var onBegin: (() -> Unit)? = null
    var onRedeem: (() -> Unit)? = null
    private var counter = 0
    var masterPassword = ByteArray(0)
    var details = mapOf<String, ItemDetail>()
    var secrets = mapOf<Pair<String, String>, ByteArray>()
    var codeList = listOf<CodeSummary>()
    var currentCodes = mapOf<String, CurrentCode>()
    var presenceGranted = false
    var grantFailure: VaultErrorKind? = null
    val grantedWith = mutableListOf<ByteArray>()
    val grantCalls = mutableListOf<ByteArray>()
    val recordedUses = mutableListOf<String>()
    var recordUseFailure: VaultException? = null
    val revealCalls = mutableListOf<Triple<String, ItemKind, String>>()
    val revealedArrays = mutableListOf<ByteArray>()
    val currentCodeCalls = mutableListOf<String>()
    var codesCalls = 0
    var detailCalls = 0
    var setupComplete = true
    var issuedKit = ByteArray(0)
    var resumeFailure: VaultException? = null
    var completeFailure: VaultException? = null
    var resumeCalls = 0
    val completedWith = mutableListOf<ByteArray>()
    val resumedKits = mutableListOf<ByteArray>()
    var healthReport = HealthReport(0, 0, emptyList(), emptyList())
    var attachmentFailure: VaultErrorKind? = null
    var attachmentRemoveCalls = 0
    var attachmentRead = byteArrayOf(1, 2, 3)
    val attachmentInputs = mutableListOf<ByteArray>()
    val attachmentOutputs = mutableListOf<ByteArray>()
    var attachmentList = listOf<DocumentAttachment>()
    var healthCalls = 0
    var healthFailure: VaultErrorKind? = null
    var currentKit = SETUP_KIT.toByteArray()
    var changeFailure: VaultException? = null
    var changeGate: (() -> Unit)? = null
    var safetyCopiesRemaining: UInt? = 0u
    val changeCalls = mutableListOf<ChangeCall>()
    val returnedKits = mutableListOf<ByteArray>()
    var formatList = listOf(
        ImportFormat("bitwarden-json", "Bitwarden JSON (recommended)", false, "json"),
        ImportFormat("bitwarden-csv", "Bitwarden CSV", false, "csv"),
        ImportFormat("aegis-json", "Aegis JSON", true, "json"),
        ImportFormat("keepass-kdbx", "KeePassXC", false, "kdbx"),
    )
    var importPreview: ImportPreview? = null
    var importResult = ImportResult(0, 0, 0, 0, 0, 0, 0)
    var databasePassword = "open sesame demo"
    val keepassPasswords = mutableListOf<ByteArray>()
    var previewGate: (() -> Unit)? = null
    var previewFailure: VaultException? = null
    var commitImportFailure: VaultException? = null
    var pendingImportToken: String? = null
    val previewCalls = mutableListOf<Pair<String, ByteArray>>()
    val previewContentCopies = mutableListOf<ByteArray>()
    val commitImportCalls = mutableListOf<Pair<String, Boolean>>()
    var cancelImportCalls = 0
    var backupStatusValue = BackupStatus("Example vault", 3UL, 4, false, true, 1_700_000_000UL)
    var statusCalls = 0
    var statusThread: Thread? = null
    var statusFailure: VaultException? = null
    var exportContent = "fictional-encrypted-backup".toByteArray()
    var exportFailure: VaultException? = null
    val exportedArrays = mutableListOf<ByteArray>()
    var backupInspection: BackupInspection? = null
    var inspectFailure: VaultException? = null
    var pendingReplaceToken: String? = null
    var pendingReplaceCase: ReplaceCase? = null
    var replaceFailure: VaultException? = null
    var replaceGate: (() -> Unit)? = null
    var replaceOutcome = ReplaceOutcome("sesame-before-restore-1.sesame")
    var cancelReplaceCalls = 0
    val inspectBackupCalls = mutableListOf<Pair<ByteArray, ByteArray>>()
    val inspectBackupCopies = mutableListOf<Pair<ByteArray, ByteArray>>()
    val inspectPcBackupCalls = mutableListOf<Triple<ByteArray, ByteArray, String>>()
    var pcMismatch = false
    val inspectSafetyCalls = mutableListOf<Pair<String, ByteArray>>()
    val inspectSafetyPasswordCopies = mutableListOf<ByteArray>()
    val replaceCalls = mutableListOf<Pair<String, ReplaceCase>>()
    var safetyCopyList = listOf<SafetyCopy>()
    var safetyCopiesFailure: VaultException? = null
    var deleteSafetyFailure: VaultException? = null
    val deletedSafetyCopies = mutableListOf<String>()

    override fun isLocked() = locked
    override fun vaultName() = "Example vault"

    override fun vaultId() = vaultIdValue

    override fun deleteLocalVault(masterPassword: ByteArray): RemovalResult {
        check(!locked && !closed)
        deleteLocalVaultCalls += 1
        try {
            if (!masterPassword.contentEquals(this.masterPassword)) {
                throw VaultException(VaultErrorKind.PasswordIncorrect)
            }
            duringDelete?.invoke()
            deleteLocalVaultFailure?.let { throw it }
            if (vaultRemoval != VaultRemoval.SyncNotWiped) locked = true
            deletedLocally = vaultRemoval == VaultRemoval.Removed || vaultRemoval == VaultRemoval.LeftoverFiles
            failAfterDeleting?.let { throw it }
            return RemovalResult(removalSyncOutcome, vaultRemoval)
        } finally {
            masterPassword.fill(0)
        }
    }

    override fun setupComplete(): Boolean {
        check(!locked && !closed)
        return setupComplete
    }

    override fun resumeRecoverySetup(): ByteArray {
        check(!locked && !closed)
        resumeCalls += 1
        resumeFailure?.let { throw it }
        if (setupComplete) throw VaultException(VaultErrorKind.SetupAlreadyComplete)
        issuedKit = RESUMED_KIT.toByteArray()
        return issuedKit.copyOf().also { resumedKits.add(it) }
    }

    override fun completeRecoverySetup(kit: ByteArray) {
        check(!locked && !closed)
        completedWith.add(kit)
        completeFailure?.let { throw it }
        if (setupComplete) throw VaultException(VaultErrorKind.SetupAlreadyComplete)
        if (!kit.contentEquals(issuedKit)) throw VaultException(VaultErrorKind.WrongRecoveryKit)
        setupComplete = true
    }

    override fun logins(): List<LoginSummary> {
        check(!locked && !closed)
        return logins
    }

    val loginsForTargets = mutableListOf<FillTarget>()

    override fun loginsKeptToOneAddress(target: FillTarget): List<LoginSummary> = emptyList()

    override fun loginsFor(target: FillTarget, appLabel: String): List<LoginSummary> {
        check(!locked && !closed)
        loginsForTargets.add(target)
        return if (target.webOrigin == null) logins else logins.filter { "https://${it.site}" == target.webOrigin }
    }

    override fun items(kind: ItemKind?): List<ItemSummary> {
        check(!locked && !closed)
        return sortedItems().filter { kind == null || it.kind == kind }
    }

    override fun home(): VaultHome {
        check(!locked && !closed)
        homeCalls += 1
        val sorted = sortedItems()
        val recent = sorted.filter { it.lastUsedAt != null }
            .sortedByDescending { it.lastUsedAt }
            .take(10)
        return VaultHome(sorted.filter { it.favourite }, recent)
    }

    override fun search(query: String, kind: ItemKind?, limit: Int): List<ItemSummary> {
        check(!locked && !closed)
        searchCalls.add(Triple(query, kind, limit))
        if (query.length > 256) throw VaultException(VaultErrorKind.InvalidInput)
        val words = query.lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return sortedItems()
            .filter { kind == null || it.kind == kind }
            .filter { item ->
                val text = "${item.title} ${item.subtitle}".lowercase()
                words.all { text.contains(it) }
            }
            .take(limit.coerceIn(1, 500))
    }

    private fun sortedItems() = store.sortedWith(compareBy({ it.title.lowercase() }, { it.id }))

    fun revisionOf(id: String): UInt = revisions[id] ?: 1u

    fun folderOf(id: String): String? = itemFolders[id]

    fun tagsOf(id: String): List<String> = itemTags[id].orEmpty()

    private fun writable() {
        check(!locked && !closed)
        writeFailure?.let { throw it }
    }

    private fun position(id: String): Int {
        val position = store.indexOfFirst { it.id == id }
        if (position < 0) throw VaultException(VaultErrorKind.ItemNotFound)
        return position
    }

    private fun bump(id: String) {
        revisions[id] = revisionOf(id) + 1u
    }

    override fun saveItem(draft: ItemDraft): ItemSummary {
        try {
            writable()
            savedDrafts.add(
                SavedDraft(
                    draft.id,
                    draft.kind,
                    draft.expectedRevision,
                    draft.title,
                    draft.folderId,
                    draft.tags,
                    draft.fields,
                    draft.secrets.associate { it.key to it.value?.copyOf() },
                    draft.totp?.copyOf(),
                ),
            )
            checkDraft(draft)
            val id = draft.id
            if (id == null) {
                created += 1
                val summary = ItemSummary("new-$created", draft.kind, draft.title.trim(), "", false, null)
                store.add(summary)
                return summary
            }
            val at = store.indexOfFirst { it.id == id }
            if (at < 0) {
                if (draft.expectedRevision != null) throw VaultException(VaultErrorKind.ItemNotFound)
                val summary = ItemSummary(id, draft.kind, draft.title.trim(), "", false, null)
                store.add(summary)
                return summary
            }
            val expected = draft.expectedRevision ?: throw VaultException(VaultErrorKind.IdTaken)
            if (expected != revisionOf(id)) throw VaultException(VaultErrorKind.RevisionConflict)
            val summary = store[at].copy(title = draft.title.trim())
            store[at] = summary
            bump(id)
            return summary
        } finally {
            draft.wipe()
        }
    }

    override fun deleteItem(id: String, expectedRevision: UInt) {
        writable()
        val at = position(id)
        if (expectedRevision != revisionOf(id)) throw VaultException(VaultErrorKind.RevisionConflict)
        trashed.add(TrashEntry(store.removeAt(at), 1_000UL))
    }

    override fun trash(): List<TrashEntry> {
        check(!locked && !closed)
        return trashed.toList()
    }

    override fun restoreItem(id: String): ItemSummary {
        writable()
        val entry = trashed.firstOrNull { it.item.id == id }
            ?: throw VaultException(VaultErrorKind.ItemNotFound)
        if (store.any { it.id == id }) throw VaultException(VaultErrorKind.IdTaken)
        trashed.remove(entry)
        store.add(entry.item)
        return entry.item
    }

    override fun setFavourite(id: String, value: Boolean) {
        writable()
        val at = position(id)
        store[at] = store[at].copy(favourite = value)
        bump(id)
    }

    override fun recordItemUse(id: String) {
        writable()
        recordUseFailure?.let { throw it }
        recordedUses.add(id)
    }

    override fun folders(): List<Folder> {
        check(!locked && !closed)
        return folderList.sortedBy { it.name.lowercase() }
    }

    private fun checkedFolderName(name: String, except: String? = null): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            throw VaultException(VaultErrorKind.Validation, reason = ValidationReason.Required, fieldKey = "name")
        }
        if (trimmed.length > 100) {
            throw VaultException(VaultErrorKind.Validation, reason = ValidationReason.TooLong, fieldKey = "name")
        }
        if (folderList.any { it.id != except && it.name.equals(trimmed, ignoreCase = true) }) {
            throw VaultException(VaultErrorKind.Validation, reason = ValidationReason.Duplicate, fieldKey = "name")
        }
        return trimmed
    }

    private fun folderPosition(id: String): Int {
        val position = folderList.indexOfFirst { it.id == id }
        if (position < 0) {
            throw VaultException(
                VaultErrorKind.Validation,
                reason = ValidationReason.FolderMissing,
                fieldKey = "folderId",
            )
        }
        return position
    }

    override fun createFolder(name: String): Folder {
        writable()
        val folder = Folder("folder-${folderList.size + 1}", checkedFolderName(name))
        folderList.add(folder)
        return folder
    }

    override fun renameFolder(id: String, name: String) {
        writable()
        val at = folderPosition(id)
        folderList[at] = folderList[at].copy(name = checkedFolderName(name, id))
    }

    override fun deleteFolder(id: String) {
        writable()
        folderList.removeAt(folderPosition(id))
        itemFolders.keys.toList().forEach { if (itemFolders[it] == id) itemFolders[it] = null }
    }

    override fun setItemFolder(id: String, folderId: String?) {
        writable()
        position(id)
        if (folderId != null) folderPosition(folderId)
        itemFolders[id] = folderId
        bump(id)
    }

    override fun addTag(id: String, tag: String) {
        writable()
        position(id)
        val trimmed = tag.trim()
        if (trimmed.isEmpty()) {
            throw VaultException(VaultErrorKind.Validation, reason = ValidationReason.Required, fieldKey = "tag")
        }
        val tags = itemTags.getOrPut(id) { mutableListOf() }
        if (tags.none { it.equals(trimmed, ignoreCase = true) }) tags.add(trimmed)
        bump(id)
    }

    override fun removeTag(id: String, tag: String) {
        writable()
        position(id)
        val removed = itemTags[id]?.removeAll { it.equals(tag.trim(), ignoreCase = true) } ?: false
        if (removed) bump(id)
    }

    override fun history(id: String): List<HistoryEntry> {
        check(!locked && !closed)
        return versions[id].orEmpty()
    }

    override fun restoreVersion(id: String, version: String): ItemSummary {
        writable()
        val at = position(id)
        if (versions[id].orEmpty().none { it.version == version }) {
            throw VaultException(VaultErrorKind.ItemNotFound)
        }
        bump(id)
        return store[at]
    }

    override fun itemDetail(id: String): ItemDetail {
        check(!locked && !closed)
        detailCalls += 1
        val stored = details[id] ?: throw VaultException(VaultErrorKind.ItemNotFound)
        return stored.copy(revision = revisionOf(id))
    }

    override fun documentAttachments(id: String): List<DocumentAttachment> {
        attachmentFailure?.let { throw VaultException(it) }
        return attachmentList
    }

    override fun addDocumentAttachment(id: String, revision: UInt, filename: String, contentType: String, content: ByteArray) {
        attachmentInputs.add(content)
        attachmentFailure?.let { throw VaultException(it) }
    }

    override fun removeDocumentAttachment(id: String, attachmentId: String, revision: UInt) {
        attachmentRemoveCalls++
        attachmentFailure?.let { throw VaultException(it) }
    }

    override fun readDocumentAttachment(id: String, attachmentId: String, revision: UInt): ByteArray {
        attachmentFailure?.let { throw VaultException(it) }
        if (!presenceGranted) throw VaultException(VaultErrorKind.PresenceRequired)
        return attachmentRead.copyOf().also { attachmentOutputs.add(it) }
    }

    var deviceUnlockKey = ByteArray(0)
    val issuedDeviceUnlockKeys = mutableListOf<ByteArray>()

    override fun deviceUnlockKey(masterPassword: ByteArray): ByteArray {
        grantPresence(masterPassword)
        return deviceUnlockKey.copyOf().also { issuedDeviceUnlockKeys.add(it) }
    }

    override fun grantPresence(masterPassword: ByteArray) {
        check(!locked && !closed)
        grantCalls.add(masterPassword)
        grantedWith.add(masterPassword.copyOf())
        grantFailure?.let { throw VaultException(it) }
        if (!masterPassword.contentEquals(this.masterPassword)) {
            throw VaultException(VaultErrorKind.PasswordIncorrect)
        }
        presenceGranted = true
    }

    var replacementStatus = RecoveryReplacementStatus(false, 0uL, false)
    override fun recoveryReplacementStatus(): RecoveryReplacementStatus = replacementStatus
    override fun requestRecoveryReplacement(): RecoveryReplacementStatus {
        if (!presenceGranted) throw VaultException(VaultErrorKind.PresenceRequired)
        return RecoveryReplacementStatus(true, 259200uL, false).also { replacementStatus = it }
    }
    override fun cancelRecoveryReplacement() { replacementStatus = RecoveryReplacementStatus(false, 0uL, false) }
    override fun completeRecoveryReplacement(masterPassword: ByteArray): ChangedMasterPassword {
        if (!presenceGranted) throw VaultException(VaultErrorKind.PresenceRequired)
        if (!replacementStatus.ready) throw VaultException(VaultErrorKind.RecoveryNotReady)
        return ChangedMasterPassword(ROTATED_KIT.toByteArray(), 0u)
    }

    override fun changeMasterPassword(
        currentPassword: ByteArray?,
        recoveryKit: ByteArray?,
        newPassword: ByteArray,
    ): ChangedMasterPassword {
        try {
            check(!locked && !closed)
            changeCalls.add(
                ChangeCall(
                    currentPassword,
                    recoveryKit,
                    newPassword,
                    currentPassword?.copyOf(),
                    recoveryKit?.copyOf(),
                    newPassword.copyOf(),
                ),
            )
            changeGate?.invoke()
            changeFailure?.let { throw it }
            if (recoveryKit == null || recoveryKit.isEmpty()) {
                throw VaultException(VaultErrorKind.RecoveryKitRequired)
            }
            if (!recoveryKit.contentEquals(currentKit)) throw VaultException(VaultErrorKind.WrongRecoveryKit)
            if (currentPassword != null && !currentPassword.contentEquals(masterPassword)) {
                throw VaultException(VaultErrorKind.PasswordIncorrect)
            }
            masterPassword = newPassword.copyOf()
            currentKit = ROTATED_KIT.toByteArray()
            presenceGranted = false
            val returned = currentKit.copyOf()
            returnedKits.add(returned)
            return ChangedMasterPassword(returned, safetyCopiesRemaining)
        } finally {
            currentPassword?.fill(0)
            recoveryKit?.fill(0)
            newPassword.fill(0)
        }
    }

    override fun revealField(id: String, kind: ItemKind, key: String): ByteArray {
        check(!locked && !closed)
        revealCalls.add(Triple(id, kind, key))
        if (!presenceGranted) throw VaultException(VaultErrorKind.PresenceRequired)
        val stored = secrets[id to key] ?: throw VaultException(VaultErrorKind.UnknownSlot)
        return stored.copyOf().also { revealedArrays.add(it) }
    }

    override fun codes(): List<CodeSummary> {
        check(!locked && !closed)
        codesCalls += 1
        return codeList
    }

    override fun currentCode(id: String): CurrentCode {
        check(!locked && !closed)
        currentCodeCalls.add(id)
        return currentCodes[id] ?: throw VaultException(VaultErrorKind.CodeUnavailable)
    }

    override fun health(): HealthReport {
        check(!locked && !closed)
        healthCalls += 1
        healthFailure?.let { throw VaultException(it) }
        return healthReport
    }

    override fun importFormats(): List<ImportFormat> {
        check(!locked && !closed)
        return formatList
    }

    override fun previewImport(format: String, content: ByteArray): ImportPreview {
        previewGate?.invoke()
        check(!locked && !closed)
        previewCalls.add(format to content)
        previewContentCopies.add(content.copyOf())
        pendingImportToken = null
        previewFailure?.let { throw it }
        val preview = importPreview ?: throw VaultException(VaultErrorKind.ImportParseFailed)
        pendingImportToken = preview.token
        return preview
    }

    override fun previewKeepassImport(database: ByteArray, password: ByteArray): ImportPreview {
        keepassPasswords.add(password)
        val opens = password.contentEquals(databasePassword.toByteArray())
        val preview = previewImport("keepass-kdbx", database)
        if (!opens) {
            pendingImportToken = null
            throw VaultException(VaultErrorKind.KeepassWrongPassword)
        }
        return preview
    }

    override fun commitImport(token: String, skipExactDuplicates: Boolean): ImportResult {
        check(!locked && !closed)
        commitImportCalls.add(token to skipExactDuplicates)
        val pending = pendingImportToken
        pendingImportToken = null
        commitImportFailure?.let { throw it }
        if (pending != token) throw VaultException(VaultErrorKind.ImportStale)
        return importResult
    }

    override fun cancelImport() {
        cancelImportCalls += 1
        pendingImportToken = null
    }

    override fun backupStatus(): BackupStatus {
        check(!locked && !closed)
        statusCalls += 1
        statusThread = Thread.currentThread()
        statusFailure?.let { throw it }
        return backupStatusValue
    }

    override fun exportBackup(): ByteArray {
        check(!locked && !closed)
        exportFailure?.let { throw it }
        return exportContent.copyOf().also { exportedArrays.add(it) }
    }

    override fun inspectBackup(content: ByteArray, masterPassword: ByteArray): BackupInspection {
        check(!locked && !closed)
        inspectBackupCalls.add(content to masterPassword)
        inspectBackupCopies.add(content.copyOf() to masterPassword.copyOf())
        return inspected()
    }

    override fun inspectPcBackup(
        content: ByteArray,
        masterPassword: ByteArray,
        expectedVaultId: String,
    ): BackupInspection {
        check(!locked && !closed)
        inspectPcBackupCalls.add(Triple(content.copyOf(), masterPassword.copyOf(), expectedVaultId))
        if (pcMismatch) throw VaultException(VaultErrorKind.PcVaultMismatch)
        return inspected()
    }

    override fun inspectSafetyCopy(name: String, masterPassword: ByteArray): BackupInspection {
        check(!locked && !closed)
        inspectSafetyCalls.add(name to masterPassword)
        inspectSafetyPasswordCopies.add(masterPassword.copyOf())
        if (safetyCopyList.none { it.name == name }) throw VaultException(VaultErrorKind.SafetyCopyNotFound)
        return inspected()
    }

    private fun inspected(): BackupInspection {
        pendingReplaceToken = null
        pendingReplaceCase = null
        inspectFailure?.let { throw it }
        val inspection = backupInspection ?: throw VaultException(VaultErrorKind.BackupUnreadable)
        pendingReplaceToken = inspection.token
        pendingReplaceCase = inspection.case
        return inspection
    }

    override fun replaceFromBackup(token: String, confirmed: ReplaceCase): ReplaceOutcome {
        check(!locked && !closed)
        replaceCalls.add(token to confirmed)
        replaceGate?.invoke()
        val pending = pendingReplaceToken
        val expected = pendingReplaceCase
        pendingReplaceToken = null
        pendingReplaceCase = null
        replaceFailure?.let { throw it }
        if (pending != token) throw VaultException(VaultErrorKind.BackupStale)
        if (expected != confirmed) throw VaultException(VaultErrorKind.BackupCaseMismatch)
        return replaceOutcome
    }

    override fun cancelReplace() {
        cancelReplaceCalls += 1
        pendingReplaceToken = null
        pendingReplaceCase = null
    }

    override fun safetyCopies(): List<SafetyCopy> {
        check(!locked && !closed)
        safetyCopiesFailure?.let { throw it }
        return safetyCopyList
    }

    override fun deleteSafetyCopy(name: String) {
        check(!locked && !closed)
        deleteSafetyFailure?.let { throw it }
        if (safetyCopyList.none { it.name == name }) throw VaultException(VaultErrorKind.SafetyCopyNotFound)
        deletedSafetyCopies.add(name)
        safetyCopyList = safetyCopyList.filter { it.name != name }
    }

    override fun beginRelease(itemId: String, target: FillTarget): String {
        check(!locked && !closed)
        if (logins.none { it.id == itemId }) throw VaultException(VaultErrorKind.ItemNotFound)
        begun.add(itemId to target)
        onBegin?.invoke()
        counter += 1
        return "ticket-$counter"
    }

    override fun redeem(ticket: String, target: FillTarget): ReleasedLogin {
        check(!locked && !closed)
        onRedeem?.invoke()
        redeemFailure?.let { throw it }
        redeemed.add(ticket to target)
        return ReleasedLogin("ada".toByteArray(), "pw-for-$ticket".toByteArray())
    }

    override fun cancel(ticket: String) {
        cancelled.add(ticket)
    }

    override fun lock() {
        locked = true
        lockCalls += 1
        pendingImportToken = null
        pendingReplaceToken = null
        pendingReplaceCase = null
    }

    override fun close() {
        closed = true
    }
}

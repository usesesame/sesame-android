package app.usesesame.android.vault

data class DraftField(
    val key: String,
    val value: String,
)

class DraftSecret(
    val key: String,
    val value: ByteArray?,
) {
    fun wipe() {
        value?.fill(0)
    }
}

class ItemDraft(
    val id: String?,
    val kind: ItemKind,
    val expectedRevision: UInt?,
    val title: String,
    val folderId: String?,
    val tags: List<String>,
    val fields: List<DraftField>,
    val secrets: List<DraftSecret>,
    val totp: ByteArray?,
) {
    fun wipe() {
        secrets.forEach { it.wipe() }
        totp?.fill(0)
    }
}

data class TrashEntry(
    val item: ItemSummary,
    val deletedAt: ULong,
)

data class Folder(
    val id: String,
    val name: String,
)

enum class VersionOperation {
    Edit,
    Restore,
}

data class HistoryEntry(
    val version: String,
    val capturedAt: ULong,
    val operation: VersionOperation,
    val changed: List<String>,
)

enum class ValidationReason {
    Required,
    TooLong,
    TooMany,
    Invalid,
    Unknown,
    Duplicate,
    FolderMissing,
    KindMismatch,
    VaultFull,
}

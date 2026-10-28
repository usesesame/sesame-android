package app.usesesame.android.vault

data class FillTarget(
    val packageName: String,
    val signingCertSha256: List<String>,
)

data class LoginSummary(
    val id: String,
    val title: String,
    val username: String,
    val site: String,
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

class ReleasedLogin(
    val username: ByteArray,
    val password: ByteArray,
) {
    fun wipe() {
        username.fill(0)
        password.fill(0)
    }
}

data class ImportedVault(
    val vaultName: String,
    val loginCount: ULong,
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
    Internal,
    RevisionConflict,
    IdTaken,
    Validation,
}

class VaultException(
    val kind: VaultErrorKind,
    cause: Throwable? = null,
    val reason: ValidationReason? = null,
    val fieldKey: String? = null,
) : Exception(kind.name, cause)

interface VaultSessionHandle : AutoCloseable {
    fun isLocked(): Boolean
    fun vaultName(): String
    fun logins(): List<LoginSummary>
    fun items(kind: ItemKind?): List<ItemSummary>
    fun home(): VaultHome
    fun search(query: String, kind: ItemKind?, limit: Int): List<ItemSummary>
    fun beginRelease(itemId: String, target: FillTarget): String
    fun redeem(ticket: String, target: FillTarget): ReleasedLogin
    fun cancel(ticket: String)
    fun saveItem(draft: ItemDraft): ItemSummary
    fun deleteItem(id: String, expectedRevision: UInt)
    fun trash(): List<TrashEntry>
    fun restoreItem(id: String): ItemSummary
    fun setFavourite(id: String, value: Boolean)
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

    fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle
}

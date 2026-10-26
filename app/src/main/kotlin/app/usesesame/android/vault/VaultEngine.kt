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
}

class VaultException(val kind: VaultErrorKind, cause: Throwable? = null) :
    Exception(kind.name, cause)

interface VaultSessionHandle : AutoCloseable {
    fun isLocked(): Boolean
    fun vaultName(): String
    fun logins(): List<LoginSummary>
    fun beginRelease(itemId: String, target: FillTarget): String
    fun redeem(ticket: String, target: FillTarget): ReleasedLogin
    fun cancel(ticket: String)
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

class UnavailableVaultEngine : VaultEngine {
    override fun importVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
    ): ImportedVault = throw VaultException(VaultErrorKind.Internal)

    override fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle =
        throw VaultException(VaultErrorKind.Internal)
}

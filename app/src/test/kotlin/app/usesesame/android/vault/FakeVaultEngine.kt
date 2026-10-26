package app.usesesame.android.vault

class FakeVaultEngine : VaultEngine {
    var correctPassword = "correct horse".toByteArray()
    var logins = listOf(
        LoginSummary("1", "Example mail", "ada@example.test", "mail.example.test"),
        LoginSummary("2", "Example shop", "ada", "shop.example.test"),
    )
    var onUnlock: (() -> Unit)? = null
    val sessions = mutableListOf<FakeSession>()
    val imports = mutableListOf<ImportCall>()
    var importFailure: VaultException? = null

    class ImportCall(val source: ByteArray, val password: ByteArray, val destination: String)

    override fun importVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
    ): ImportedVault {
        imports.add(ImportCall(source.copyOf(), masterPassword.copyOf(), destination))
        importFailure?.let { throw it }
        return ImportedVault("Example vault", logins.size.toULong())
    }

    override fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle {
        onUnlock?.invoke()
        if (!masterPassword.contentEquals(correctPassword)) {
            throw VaultException(VaultErrorKind.UnlockFailed)
        }
        return FakeSession(logins).also { sessions.add(it) }
    }
}

class FakeSession(private val logins: List<LoginSummary>) : VaultSessionHandle {
    var locked = false
    var closed = false
    var lockCalls = 0
    val begun = mutableListOf<Pair<String, FillTarget>>()
    val redeemed = mutableListOf<Pair<String, FillTarget>>()
    val cancelled = mutableListOf<String>()
    var redeemFailure: VaultException? = null
    var onBegin: (() -> Unit)? = null
    var onRedeem: (() -> Unit)? = null
    private var counter = 0

    override fun isLocked() = locked
    override fun vaultName() = "Example vault"

    override fun logins(): List<LoginSummary> {
        check(!locked && !closed)
        return logins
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
    }

    override fun close() {
        closed = true
    }
}

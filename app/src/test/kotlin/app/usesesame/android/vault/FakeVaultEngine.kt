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
    var healthReport = HealthReport(0, 0, emptyList(), emptyList())
    var strength = PasswordStrength(0, emptyList())
    var policy = PolicyResult(true, null)
    val strengthCalls = mutableListOf<ByteArray>()
    val policyCalls = mutableListOf<ByteArray>()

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
        return FakeSession(logins, items).also {
            it.masterPassword = correctPassword.copyOf()
            it.details = details
            it.secrets = secrets
            it.codeList = codeList
            it.currentCodes = currentCodes
            it.healthReport = healthReport
            sessions.add(it)
        }
    }

    override fun passwordStrength(password: ByteArray): PasswordStrength {
        strengthCalls.add(password)
        return strength
    }

    override fun checkMasterPassword(password: ByteArray): PolicyResult {
        policyCalls.add(password)
        return policy
    }
}

class FakeSession(
    private val logins: List<LoginSummary>,
    private val items: List<ItemSummary> = emptyList(),
) : VaultSessionHandle {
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
    val revealCalls = mutableListOf<Triple<String, ItemKind, String>>()
    val revealedArrays = mutableListOf<ByteArray>()
    val currentCodeCalls = mutableListOf<String>()
    var codesCalls = 0
    var detailCalls = 0
    var healthReport = HealthReport(0, 0, emptyList(), emptyList())
    var healthCalls = 0
    var healthFailure: VaultErrorKind? = null

    override fun isLocked() = locked
    override fun vaultName() = "Example vault"

    override fun logins(): List<LoginSummary> {
        check(!locked && !closed)
        return logins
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

    private fun sortedItems() = items.sortedWith(compareBy({ it.title.lowercase() }, { it.id }))

    override fun itemDetail(id: String): ItemDetail {
        check(!locked && !closed)
        detailCalls += 1
        return details[id] ?: throw VaultException(VaultErrorKind.ItemNotFound)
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

package app.usesesame.android.vault

import uniffi.sesame_mobile.InternalException
import uniffi.sesame_mobile.MobileException
import uniffi.sesame_mobile.VaultSession
import uniffi.sesame_mobile.FillTarget as RustFillTarget
import uniffi.sesame_mobile.ItemKind as RustItemKind
import uniffi.sesame_mobile.ItemDetail as RustItemDetail
import uniffi.sesame_mobile.ItemSummary as RustItemSummary
import uniffi.sesame_mobile.FindingKind as RustFindingKind
import uniffi.sesame_mobile.HealthReport as RustHealthReport
import uniffi.sesame_mobile.PolicyRule as RustPolicyRule
import uniffi.sesame_mobile.checkMasterPassword as rustCheckMasterPassword
import uniffi.sesame_mobile.importVault as rustImportVault
import uniffi.sesame_mobile.passwordStrength as rustPasswordStrength

class RustVaultEngine : VaultEngine {
    override fun importVault(
        source: ByteArray,
        masterPassword: ByteArray,
        destination: String,
    ): ImportedVault = guarded {
        val imported = rustImportVault(source, masterPassword, destination)
        ImportedVault(imported.vaultName, imported.loginCount)
    }

    override fun unlock(path: String, masterPassword: ByteArray): VaultSessionHandle = guarded {
        RustSession(VaultSession.unlock(path, masterPassword))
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

private class RustSession(private val session: VaultSession) : VaultSessionHandle {
    override fun isLocked(): Boolean = guarded { session.isLocked() }

    override fun vaultName(): String = guarded { session.vaultName() }

    override fun logins(): List<LoginSummary> = guarded {
        session.logins().map { LoginSummary(it.id, it.title, it.username, it.site) }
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

    override fun grantPresence(masterPassword: ByteArray) = guarded {
        session.grantPresence(masterPassword)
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

    override fun lock() = guarded { session.lock() }

    override fun close() = session.close()
}

private fun FillTarget.toRust() = RustFillTarget(packageName, signingCertSha256)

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
                HealthItem(item.id, item.title, item.subtitle, item.kinds.map { it.toDomain() })
            },
        )
    },
    reuseGroups = reuseGroups.map { ReuseGroup(it.group.toInt(), it.itemIds) },
)

private fun RustItemSummary.toDomain() =
    ItemSummary(id, kind.toDomain(), title, subtitle, favourite, lastUsedAt)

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
)

internal inline fun <T> guarded(block: () -> T): T = try {
    block()
} catch (error: MobileException) {
    throw VaultException(error.toKind(), error)
} catch (error: InternalException) {
    throw VaultException(VaultErrorKind.Internal, error)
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
    is MobileException.WrongKind -> VaultErrorKind.WrongKind
    is MobileException.UnknownSlot -> VaultErrorKind.UnknownSlot
    is MobileException.EmptySlot -> VaultErrorKind.EmptySlot
    is MobileException.CodeUnavailable -> VaultErrorKind.CodeUnavailable
    is MobileException.Internal -> VaultErrorKind.Internal
}

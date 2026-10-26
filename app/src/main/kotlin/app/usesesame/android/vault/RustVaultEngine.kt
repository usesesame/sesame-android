package app.usesesame.android.vault

import uniffi.sesame_mobile.InternalException
import uniffi.sesame_mobile.MobileException
import uniffi.sesame_mobile.VaultSession
import uniffi.sesame_mobile.FillTarget as RustFillTarget
import uniffi.sesame_mobile.importVault as rustImportVault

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
}

private class RustSession(private val session: VaultSession) : VaultSessionHandle {
    override fun isLocked(): Boolean = guarded { session.isLocked() }

    override fun vaultName(): String = guarded { session.vaultName() }

    override fun logins(): List<LoginSummary> = guarded {
        session.logins().map { LoginSummary(it.id, it.title, it.username, it.site) }
    }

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

private inline fun <T> guarded(block: () -> T): T = try {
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
    is MobileException.Internal -> VaultErrorKind.Internal
}

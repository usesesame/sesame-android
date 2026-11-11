package app.usesesame.android.vault

import uniffi.sesame_mobile.BackupInspection as RustBackupInspection
import uniffi.sesame_mobile.BackupStatus as RustBackupStatus
import uniffi.sesame_mobile.ReplaceCase as RustReplaceCase
import uniffi.sesame_mobile.ReplaceOutcome as RustReplaceOutcome
import uniffi.sesame_mobile.SafetyCopy as RustSafetyCopy
import uniffi.sesame_mobile.VaultSession

internal class RustBackupOps(private val session: VaultSession) : BackupOps {
    override fun backupStatus(): BackupStatus = guarded { session.backupStatus().toDomain() }

    override fun exportBackup(): ByteArray = guarded { session.exportBackup() }

    override fun inspectBackup(content: ByteArray, masterPassword: ByteArray): BackupInspection = guarded {
        session.inspectBackup(content, masterPassword).toDomain()
    }

    override fun inspectPcBackup(
        content: ByteArray,
        masterPassword: ByteArray,
        expectedVaultId: String,
    ): BackupInspection = guarded {
        session.inspectPcBackup(content, masterPassword, expectedVaultId).toDomain()
    }

    override fun inspectSafetyCopy(name: String, masterPassword: ByteArray): BackupInspection = guarded {
        session.inspectSafetyCopy(name, masterPassword).toDomain()
    }

    override fun replaceFromBackup(token: String, confirmed: ReplaceCase): ReplaceOutcome = guarded {
        session.replaceFromBackup(token, confirmed.toRust()).toDomain()
    }

    override fun cancelReplace() = guarded { session.cancelReplace() }

    override fun safetyCopies(): List<SafetyCopy> = guarded {
        session.safetyCopies().map { it.toDomain() }
    }

    override fun deleteSafetyCopy(name: String) = guarded { session.deleteSafetyCopy(name) }
}

private fun RustReplaceCase.toDomain(): ReplaceCase = when (this) {
    RustReplaceCase.SAME_VAULT -> ReplaceCase.SameVault
    RustReplaceCase.SAME_VAULT_CHANGED_ON_PHONE -> ReplaceCase.SameVaultChangedOnPhone
    RustReplaceCase.DIFFERENT_VAULT -> ReplaceCase.DifferentVault
}

private fun ReplaceCase.toRust(): RustReplaceCase = when (this) {
    ReplaceCase.SameVault -> RustReplaceCase.SAME_VAULT
    ReplaceCase.SameVaultChangedOnPhone -> RustReplaceCase.SAME_VAULT_CHANGED_ON_PHONE
    ReplaceCase.DifferentVault -> RustReplaceCase.DIFFERENT_VAULT
}

private fun RustBackupStatus.toDomain() = BackupStatus(
    vaultName = vaultName,
    revision = revision,
    itemCount = itemCount.toInt(),
    changedOnPhone = changedOnPhone,
    baselineKnown = baselineKnown,
    baselineSetAt = baselineSetAt,
)

private fun RustBackupInspection.toDomain() = BackupInspection(
    token = token,
    vaultName = vaultName,
    itemCount = itemCount.toInt(),
    loginCount = loginCount.toInt(),
    backupRevision = backupRevision,
    phoneRevision = phoneRevision,
    sameVault = sameVault,
    changedOnPhone = changedOnPhone,
    backupIsOlder = backupIsOlder,
    setupComplete = setupComplete,
    case = case.toDomain(),
)

private fun RustReplaceOutcome.toDomain() = ReplaceOutcome(safetyCopy)

private fun RustSafetyCopy.toDomain() = SafetyCopy(name, reason, createdAt, sizeBytes)

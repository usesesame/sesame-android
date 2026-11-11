package app.usesesame.android.vault

enum class ReplaceCase {
    SameVault,
    SameVaultChangedOnPhone,
    DifferentVault,
}

data class BackupStatus(
    val vaultName: String,
    val revision: ULong,
    val itemCount: Int,
    val changedOnPhone: Boolean,
    val baselineKnown: Boolean,
    val baselineSetAt: ULong?,
)

data class BackupInspection(
    val token: String,
    val vaultName: String,
    val itemCount: Int,
    val loginCount: Int,
    val backupRevision: ULong,
    val phoneRevision: ULong,
    val sameVault: Boolean,
    val changedOnPhone: Boolean,
    val backupIsOlder: Boolean,
    val setupComplete: Boolean,
    val case: ReplaceCase,
)

data class ReplaceOutcome(
    val safetyCopy: String,
)

data class SafetyCopy(
    val name: String,
    val reason: String,
    val createdAt: ULong,
    val sizeBytes: ULong,
)

interface BackupOps {
    fun backupStatus(): BackupStatus
    fun exportBackup(): ByteArray
    fun inspectBackup(content: ByteArray, masterPassword: ByteArray): BackupInspection
    fun inspectPcBackup(content: ByteArray, masterPassword: ByteArray, expectedVaultId: String): BackupInspection
    fun inspectSafetyCopy(name: String, masterPassword: ByteArray): BackupInspection
    fun replaceFromBackup(token: String, confirmed: ReplaceCase): ReplaceOutcome
    fun cancelReplace()
    fun safetyCopies(): List<SafetyCopy>
    fun deleteSafetyCopy(name: String)
}

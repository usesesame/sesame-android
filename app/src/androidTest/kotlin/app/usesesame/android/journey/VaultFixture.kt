package app.usesesame.android.journey

import android.app.Instrumentation
import app.usesesame.android.sesame
import java.io.File
import org.junit.Assert.assertTrue

internal const val MASTER_PASSWORD = "fictional-otter-meadow-42"
private const val FIXTURE_ASSET = "fictional-3.sesame"
private const val BACKUP_FOLDER = "journey-vault-backup"
private const val HAD_VAULT_MARKER = "had-vault"

internal class VaultFixture(private val instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext
    private val app = context.sesame
    private val vaultDirectory = File(app.repository.vaultPath).parentFile!!
    private val backupDirectory = File(context.cacheDir, BACKUP_FOLDER)

    private fun installFictionalVault() {
        val stream = instrumentation.context.assets.open(FIXTURE_ASSET)
        stream.use { app.repository.importFrom(it, MASTER_PASSWORD.toByteArray(Charsets.UTF_8)) }
    }

    fun replaceWithFictionalVault() {
        backUp()
        app.sessions.lock()
        vaultDirectory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        installFictionalVault()
        app.sessions.lock()
    }

    fun backUp() {
        backupDirectory.deleteRecursively()
        assertTrue(backupDirectory.mkdirs())
        val existing = vaultDirectory.listFiles().orEmpty()
        if (existing.isNotEmpty()) File(backupDirectory, HAD_VAULT_MARKER).writeText("")
        existing.forEach { it.copyRecursively(File(backupDirectory, it.name), overwrite = true) }
    }

    fun restore() {
        if (!backupDirectory.exists()) return
        vaultDirectory.listFiles().orEmpty().forEach { it.deleteRecursively() }
        if (File(backupDirectory, HAD_VAULT_MARKER).exists()) {
            vaultDirectory.mkdirs()
            backupDirectory.listFiles().orEmpty()
                .filter { it.name != HAD_VAULT_MARKER }
                .forEach { it.copyRecursively(File(vaultDirectory, it.name), overwrite = true) }
        }
        backupDirectory.deleteRecursively()
    }
}

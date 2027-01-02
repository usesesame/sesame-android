package app.usesesame.android.biometric

import app.usesesame.android.session.SessionHolder
import java.io.File
import java.security.KeyStore

private const val OLD_ALIAS = "sesame.device-unlock.v1"
private const val OLD_FILE = "device-unlock.v1"

class OldQuickUnlock(
    private val directory: File,
    sessions: SessionHolder,
    private val deleteKey: (String) -> Unit = ::deleteStoredKey,
) {
    private val file = File(directory, OLD_FILE)

    init {
        sessions.addUnlockListener(::remove)
    }

    val wasOn: Boolean
        get() = file.exists()

    private fun remove() {
        runCatching { deleteKey(OLD_ALIAS) }
        file.delete()
        File(directory, "$OLD_FILE.new").delete()
    }
}

private fun deleteStoredKey(alias: String) =
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)

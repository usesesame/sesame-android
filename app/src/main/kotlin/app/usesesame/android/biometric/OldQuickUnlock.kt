package app.usesesame.android.biometric

import java.io.File
import java.security.KeyStore

private const val OLD_ALIAS = "sesame.device-unlock.v1"

class OldQuickUnlock(
    private val file: File,
    private val deleteKey: () -> Unit = ::deleteOldKey,
) {
    val wasOn: Boolean
        get() = file.exists()

    fun remove() {
        runCatching(deleteKey)
        file.delete()
        File("${file.path}.new").delete()
    }
}

private fun deleteOldKey() =
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(OLD_ALIAS)

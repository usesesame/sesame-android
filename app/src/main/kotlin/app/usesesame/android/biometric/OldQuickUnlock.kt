package app.usesesame.android.biometric

import java.io.File
import java.security.KeyStore

private const val OLD_ALIAS = "sesame.device-unlock.v1"

fun removeOldQuickUnlock(file: File, deleteKey: () -> Unit = ::deleteOldKey) {
    if (!file.exists()) return
    runCatching(deleteKey)
    file.delete()
}

private fun deleteOldKey() =
    KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(OLD_ALIAS)

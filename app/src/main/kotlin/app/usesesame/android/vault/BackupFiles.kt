package app.usesesame.android.vault

import android.content.ContentResolver
import android.net.Uri
import java.io.InputStream

fun readBackup(stream: InputStream): ByteArray = readBounded(stream, MAX_VAULT_FILE_BYTES)

fun readBackup(resolver: ContentResolver, uri: Uri): ByteArray {
    val stream = try {
        resolver.openInputStream(uri)
    } catch (error: Exception) {
        throw VaultException(VaultErrorKind.StorageFailed, error)
    } ?: throw VaultException(VaultErrorKind.StorageFailed)
    return stream.use { readBackup(it) }
}

fun writeBackup(resolver: ContentResolver, uri: Uri, bytes: ByteArray) {
    val stream = resolver.openOutputStream(uri, "wt") ?: throw VaultException(VaultErrorKind.StorageFailed)
    stream.use {
        it.write(bytes)
        it.flush()
    }
}

package app.usesesame.android.vault

import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InterruptedIOException

fun readExport(stream: InputStream): ByteArray = try {
    readBounded(stream, MAX_IMPORT_BYTES)
} catch (failure: VaultException) {
    if (failure.kind == VaultErrorKind.TooLarge) {
        throw VaultException(VaultErrorKind.ImportTooLarge, failure)
    }
    throw failure
}

fun readExport(resolver: ContentResolver, uri: Uri, stopped: () -> Boolean): ByteArray {
    val stream = try {
        resolver.openInputStream(uri)
    } catch (error: Exception) {
        throw VaultException(VaultErrorKind.StorageFailed, error)
    } ?: throw VaultException(VaultErrorKind.StorageFailed)
    return StoppableStream(stream, stopped).use { readExport(it) }
}

class StoppableStream(source: InputStream, private val stopped: () -> Boolean) : FilterInputStream(source) {
    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (stopped()) throw InterruptedIOException()
        return super.read(bytes, offset, length)
    }
}

fun displayNameOf(resolver: ContentResolver, uri: Uri): String = try {
    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
    }.orEmpty()
} catch (_: Exception) {
    ""
}

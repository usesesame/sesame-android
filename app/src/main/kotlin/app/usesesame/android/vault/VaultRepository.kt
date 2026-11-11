package app.usesesame.android.vault

import android.content.ContentResolver
import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

const val MAX_VAULT_FILE_BYTES: Long = 64L * 1024 * 1024

private const val VAULT_FILE_NAME = "vault.sesame"
private const val READ_CHUNK_BYTES = 64 * 1024

class VaultRepository(
    private val vaultDirectory: File,
    private val engine: VaultEngine,
    private val maxBytes: Long = MAX_VAULT_FILE_BYTES,
) {
    val vaultPath: String
        get() = File(vaultDirectory, VAULT_FILE_NAME).absolutePath

    fun hasVault(): Boolean = File(vaultDirectory, VAULT_FILE_NAME).isFile

    fun importFrom(stream: InputStream, masterPassword: ByteArray): ImportedVault {
        var source: ByteArray? = null
        try {
            ensureDirectory()
            source = readBounded(stream, maxBytes)
            return engine.importVault(source, masterPassword, vaultPath)
        } finally {
            masterPassword.fill(0)
            source?.fill(0)
        }
    }

    fun importPcVault(source: ByteArray, masterPassword: ByteArray, expectedVaultId: String): ImportedVault {
        try {
            ensureDirectory()
            return engine.importPcVault(source, masterPassword, vaultPath, expectedVaultId)
        } finally {
            masterPassword.fill(0)
            source.fill(0)
        }
    }

    fun createVault(vaultName: String, masterPassword: ByteArray): NewVault {
        try {
            ensureDirectory()
            return engine.createVault(vaultPath, vaultName, masterPassword)
        } finally {
            masterPassword.fill(0)
        }
    }

    fun checkMasterPassword(password: ByteArray): PolicyResult {
        try {
            return engine.checkMasterPassword(password)
        } finally {
            password.fill(0)
        }
    }

    fun importFromUri(
        resolver: ContentResolver,
        uri: Uri,
        masterPassword: ByteArray,
    ): ImportedVault {
        val stream = try {
            resolver.openInputStream(uri)
        } catch (error: Exception) {
            masterPassword.fill(0)
            throw VaultException(VaultErrorKind.StorageFailed, error)
        }
        if (stream == null) {
            masterPassword.fill(0)
            throw VaultException(VaultErrorKind.StorageFailed)
        }
        return stream.use { importFrom(it, masterPassword) }
    }

    private fun ensureDirectory() {
        try {
            Files.createDirectories(
                vaultDirectory.toPath(),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")),
            )
        } catch (error: IOException) {
            throw VaultException(VaultErrorKind.StorageFailed, error)
        }
    }
}

fun readBounded(stream: InputStream, maxBytes: Long): ByteArray {
    var buffer = ByteArray(minOf(READ_CHUNK_BYTES.toLong(), maxBytes + 1).toInt())
    var length = 0
    try {
        while (true) {
            if (length == buffer.size) {
                val grown = minOf(buffer.size.toLong() * 2, maxBytes + 1).toInt()
                val next = buffer.copyOf(grown)
                buffer.fill(0)
                buffer = next
            }
            val room = minOf(buffer.size - length, READ_CHUNK_BYTES)
            val read = stream.read(buffer, length, room)
            if (read < 0) break
            length += read
            if (length > maxBytes) {
                buffer.fill(0)
                throw VaultException(VaultErrorKind.TooLarge)
            }
        }
    } catch (error: IOException) {
        buffer.fill(0)
        throw VaultException(VaultErrorKind.StorageFailed, error)
    }
    val result = buffer.copyOf(length)
    buffer.fill(0)
    return result
}

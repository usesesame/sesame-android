package app.usesesame.android.pclink

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64

interface PcLinkCipher {
    fun encrypt(plaintext: ByteArray, aad: ByteArray): ByteArray

    fun decrypt(ciphertext: ByteArray, aad: ByteArray): ByteArray
}

class PcLinkCipherException(
    val reason: PcLinkBrokenReason,
    cause: Throwable? = null,
) : Exception(reason.name, cause)

object PcLinkStateCodec {
    private const val STATE_VERSION = 1
    private const val MAX_STRING_BYTES = 32 * 1024
    private const val MAX_NAME_BYTES = 4 * 1024
    private const val MAX_ALIAS_BYTES = 256
    private const val MAX_HOST_BYTES = 255
    private const val MAX_TIMESTAMP_MILLIS = 253_402_300_799_999L

    fun encode(record: PcLinkRecord): ByteArray {
        val out = ByteArrayOutputStream()
        DataOutputStream(out).use { data ->
            data.writeInt(STATE_VERSION)
            data.writeBoolean(record.active)
            data.writeString(record.linkId, MAX_STRING_BYTES)
            data.writeString(record.vaultId, MAX_STRING_BYTES)
            data.writeString(record.vaultName, MAX_NAME_BYTES)
            data.writeString(record.desktopPin, MAX_STRING_BYTES)
            data.writeString(record.caCertificate, MAX_STRING_BYTES)
            data.writeString(record.leafCertificate, MAX_STRING_BYTES)
            data.writeString(record.signingKeyAlias, MAX_ALIAS_BYTES)
            data.writeString(record.host, MAX_HOST_BYTES)
            data.writeInt(record.retrievalPort)
            data.writeInt(record.pairingPort ?: 0)
            data.writeString(record.scope ?: "", MAX_ALIAS_BYTES)
            data.writeLong(record.lastRetrievedAt ?: -1L)
        }
        return out.toByteArray()
    }

    fun decode(bytes: ByteArray): PcLinkRecord {
        val data = DataInputStream(ByteArrayInputStream(bytes))
        val version = data.readInt()
        if (version != STATE_VERSION) throw PcLinkCodecException(PcLinkBrokenReason.UnsupportedVersion)
        val active = data.readBoolean()
        val linkId = data.readString(MAX_STRING_BYTES)
        val vaultId = data.readString(MAX_STRING_BYTES)
        val vaultName = data.readString(MAX_NAME_BYTES)
        val desktopPin = data.readString(MAX_STRING_BYTES)
        val caCertificate = data.readString(MAX_STRING_BYTES)
        val leafCertificate = data.readString(MAX_STRING_BYTES)
        val signingKeyAlias = data.readString(MAX_ALIAS_BYTES)
        val host = data.readString(MAX_HOST_BYTES)
        val retrievalPort = data.readInt()
        val pairingPortValue = data.readInt()
        val scopeValue = data.readString(MAX_ALIAS_BYTES)
        val lastRetrievedAt = data.readLong()
        if (data.available() != 0) throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        if (!PcWire.isIdentifier(linkId) || !PcWire.isVaultId(vaultId)) {
            throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        }
        if (vaultName.isEmpty() || vaultName.length > 1024) {
            throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        }
        PcWire.requireFingerprint(desktopPin)
        PcWire.decodeCertificate(caCertificate)
        PcWire.decodeCertificate(leafCertificate)
        if (signingKeyAlias.isEmpty() || signingKeyAlias.length > MAX_ALIAS_BYTES) {
            throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        }
        if (host.isEmpty() || host.length > MAX_HOST_BYTES) {
            throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        }
        if (retrievalPort !in 1..65535) throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        if (lastRetrievedAt < -1L || lastRetrievedAt > MAX_TIMESTAMP_MILLIS) {
            throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        }
        val pairingPort = if (pairingPortValue == 0) null else {
            if (pairingPortValue !in 1..65535) throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
            pairingPortValue
        }
        return PcLinkRecord(
            active = active,
            linkId = linkId,
            vaultId = vaultId,
            vaultName = vaultName,
            desktopPin = desktopPin,
            caCertificate = caCertificate,
            leafCertificate = leafCertificate,
            signingKeyAlias = signingKeyAlias,
            host = host,
            retrievalPort = retrievalPort,
            pairingPort = pairingPort,
            scope = scopeValue.ifEmpty { null },
            lastRetrievedAt = if (lastRetrievedAt < 0) null else lastRetrievedAt,
        )
    }

    private fun DataOutputStream.writeString(value: String, maxBytes: Int) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > maxBytes) throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readString(maxBytes: Int): String {
        val length = readInt()
        if (length < 0 || length > maxBytes || length > available()) {
            throw PcLinkCodecException(PcLinkBrokenReason.Tampered)
        }
        val bytes = ByteArray(length)
        readFully(bytes)
        return bytes.toString(Charsets.UTF_8)
    }
}

class PcLinkCodecException(
    val reason: PcLinkBrokenReason,
) : Exception(reason.name)

class PcLinkFileStore(
    private val file: File,
    private val cipher: PcLinkCipher,
) : PcLinkStore {
    override fun load(): PcLinkLoad {
        if (!file.exists()) return PcLinkLoad.None
        val bytes = try {
            if (file.length() > MAX_FILE_BYTES) return PcLinkLoad.Broken(PcLinkBrokenReason.Tampered)
            file.readBytes()
        } catch (_: IOException) {
            return PcLinkLoad.Broken(PcLinkBrokenReason.Tampered)
        }
        if (bytes.size < MAGIC.size + 1) return PcLinkLoad.Broken(PcLinkBrokenReason.Tampered)
        if (!bytes.copyOfRange(0, MAGIC.size).contentEquals(MAGIC)) {
            return PcLinkLoad.Broken(PcLinkBrokenReason.Tampered)
        }
        val version = bytes[MAGIC.size].toInt() and 0xff
        if (version != ENVELOPE_VERSION) return PcLinkLoad.Broken(PcLinkBrokenReason.UnsupportedVersion)
        val ciphertext = bytes.copyOfRange(MAGIC.size + 1, bytes.size)
        val plaintext = try {
            cipher.decrypt(ciphertext, AAD)
        } catch (error: PcLinkCipherException) {
            return PcLinkLoad.Broken(error.reason)
        } catch (_: Exception) {
            return PcLinkLoad.Broken(PcLinkBrokenReason.Tampered)
        }
        return try {
            PcLinkLoad.Linked(PcLinkStateCodec.decode(plaintext))
        } catch (error: PcLinkCodecException) {
            PcLinkLoad.Broken(error.reason)
        } catch (_: Exception) {
            PcLinkLoad.Broken(PcLinkBrokenReason.Tampered)
        } finally {
            plaintext.fill(0)
            ciphertext.fill(0)
            bytes.fill(0)
        }
    }

    override fun save(record: PcLinkRecord) {
        val plaintext = PcLinkStateCodec.encode(record)
        var temp: File? = null
        try {
            ensureDirectory()
            val ciphertext = cipher.encrypt(plaintext, AAD)
            temp = File(file.parentFile, "${file.name}.tmp-${PcWire.randomIdentifier()}")
            FileOutputStream(temp).use { stream ->
                stream.write(MAGIC)
                stream.write(ENVELOPE_VERSION)
                stream.write(ciphertext)
                stream.flush()
                stream.fd.sync()
            }
            setPrivate(temp)
            try {
                Files.move(
                    temp.toPath(),
                    file.toPath(),
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING,
                )
            } catch (_: IOException) {
                Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            setPrivate(file)
            ciphertext.fill(0)
        } catch (error: Exception) {
            temp?.let { runCatching { it.delete() } }
            throw PcLinkException(PcLinkErrorKind.LinkStorageFailed, error)
        } finally {
            plaintext.fill(0)
        }
    }

    override fun delete(): Boolean {
        val deleted = runCatching { if (file.exists()) file.delete() else true }.getOrDefault(false)
        return deleted && !file.exists()
    }

    fun exists(): Boolean = file.exists()

    private fun ensureDirectory() {
        val parent = file.parentFile ?: return
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("directory")
        setPrivate(parent)
    }

    private fun setPrivate(target: File) {
        runCatching {
            val permissions = if (target.isDirectory) {
                PosixFilePermissions.fromString("rwx------")
            } else {
                PosixFilePermissions.fromString("rw-------")
            }
            Files.setPosixFilePermissions(target.toPath(), permissions)
        }
    }

    companion object {
        private val MAGIC = "SESAMEPC".toByteArray(Charsets.US_ASCII)
        private const val ENVELOPE_VERSION = 1
        private const val MAX_FILE_BYTES = 128 * 1024
        private val AAD = "sesame-pc-link-state-v1".toByteArray(Charsets.US_ASCII)
    }
}

class InMemoryPcLinkStore(initial: PcLinkLoad = PcLinkLoad.None) : PcLinkStore {
    var loadResult: PcLinkLoad = initial
        private set
    var saved: PcLinkRecord? = null
        private set
    var deletes = 0
        private set

    override fun load(): PcLinkLoad = loadResult

    override fun save(record: PcLinkRecord) {
        saved = record
        loadResult = PcLinkLoad.Linked(record)
    }

    override fun delete(): Boolean {
        deletes += 1
        loadResult = PcLinkLoad.None
        saved = null
        return true
    }

    fun setLoad(result: PcLinkLoad) {
        loadResult = result
    }
}

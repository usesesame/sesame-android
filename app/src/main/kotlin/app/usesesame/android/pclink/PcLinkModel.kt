package app.usesesame.android.pclink

import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.ImportedVault
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.ReplaceOutcome
import java.io.OutputStream
import java.net.Socket
import javax.net.ssl.X509ExtendedKeyManager

const val PC_LINK_VERSION: Int = 1
const val PC_LINK_MAX_SNAPSHOT_BYTES: Long = 64L * 1024 * 1024
const val PC_LINK_MAX_JSON_BYTES: Int = 16 * 1024
const val PC_LINK_MAX_REQUEST_BYTES: Int = 4 * 1024
const val PC_LINK_PAIRING_WINDOW_MS: Long = 120_000
const val PC_LINK_RETRIEVAL_TIMEOUT_MS: Long = 90_000
const val PC_LINK_DISCOVERY_TIMEOUT_MS: Long = 6_000
const val PC_LINK_SERVICE_TYPE: String = "_sesame-pc._tcp."

data class PcEndpoint(
    val host: String,
    val port: Int,
    val scope: String? = null,
)

data class PcDiscoveredPc(
    val serviceName: String,
    val endpoint: PcEndpoint,
    val pairingPort: Int?,
    val desktopPin: String,
)

data class PcLinkRecord(
    val active: Boolean,
    val linkId: String,
    val vaultId: String,
    val vaultName: String,
    val desktopPin: String,
    val caCertificate: String,
    val leafCertificate: String,
    val signingKeyAlias: String,
    val host: String,
    val retrievalPort: Int,
    val pairingPort: Int?,
    val scope: String?,
    val lastRetrievedAt: Long?,
) {
    fun endpoint(): PcEndpoint = PcEndpoint(host, retrievalPort, scope)

    fun withEndpoint(endpoint: PcEndpoint): PcLinkRecord =
        copy(host = endpoint.host, retrievalPort = endpoint.port, scope = endpoint.scope)

    fun withLastRetrievedAt(at: Long): PcLinkRecord = copy(lastRetrievedAt = at)

    fun activeRecord(): PcLinkRecord = copy(active = true)
}

sealed interface PcLinkLoad {
    data object None : PcLinkLoad

    data class Linked(val record: PcLinkRecord) : PcLinkLoad

    data class Broken(val reason: PcLinkBrokenReason) : PcLinkLoad
}

enum class PcLinkBrokenReason {
    MissingRecord,
    MissingKey,
    InvalidatedKey,
    Tampered,
    UnsupportedVersion,
    Incomplete,
}

enum class PcLinkErrorKind {
    InvalidEndpoint,
    PublicEndpoint,
    InvalidPin,
    InvalidCode,
    InvalidLabel,
    DiscoveryUnavailable,
    PcNotFound,
    Unreachable,
    TlsFailed,
    PinMismatch,
    PcLocked,
    PcUnavailable,
    PcDenied,
    PcRevoked,
    LinkExpired,
    LinkRateLimited,
    WrongVault,
    InvalidState,
    MalformedResponse,
    ResponseTooLarge,
    SnapshotTooLarge,
    SnapshotTruncated,
    SnapshotInvalid,
    LinkMissing,
    LinkBroken,
    LinkStorageFailed,
    KeyInvalidated,
    StaleAuthority,
    VaultLocked,
    DestinationExists,
    CommitPending,
    Cancelled,
    UnsupportedVersion,
}

class PcLinkException(
    val kind: PcLinkErrorKind,
    cause: Throwable? = null,
) : Exception(kind.name, cause)

class PcTransferControl {
    @Volatile
    private var cancelled = false

    @Volatile
    private var socket: Socket? = null

    fun attach(socket: Socket) {
        this.socket = socket
        if (cancelled) runCatching { socket.close() }
    }

    fun cancel() {
        cancelled = true
        runCatching { socket?.close() }
    }

    fun isCancelled(): Boolean = cancelled
}

class PcDeadline(
    private val expiresAt: Long,
    private val now: () -> Long,
) {
    fun remainingMs(): Long = (expiresAt - now()).coerceAtLeast(0)

    fun expired(): Boolean = remainingMs() == 0L
}

data class PcAuthority(
    val linkGeneration: Long,
    val sessionEpoch: Long?,
)

data class PcClientIdentity(
    val alias: String,
    val caCertificate: String,
    val leafCertificate: String,
)

class PcPairingAttempt internal constructor(
    val alias: String,
    val endpoint: PcEndpoint,
    val pin: String,
    val label: String,
    val code: ByteArray,
    val publicPoint: ByteArray,
    val enrollmentId: String,
    val expiresAtElapsed: Long,
    val authority: PcAuthority,
) {
    fun wipe() {
        code.fill(0)
    }
}

sealed interface PcPairingPoll {
    data object Pending : PcPairingPoll

    data class Confirmed(val issued: PcIssuedCertificate) : PcPairingPoll

    data object Rejected : PcPairingPoll

    data object Expired : PcPairingPoll
}

data class PcIssuedCertificate(
    val caCertificate: String,
    val leafCertificate: String,
    val retrievalPort: Int,
)

sealed interface PcPairingOutcome {
    data class Active(val record: PcLinkRecord) : PcPairingOutcome

    data class PendingCommit(val record: PcLinkRecord) : PcPairingOutcome
}

data class PcForgetOutcome(
    val localRemoved: Boolean,
    val remoteAttempted: Boolean,
    val remoteConfirmed: Boolean,
)

data class PcCandidate(
    val id: String,
    val sizeBytes: Long,
    val receivedAt: Long,
    val linkId: String,
    val expectedVaultId: String,
    val authority: PcAuthority,
)

data class PcCandidateAuthentication(
    val inspection: BackupInspection,
    val retrievalTimeRecorded: Boolean,
)

data class PcFirstImport(
    val imported: ImportedVault,
    val retrievalTimeRecorded: Boolean,
)

interface PcLinkStore {
    fun load(): PcLinkLoad

    fun save(record: PcLinkRecord)

    fun delete(): Boolean
}

interface PcLinkKeys {
    fun ensureSigningKey(alias: String)

    fun hasSigningKey(alias: String): Boolean

    fun hasAnySigningKey(): Boolean

    fun publicPoint(alias: String): ByteArray

    fun deleteSigningKey(alias: String): Boolean

    fun deleteAllSigningKeys(): Boolean

    fun deleteStoreKey(): Boolean
}

interface PcClientCertificateSource {
    fun keyManager(alias: String, caCertificate: String, leafCertificate: String): X509ExtendedKeyManager
}

interface PcDiscovery {
    fun discover(timeoutMs: Long): List<PcDiscoveredPc>
}

interface PcLinkTransport {
    fun enroll(endpoint: PcEndpoint, pin: String, request: PcEnrollRequest): PcEnrollResponse

    fun status(endpoint: PcEndpoint, pin: String, request: PcStatusRequest): PcStatusResponse

    fun activate(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcActivateRequest,
    ): PcActivateResponse

    fun commit(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcCommitRequest,
    ): PcCommitResponse

    fun snapshot(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        linkId: String,
        maxBytes: Long,
        deadline: PcDeadline,
        control: PcTransferControl,
        sink: OutputStream,
    ): Long

    fun revoke(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcRevokeRequest,
    ): PcRevokeResponse
}

class PcCandidateWriter internal constructor(
    val id: String,
    private val file: java.io.File,
    private val stream: OutputStream,
) {
    private var finished = false

    fun output(): OutputStream = stream

    fun finish(size: Long) {
        stream.flush()
        (stream as? java.io.FileOutputStream)?.fd?.sync()
        stream.close()
        finished = true
    }

    fun abort() {
        if (!finished) {
            runCatching { stream.close() }
            finished = true
        }
        runCatching { file.delete() }
    }
}

class PcCandidateStore(
    private val directory: java.io.File,
    private val maxBytes: Long = PC_LINK_MAX_SNAPSHOT_BYTES,
) {
    fun create(): PcCandidateWriter {
        try {
            ensureDirectory()
            val id = PcWire.randomIdentifier()
            val file = java.io.File(directory, "$id.bin")
            val stream = java.io.FileOutputStream(file)
            setPrivate(file)
            return PcCandidateWriter(id, file, stream)
        } catch (error: Exception) {
            throw PcLinkException(PcLinkErrorKind.LinkStorageFailed, error)
        }
    }

    fun read(candidate: PcCandidate): ByteArray {
        val file = fileFor(candidate.id)
        if (!file.isFile) throw PcLinkException(PcLinkErrorKind.SnapshotInvalid)
        if (file.length() > maxBytes) throw PcLinkException(PcLinkErrorKind.SnapshotTooLarge)
        val bytes = try {
            file.readBytes()
        } catch (error: Exception) {
            throw PcLinkException(PcLinkErrorKind.LinkStorageFailed, error)
        }
        if (bytes.size.toLong() > maxBytes) {
            bytes.fill(0)
            throw PcLinkException(PcLinkErrorKind.SnapshotTooLarge)
        }
        return bytes
    }

    fun delete(candidate: PcCandidate) {
        runCatching { fileFor(candidate.id).delete() }
    }

    fun deleteAll() {
        val files = directory.listFiles() ?: return
        files.forEach { runCatching { it.delete() } }
    }

    fun hasCandidates(): Boolean = directory.listFiles()?.isNotEmpty() == true

    private fun fileFor(id: String): java.io.File {
        if (!PcWire.isIdentifier(id)) throw PcLinkException(PcLinkErrorKind.SnapshotInvalid)
        return java.io.File(directory, "$id.bin")
    }

    private fun ensureDirectory() {
        if (!directory.isDirectory) {
            directory.mkdirs()
            setPrivate(directory)
        }
    }

    private fun setPrivate(file: java.io.File) {
        runCatching {
            val path = file.toPath()
            val permissions = if (file.isDirectory) {
                java.nio.file.attribute.PosixFilePermissions.fromString("rwx------")
            } else {
                java.nio.file.attribute.PosixFilePermissions.fromString("rw-------")
            }
            java.nio.file.Files.setPosixFilePermissions(path, permissions)
        }
    }
}

package app.usesesame.android.pclink

import java.io.OutputStream
import java.util.Base64

internal object PcLinkTestData {
    const val PIN = "9f393513565e92a03b73bcc4c89d3be9014ad28c8dc023911089ca8f3e319c32"
    const val CA = "MIIBmTCCAT-gAwIBAgIUWKuOtkkiz_xmgp58XC0u3tnu218wCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOU2VzYW1lIFRlc3QgQ0EwIBcNMjYxMTA0MjMwODIzWhgPMjEyNjEwMTEyMzA4MjNaMBkxFzAVBgNVBAMMDlNlc2FtZSBUZXN0IENBMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEuYbUHnlQHtCERH30j5XXsuKvrkOyKRT1izJPdHqC1TKqOvSwA9kK9zHQpu-DKh4oASHDFa30om0YeYPrV0Ir-aNjMGEwHQYDVR0OBBYEFEmFXSTNmyDbkMXDFJdigQAuBYtfMB8GA1UdIwQYMBaAFEmFXSTNmyDbkMXDFJdigQAuBYtfMA8GA1UdEwEB_wQFMAMBAf8wDgYDVR0PAQH_BAQDAgEGMAoGCCqGSM49BAMCA0gAMEUCIBPd7mfJbbbq88TWSFlyww5MBYioWv9TGNi5ze09xlX3AiEA6PgUSjOqEnzUw72oM_9cgd8fRCN5kYPHSJQF9n0sf6A"
    const val LEAF = "MIIBrjCCAVSgAwIBAgIUYSbWAyF_3ubKA-JV-EPFJy2A1rgwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOU2VzYW1lIFRlc3QgQ0EwIBcNMjYxMTA0MjMwODIzWhgPMjEyNjEwMTEyMzA4MjNaMBwxGjAYBgNVBAMMEVNlc2FtZSBUZXN0IFBob25lMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEmnng51Ap-49zapOe1BdGFytaFhNv1E4Wo_jhBc62VruXIGEFMQ9BV0xWwnIeVHdJXNZtYWtKtUIvGwUEs8YnbaN1MHMwDAYDVR0TAQH_BAIwADAOBgNVHQ8BAf8EBAMCB4AwEwYDVR0lBAwwCgYIKwYBBQUHAwIwHQYDVR0OBBYEFH_qvgEa-gclPMIDWt0B-NF9E1SWMB8GA1UdIwQYMBaAFEmFXSTNmyDbkMXDFJdigQAuBYtfMAoGCCqGSM49BAMCA0gAMEUCIQCyJITlRMKdWYUlDVraAH5_5UD1CQLk_f-BeHcklG6WcQIgHJW3bbMRPvvnshiktK4WrulmIhM2Mhthi73oOyhVQak"
    val POINT: ByteArray = Base64.getUrlDecoder().decode(
        "BJp54OdQKfuPc2qTntQXRhcrWhYTb9ROFqP44QXOtla7lyBhBTEPQVdMVsJyHlR3SVzWbWFrSrVCLxsFBLPGJ20",
    )
}

internal class FakePcLinkKeys(private val point: ByteArray) : PcLinkKeys {
    val aliases = mutableSetOf<String>()
    var invalidated = false

    override fun ensureSigningKey(alias: String) {
        aliases.add(alias)
    }

    override fun hasSigningKey(alias: String): Boolean {
        if (invalidated) throw IllegalStateException("invalidated")
        return alias in aliases
    }

    override fun hasAnySigningKey(): Boolean {
        if (invalidated) throw IllegalStateException("invalidated")
        return aliases.isNotEmpty()
    }

    override fun publicPoint(alias: String): ByteArray = point.copyOf()

    override fun deleteSigningKey(alias: String): Boolean = aliases.remove(alias)

    override fun deleteAllSigningKeys(): Boolean {
        aliases.clear()
        return true
    }

    override fun deleteStoreKey(): Boolean = true
}

internal class ControlledPcLinkStore(
    private val inner: InMemoryPcLinkStore = InMemoryPcLinkStore(),
) : PcLinkStore {
    var onSave: (() -> Unit)? = null
    var onDelete: (() -> Unit)? = null

    override fun load(): PcLinkLoad = inner.load()

    override fun save(record: PcLinkRecord) {
        onSave?.invoke()
        inner.save(record)
    }

    override fun delete(): Boolean {
        onDelete?.invoke()
        return inner.delete()
    }

    fun setLoad(result: PcLinkLoad) = inner.setLoad(result)

    fun saved(): PcLinkRecord? = inner.saved
}

internal class FakePcLinkTransport : PcLinkTransport {
    var statusResponse = PcStatusResponse("pending_confirmation", null, null, null)
    var activateResponse = PcActivateResponse(
        PcWire.randomIdentifier(),
        PcWire.randomIdentifier(),
        "Example vault",
        "pending_commit",
    )
    var activateGate: (() -> Unit)? = null
    var commitGate: (() -> Unit)? = null
    var commitFailures = mutableListOf<PcLinkException>()
    var commitCalls = 0
    var snapshotCalls = 0
    var snapshotBytes = ByteArray(0)
    var snapshotFailure: PcLinkException? = null
    var partialSnapshot: ByteArray? = null
    var snapshotErrors = mutableListOf<PcLinkException>()
    var snapshotHosts = mutableListOf<String>()
    var onSnapshot: (() -> Unit)? = null
    var revokeResponse = PcRevokeResponse("revoked")

    override fun enroll(endpoint: PcEndpoint, pin: String, request: PcEnrollRequest): PcEnrollResponse =
        PcEnrollResponse(request.enrollmentId, "pending_confirmation", 0)

    override fun status(endpoint: PcEndpoint, pin: String, request: PcStatusRequest): PcStatusResponse =
        statusResponse

    override fun activate(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcActivateRequest,
    ): PcActivateResponse {
        activateGate?.invoke()
        return activateResponse
    }

    override fun commit(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcCommitRequest,
    ): PcCommitResponse {
        commitCalls += 1
        commitGate?.invoke()
        commitFailures.removeFirstOrNull()?.let { throw it }
        return PcCommitResponse("active")
    }

    override fun snapshot(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        linkId: String,
        maxBytes: Long,
        deadline: PcDeadline,
        control: PcTransferControl,
        sink: OutputStream,
    ): Long {
        snapshotCalls += 1
        snapshotHosts.add(endpoint.host)
        if (control.isCancelled()) throw PcLinkException(PcLinkErrorKind.Cancelled)
        snapshotErrors.removeFirstOrNull()?.let { throw it }
        snapshotFailure?.let { failure ->
            partialSnapshot?.let { sink.write(it) }
            throw failure
        }
        sink.write(snapshotBytes)
        onSnapshot?.invoke()
        if (control.isCancelled()) throw PcLinkException(PcLinkErrorKind.Cancelled)
        return snapshotBytes.size.toLong()
    }

    override fun revoke(
        endpoint: PcEndpoint,
        pin: String,
        identity: PcClientIdentity,
        request: PcRevokeRequest,
    ): PcRevokeResponse = revokeResponse
}

internal class FakePcDiscovery : PcDiscovery {
    var results = emptyList<PcDiscoveredPc>()
    var failure: Exception? = null

    override fun discover(timeoutMs: Long): List<PcDiscoveredPc> {
        failure?.let { throw it }
        return results
    }
}

package app.usesesame.android.sync

import app.usesesame.android.vault.SyncSessionSource
import app.usesesame.android.vault.VaultSessionHandle
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictChoice
import uniffi.sesame_mobile.SyncConflictDetails
import uniffi.sesame_mobile.SyncConflictResolution
import uniffi.sesame_mobile.SyncConnectionStatus
import uniffi.sesame_mobile.SyncDeviceProtector
import uniffi.sesame_mobile.SyncFailure
import uniffi.sesame_mobile.SyncInspection
import uniffi.sesame_mobile.SyncJoinStatus
import uniffi.sesame_mobile.SyncLinkStatus
import uniffi.sesame_mobile.SyncLocalStatus
import uniffi.sesame_mobile.SyncRestoreResult
import uniffi.sesame_mobile.SyncRunStatus
import uniffi.sesame_mobile.SyncService
import uniffi.sesame_mobile.SyncTakeKeyResult
import uniffi.sesame_mobile.SyncTransport
import uniffi.sesame_mobile.SyncTransportException
import uniffi.sesame_mobile.SyncProtectionException as UniFfiProtectionException
import uniffi.sesame_mobile.SyncHttpRequest as RustHttpRequest
import uniffi.sesame_mobile.SyncHttpResponse as RustHttpResponse

interface SyncGateway {
    fun linkOfficial(code: String, deviceName: String): SyncLinkStatus

    fun inspectCustomServer(input: String): SyncInspection

    fun linkCustomServer(
        input: String,
        code: String,
        confirmedFingerprint: String,
        deviceName: String,
    ): SyncLinkStatus

    fun localStatus(): SyncLocalStatus

    fun connectionStatus(): SyncConnectionStatus

    fun unlink(): Boolean

    fun cancelJoin()

    fun joinWithCode(
        session: VaultSessionHandle,
        code: String,
        deviceName: String,
        masterPassword: ByteArray,
        keepRecoveryKit: ByteArray?,
    ): SyncJoinStatus

    fun syncNow(session: VaultSessionHandle): SyncRunStatus

    fun conflictDetails(session: VaultSessionHandle): SyncConflictDetails

    fun resolveConflict(session: VaultSessionHandle, keep: SyncConflictChoice): SyncConflictResolution

    fun listConflictBackups(session: VaultSessionHandle): List<SyncConflictBackup>

    fun restoreConflictBackup(session: VaultSessionHandle, name: String): SyncRestoreResult

    fun takeNewKey(session: VaultSessionHandle, masterPassword: ByteArray): SyncTakeKeyResult

    fun pendingRecoveryKit(session: VaultSessionHandle): SyncTakeKeyResult?

    fun acknowledgeRecoveryKit(session: VaultSessionHandle)

    fun leave(session: VaultSessionHandle, masterPassword: ByteArray): Boolean
}

class RustSyncGateway(private val createService: () -> SyncService) : SyncGateway {
    private val service: SyncService by lazy { createService() }

    override fun linkOfficial(code: String, deviceName: String): SyncLinkStatus =
        service.linkOfficial(code, deviceName)

    override fun inspectCustomServer(input: String): SyncInspection =
        service.inspectCustomServer(input)

    override fun linkCustomServer(
        input: String,
        code: String,
        confirmedFingerprint: String,
        deviceName: String,
    ): SyncLinkStatus = service.linkCustomServer(input, code, confirmedFingerprint, deviceName)

    override fun localStatus(): SyncLocalStatus = service.localStatus()

    override fun connectionStatus(): SyncConnectionStatus = service.connectionStatus()

    override fun unlink(): Boolean = service.unlink()

    override fun cancelJoin() = service.cancelJoin()

    override fun joinWithCode(
        session: VaultSessionHandle,
        code: String,
        deviceName: String,
        masterPassword: ByteArray,
        keepRecoveryKit: ByteArray?,
    ): SyncJoinStatus =
        service.joinWithCode(session.rustSession(), code, deviceName, masterPassword, keepRecoveryKit)

    override fun syncNow(session: VaultSessionHandle): SyncRunStatus =
        service.syncNow(session.rustSession())

    override fun conflictDetails(session: VaultSessionHandle): SyncConflictDetails =
        service.syncConflictDetails(session.rustSession())

    override fun resolveConflict(
        session: VaultSessionHandle,
        keep: SyncConflictChoice,
    ): SyncConflictResolution = service.syncResolveConflict(session.rustSession(), keep)

    override fun listConflictBackups(session: VaultSessionHandle): List<SyncConflictBackup> =
        service.syncListConflictBackups(session.rustSession())

    override fun restoreConflictBackup(session: VaultSessionHandle, name: String): SyncRestoreResult =
        service.syncRestoreConflictBackup(session.rustSession(), name)

    override fun takeNewKey(
        session: VaultSessionHandle,
        masterPassword: ByteArray,
    ): SyncTakeKeyResult = service.syncTakeNewKey(session.rustSession(), masterPassword)

    override fun pendingRecoveryKit(session: VaultSessionHandle): SyncTakeKeyResult? =
        service.syncPendingRecoveryKit(session.rustSession())

    override fun acknowledgeRecoveryKit(session: VaultSessionHandle) =
        service.syncAcknowledgeRecoveryKit(session.rustSession())

    override fun leave(session: VaultSessionHandle, masterPassword: ByteArray): Boolean =
        service.leave(session.rustSession(), masterPassword)
}

private fun VaultSessionHandle.rustSession() =
    (this as? SyncSessionSource)?.syncSession() ?: throw SyncFailure.IdentityLost()

class UniFfiSyncTransport(private val transport: SyncHttp) : SyncTransport {
    override fun execute(request: RustHttpRequest): RustHttpResponse {
        val mapped = SyncHttpRequest(
            method = request.method,
            url = request.url,
            headers = request.headers.map { SyncHttpHeader(it.name, it.value) },
            body = request.body,
            maxResponseBytes = request.maxResponseBytes,
        )
        val response = try {
            transport.execute(mapped)
        } catch (error: SyncHttpException) {
            throw when (error) {
                is SyncHttpException.InvalidRequest -> SyncTransportException.InvalidRequest()
                is SyncHttpException.InsecureUrl -> SyncTransportException.InvalidRequest()
                is SyncHttpException.Offline -> SyncTransportException.Offline()
                is SyncHttpException.Timeout -> SyncTransportException.Timeout()
                is SyncHttpException.TlsFailure -> SyncTransportException.Tls()
                is SyncHttpException.TooLarge -> SyncTransportException.TooLarge()
                is SyncHttpException.Refused -> SyncTransportException.Refused()
            }
        }
        return RustHttpResponse(
            status = response.status,
            headers = response.headers.mapValues { it.value },
            body = response.body,
        )
    }
}

class UniFfiSyncDeviceProtector(private val protector: DeviceProtector) : SyncDeviceProtector {
    override fun protect(plaintext: ByteArray): ByteArray =
        try {
            protector.protect(plaintext)
        } catch (error: SyncProtectionException) {
            throw error.toUniFfi()
        }

    override fun unprotect(blob: ByteArray): ByteArray =
        try {
            protector.unprotect(blob)
        } catch (error: SyncProtectionException) {
            throw error.toUniFfi()
        }

    override fun ensureAvailable() {
        try {
            protector.ensureAvailable()
        } catch (error: SyncProtectionException) {
            throw error.toUniFfi()
        }
    }

    override fun createKey() {
        try {
            protector.createKey()
        } catch (error: SyncProtectionException) {
            throw error.toUniFfi()
        }
    }

    override fun deleteKey(): Boolean =
        try {
            protector.deleteKey()
        } catch (error: SyncProtectionException) {
            throw error.toUniFfi()
        }
}

private fun SyncProtectionException.toUniFfi(): UniFfiProtectionException = when (this) {
    is SyncProtectionException.KeyInvalidated -> UniFfiProtectionException.KeyInvalidated()
    is SyncProtectionException.Unavailable -> UniFfiProtectionException.Unavailable()
    is SyncProtectionException.Malformed -> UniFfiProtectionException.Malformed()
    is SyncProtectionException.UnsupportedVersion -> UniFfiProtectionException.UnsupportedVersion()
    is SyncProtectionException.Tampered -> UniFfiProtectionException.Tampered()
}

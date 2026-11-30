package app.usesesame.android.sync

import app.usesesame.android.vault.VaultSessionHandle
import uniffi.sesame_mobile.SyncConflictBackup
import uniffi.sesame_mobile.SyncConflictChoice
import uniffi.sesame_mobile.SyncConflictDetails
import uniffi.sesame_mobile.SyncConflictResolution
import uniffi.sesame_mobile.SyncConflictSide
import uniffi.sesame_mobile.SyncConnectionStatus
import uniffi.sesame_mobile.SyncInspection
import uniffi.sesame_mobile.SyncJoinStatus
import uniffi.sesame_mobile.SyncLinkStatus
import uniffi.sesame_mobile.SyncLocalStatus
import uniffi.sesame_mobile.SyncOutcome
import uniffi.sesame_mobile.SyncRestoreResult
import uniffi.sesame_mobile.SyncRunStatus
import uniffi.sesame_mobile.SyncTakeKeyResult

internal const val FINGERPRINT = "9f393513565e92a03b73bcc4c89d3be9014ad28c8dc023911089ca8f3e319c32"

internal fun status(
    outcome: SyncOutcome,
    revision: ULong = 7UL,
    deviceCount: UInt = 2u,
    lastConfirmedAt: ULong? = 1_793_880_000UL,
    peerConfirmedAt: ULong? = 1_793_870_000UL,
    retryAfterSecs: ULong? = null,
) = SyncRunStatus(
    outcome = outcome,
    enrolled = true,
    revision = revision,
    vaultEpoch = 3UL,
    deviceCount = deviceCount,
    lastConfirmedAt = lastConfirmedAt,
    peerConfirmedAt = peerConfirmedAt,
    alarm = null,
    retryAfterSecs = retryAfterSecs,
)

internal class FakeSyncGateway : SyncGateway {
    var local = SyncLocalStatus(enrolled = false, joined = false, identityPresent = false)
    var connection = SyncConnectionStatus(
        connected = false,
        state = "disconnected",
        deviceName = null,
        expiresAt = null,
        serverAddress = null,
        serverName = null,
        serverFingerprint = null,
        syncAvailable = false,
    )
    var linkStatus = SyncLinkStatus(
        deviceName = "Android phone",
        serverAddress = "https://api.usesesame.app",
        serverName = null,
        serverFingerprint = null,
        expiresAt = null,
        syncAvailable = true,
        official = true,
    )
    var inspection = SyncInspection(
        address = "https://sync.example.test",
        name = "Example Sync",
        version = "1.0.0",
        fingerprint = FINGERPRINT,
        fingerprintInLink = false,
        codeInLink = false,
        plainHttp = false,
    )
    var lastKeptKit: ByteArray? = null
    var joinStatus = SyncJoinStatus(entryCount = 4UL, revision = 7UL, recoveryKit = "ABCDE-FGHJK-LMNPQ-RSTUV-WXYZ2")
    var runStatus = status(SyncOutcome.UP_TO_DATE)
    var conflictDetails = SyncConflictDetails(
        thisDevice = SyncConflictSide("This device", 7UL, "2026-11-13T09:30:00Z", 4UL),
        otherDevice = SyncConflictSide("Work desktop", 6UL, "2026-11-13T09:20:00Z", 3UL),
    )
    var resolution = SyncConflictResolution(
        revision = 8UL,
        vaultEpoch = 3UL,
        entryCount = 4UL,
        recoveryCopies = listOf("this-device.sesame", "other-device.sesame"),
        removedOldCopies = 0u,
    )
    var backups = listOf(
        SyncConflictBackup("this-device.sesame", "this-device", 7UL, 4UL, "1793880000", true),
    )
    var restoreResult = SyncRestoreResult(revision = 7UL, entryCount = 4UL)
    var takeKeyResult = SyncTakeKeyResult(recoveryKit = "HJKLM-NPQRS-TUVWX-YZ234-56789", vaultEpoch = 4UL)
    var pendingKit: SyncTakeKeyResult? = null
    var leaveResult = true
    var unlinkResult = true

    var syncGate: (() -> Unit)? = null
    var joinGate: (() -> Unit)? = null
    var failure: Throwable? = null
    var joinFailure: Throwable? = null
    var takeKeyFailure: Throwable? = null
    var leaveFailure: Throwable? = null
    var acknowledgeFailure: Throwable? = null

    var syncCalls = 0
    var joinCalls = 0
    var linkCalls = 0
    var linkCustomCalls = 0
    var inspectCalls = 0
    var conflictCalls = 0
    var resolveCalls = 0
    var backupListCalls = 0
    var restoreCalls = 0
    var takeKeyCalls = 0
    var pendingKitCalls = 0
    var acknowledgeCalls = 0
    var leaveCalls = 0
    var unlinkCalls = 0
    var cancelJoinCalls = 0
    var localStatusCalls = 0

    var lastJoinPassword: ByteArray? = null
    var lastTakeKeyPassword: ByteArray? = null
    var lastLeavePassword: ByteArray? = null
    var lastJoinCode: String? = null
    var lastCustomInput: String? = null
    var lastKeep: SyncConflictChoice? = null
    var lastRestoredName: String? = null

    override fun linkOfficial(code: String, deviceName: String): SyncLinkStatus {
        linkCalls += 1
        failure?.let { throw it }
        return linkStatus
    }

    override fun inspectCustomServer(input: String): SyncInspection {
        inspectCalls += 1
        failure?.let { throw it }
        return inspection
    }

    override fun linkCustomServer(
        input: String,
        code: String,
        confirmedFingerprint: String,
        deviceName: String,
    ): SyncLinkStatus {
        linkCustomCalls += 1
        lastCustomInput = input
        failure?.let { throw it }
        return linkStatus
    }

    override fun localStatus(): SyncLocalStatus {
        localStatusCalls += 1
        return local
    }

    override fun connectionStatus(): SyncConnectionStatus = connection

    override fun unlink(): Boolean {
        unlinkCalls += 1
        failure?.let { throw it }
        return unlinkResult
    }

    override fun cancelJoin() {
        cancelJoinCalls += 1
    }

    override fun joinWithCode(
        session: VaultSessionHandle,
        code: String,
        deviceName: String,
        masterPassword: ByteArray,
        keepRecoveryKit: ByteArray?,
    ): SyncJoinStatus {
        joinCalls += 1
        lastJoinCode = code
        lastJoinPassword = masterPassword.copyOf()
        lastKeptKit = keepRecoveryKit?.copyOf()
        joinGate?.invoke()
        joinFailure?.let { throw it }
        return if (keepRecoveryKit == null) joinStatus else joinStatus.copy(recoveryKit = null)
    }

    override fun syncNow(session: VaultSessionHandle): SyncRunStatus {
        syncCalls += 1
        syncGate?.invoke()
        failure?.let { throw it }
        return runStatus
    }

    override fun conflictDetails(session: VaultSessionHandle): SyncConflictDetails {
        conflictCalls += 1
        failure?.let { throw it }
        return conflictDetails
    }

    override fun resolveConflict(
        session: VaultSessionHandle,
        keep: SyncConflictChoice,
    ): SyncConflictResolution {
        resolveCalls += 1
        lastKeep = keep
        failure?.let { throw it }
        return resolution
    }

    override fun listConflictBackups(session: VaultSessionHandle): List<SyncConflictBackup> {
        backupListCalls += 1
        failure?.let { throw it }
        return backups
    }

    override fun restoreConflictBackup(session: VaultSessionHandle, name: String): SyncRestoreResult {
        restoreCalls += 1
        lastRestoredName = name
        failure?.let { throw it }
        return restoreResult
    }

    override fun takeNewKey(
        session: VaultSessionHandle,
        masterPassword: ByteArray,
    ): SyncTakeKeyResult {
        takeKeyCalls += 1
        lastTakeKeyPassword = masterPassword.copyOf()
        takeKeyFailure?.let { throw it }
        return takeKeyResult
    }

    override fun pendingRecoveryKit(session: VaultSessionHandle): SyncTakeKeyResult? {
        pendingKitCalls += 1
        return pendingKit
    }

    override fun acknowledgeRecoveryKit(session: VaultSessionHandle) {
        acknowledgeCalls += 1
        acknowledgeFailure?.let { throw it }
        pendingKit = null
    }

    override fun leave(session: VaultSessionHandle, masterPassword: ByteArray): Boolean {
        leaveCalls += 1
        lastLeavePassword = masterPassword.copyOf()
        leaveFailure?.let { throw it }
        return leaveResult
    }
}

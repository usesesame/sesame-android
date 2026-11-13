package app.usesesame.android.pclink

import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.ReplaceOutcome
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRepository
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class PcLinkControllerTest {
    private lateinit var engine: FakeVaultEngine
    private lateinit var sessions: SessionHolder
    private lateinit var repository: VaultRepository
    private lateinit var store: ControlledPcLinkStore
    private lateinit var keys: FakePcLinkKeys
    private lateinit var transport: FakePcLinkTransport
    private lateinit var discovery: FakePcDiscovery
    private lateinit var candidates: PcCandidateStore
    private lateinit var authority: PcLinkAuthority
    private lateinit var controller: PcLinkController
    private lateinit var directory: File
    private var now = 1_000L
    private var wall = 1_793_880_000_000L

    private val pin = "9f393513565e92a03b73bcc4c89d3be9014ad28c8dc023911089ca8f3e319c32"
    private val ca = "MIIBmTCCAT-gAwIBAgIUWKuOtkkiz_xmgp58XC0u3tnu218wCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOU2VzYW1lIFRlc3QgQ0EwIBcNMjYxMTA0MjMwODIzWhgPMjEyNjEwMTEyMzA4MjNaMBkxFzAVBgNVBAMMDlNlc2FtZSBUZXN0IENBMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEuYbUHnlQHtCERH30j5XXsuKvrkOyKRT1izJPdHqC1TKqOvSwA9kK9zHQpu-DKh4oASHDFa30om0YeYPrV0Ir-aNjMGEwHQYDVR0OBBYEFEmFXSTNmyDbkMXDFJdigQAuBYtfMB8GA1UdIwQYMBaAFEmFXSTNmyDbkMXDFJdigQAuBYtfMA8GA1UdEwEB_wQFMAMBAf8wDgYDVR0PAQH_BAQDAgEGMAoGCCqGSM49BAMCA0gAMEUCIBPd7mfJbbbq88TWSFlyww5MBYioWv9TGNi5ze09xlX3AiEA6PgUSjOqEnzUw72oM_9cgd8fRCN5kYPHSJQF9n0sf6A"
    private val leaf = "MIIBrjCCAVSgAwIBAgIUYSbWAyF_3ubKA-JV-EPFJy2A1rgwCgYIKoZIzj0EAwIwGTEXMBUGA1UEAwwOU2VzYW1lIFRlc3QgQ0EwIBcNMjYxMTA0MjMwODIzWhgPMjEyNjEwMTEyMzA4MjNaMBwxGjAYBgNVBAMMEVNlc2FtZSBUZXN0IFBob25lMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEmnng51Ap-49zapOe1BdGFytaFhNv1E4Wo_jhBc62VruXIGEFMQ9BV0xWwnIeVHdJXNZtYWtKtUIvGwUEs8YnbaN1MHMwDAYDVR0TAQH_BAIwADAOBgNVHQ8BAf8EBAMCB4AwEwYDVR0lBAwwCgYIKwYBBQUHAwIwHQYDVR0OBBYEFH_qvgEa-gclPMIDWt0B-NF9E1SWMB8GA1UdIwQYMBaAFEmFXSTNmyDbkMXDFJdigQAuBYtfMAoGCCqGSM49BAMCA0gAMEUCIQCyJITlRMKdWYUlDVraAH5_5UD1CQLk_f-BeHcklG6WcQIgHJW3bbMRPvvnshiktK4WrulmIhM2Mhthi73oOyhVQak"
    private val point = Base64.getUrlDecoder().decode(
        "BJp54OdQKfuPc2qTntQXRhcrWhYTb9ROFqP44QXOtla7lyBhBTEPQVdMVsJyHlR3SVzWbWFrSrVCLxsFBLPGJ20",
    )

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("sesame-pc-controller").toFile()
        engine = FakeVaultEngine()
        sessions = SessionHolder(engine, { now }, NoIdleScheduler())
        repository = VaultRepository(File(directory, "vault"), engine)
        store = ControlledPcLinkStore()
        keys = FakePcLinkKeys(point)
        transport = FakePcLinkTransport()
        discovery = FakePcDiscovery()
        candidates = PcCandidateStore(File(directory, "candidates"))
        authority = PcLinkAuthority { sessions.currentEpoch() }
        controller = PcLinkController(
            store = store,
            keys = keys,
            transport = transport,
            discovery = discovery,
            candidates = candidates,
            sessions = sessions,
            repository = repository,
            authority = authority,
            elapsed = { now },
            wallClock = { wall },
        )
    }

    private fun record(
        active: Boolean = true,
        linkId: String = PcWire.randomIdentifier(),
        vaultId: String = PcWire.randomIdentifier(),
    ): PcLinkRecord {
        val alias = PcLinkAliases.SIGNING_PREFIX + PcWire.randomIdentifier()
        keys.aliases.add(alias)
        return PcLinkRecord(
            active = active,
            linkId = linkId,
            vaultId = vaultId,
            vaultName = "Example vault",
            desktopPin = pin,
            caCertificate = ca,
            leafCertificate = leaf,
            signingKeyAlias = alias,
            host = "192.168.1.20",
            retrievalPort = 4433,
            pairingPort = 4434,
            scope = null,
            lastRetrievedAt = null,
        )
    }

    private fun inspection(case: ReplaceCase = ReplaceCase.SameVault, token: String = "fictional-token") = BackupInspection(
        token = token,
        vaultName = "Example vault",
        itemCount = 4,
        loginCount = 2,
        backupRevision = 5UL,
        phoneRevision = 5UL,
        sameVault = case != ReplaceCase.DifferentVault,
        changedOnPhone = case == ReplaceCase.SameVaultChangedOnPhone,
        backupIsOlder = false,
        setupComplete = true,
        case = case,
    )

    private fun unlocked(): FakeSession {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        return engine.sessions.last()
    }

    private fun candidate(record: PcLinkRecord): PcCandidate {
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        return controller.retrieve(record)
    }

    @Test
    fun aMissingRecordWithNoKeyIsNotALink() {
        assertEquals(PcLinkLoad.None, controller.load())
    }

    @Test
    fun aRecordWithoutItsSigningKeyIsAnExplicitBrokenLink() {
        val record = record()
        store.save(record)
        keys.aliases.remove(record.signingKeyAlias)
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.MissingKey), controller.load())
    }

    @Test
    fun anInvalidatedSigningKeyIsAnExplicitBrokenLink() {
        store.save(record())
        keys.invalidated = true
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.InvalidatedKey), controller.load())
    }

    @Test
    fun signingMaterialWithoutARecordIsIncomplete() {
        keys.aliases.add(PcLinkAliases.SIGNING_PREFIX + PcWire.randomIdentifier())
        assertEquals(PcLinkLoad.Broken(PcLinkBrokenReason.MissingRecord), controller.load())
    }

    @Test
    fun pairingActivatesAndCommitsTheLink() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434),
            pin,
            "Android phone",
            "ABCDEFGHJK".toByteArray(),
        )
        assertTrue(keys.hasSigningKey(attempt.alias))
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        val poll = controller.pollPairing(attempt) as PcPairingPoll.Confirmed
        val outcome = controller.completePairing(attempt, poll.issued) as PcPairingOutcome.Active
        assertTrue(outcome.record.active)
        assertEquals(outcome.record, (store.load() as PcLinkLoad.Linked).record)
        assertEquals(1, transport.commitCalls)
    }

    @Test
    fun aLostCommitResponseLeavesAProtectedPendingRecordAndRetryFinishesIt() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434),
            pin,
            "Android phone",
            "ABCDEFGHJK".toByteArray(),
        )
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        transport.commitFailures.add(PcLinkException(PcLinkErrorKind.Unreachable))
        val poll = controller.pollPairing(attempt) as PcPairingPoll.Confirmed
        val outcome = controller.completePairing(attempt, poll.issued) as PcPairingOutcome.PendingCommit
        assertFalse(outcome.record.active)
        assertFalse((store.load() as PcLinkLoad.Linked).record.active)
        val active = controller.retryCommit(outcome.record)
        assertTrue(active.active)
        assertTrue((store.load() as PcLinkLoad.Linked).record.active)
    }

    @Test
    fun aDefinitiveCommitFailureDiscardsThePendingAttempt() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434),
            pin,
            "Android phone",
            "ABCDEFGHJK".toByteArray(),
        )
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        transport.commitFailures.add(PcLinkException(PcLinkErrorKind.PcDenied))
        val poll = controller.pollPairing(attempt) as PcPairingPoll.Confirmed
        assertThrows(PcLinkException::class.java) { controller.completePairing(attempt, poll.issued) }
        assertEquals(PcLinkLoad.None, store.load())
        assertFalse(keys.hasSigningKey(attempt.alias))
    }

    @Test
    fun aCertificateForAnotherKeyIsRejected() {
        val otherPoint = ByteArray(65).also { it[0] = 0x04 }
        assertThrows(PcLinkException::class.java) {
            PcIssuedChainValidator.validate(ca, leaf, otherPoint, wall)
        }
    }

    @Test
    fun cancellingPairingWipesTheCodeAndSigningKey() {
        val code = "ABCDEFGHJK".toByteArray()
        val attempt = controller.startPairing(PcEndpoint("192.168.1.20", 4434), pin, "Android phone", code)
        controller.cancelPairing(attempt)
        assertTrue(code.all { it == 0.toByte() })
        assertFalse(keys.hasSigningKey(attempt.alias))
    }

    @Test
    fun cancellationBeforeTheActivationReplyPreventsThePendingRecord() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434), pin, "Android phone", "ABCDEFGHJK".toByteArray(),
        )
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        val issued = (controller.pollPairing(attempt) as PcPairingPoll.Confirmed).issued
        transport.activateGate = { controller.cancelPairing(attempt) }
        assertThrows(PcLinkException::class.java) { controller.completePairing(attempt, issued) }
        assertEquals(PcLinkLoad.None, store.load())
        assertFalse(keys.hasSigningKey(attempt.alias))
        assertEquals(0, transport.commitCalls)
    }

    @Test
    fun cancellationBeforeTheCommitReplyPreventsTheActiveRecord() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434), pin, "Android phone", "ABCDEFGHJK".toByteArray(),
        )
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        val issued = (controller.pollPairing(attempt) as PcPairingPoll.Confirmed).issued
        transport.commitGate = { controller.cancelPairing(attempt) }
        assertThrows(PcLinkException::class.java) { controller.completePairing(attempt, issued) }
        assertEquals(PcLinkLoad.None, store.load())
        assertFalse(keys.hasSigningKey(attempt.alias))
    }

    @Test
    fun pairingDoesNotCreateAKeyWhenALinkAlreadyExists() {
        store.save(record())
        val before = keys.aliases.toSet()
        assertThrows(PcLinkException::class.java) {
            controller.startPairing(
                PcEndpoint("192.168.1.20", 4434),
                pin,
                "Android phone",
                "ABCDEFGHJK".toByteArray(),
            )
        }
        assertEquals(before, keys.aliases)
    }

    @Test
    fun anInvalidPairingCodeNeverCreatesAKey() {
        assertThrows(PcLinkException::class.java) {
            controller.startPairing(PcEndpoint("192.168.1.20", 4434), pin, "Android phone", "SHORT".toByteArray())
        }
        assertFalse(keys.hasAnySigningKey())
    }

    @Test
    fun aStaleRecordCannotRetrieveForANewerLink() {
        val old = record()
        store.save(old)
        val newer = record()
        store.save(newer)
        assertThrows(PcLinkException::class.java) { controller.retrieve(old) }
        assertEquals(0, transport.snapshotCalls)
        assertEquals(newer, (store.load() as PcLinkLoad.Linked).record)
    }

    @Test
    fun retrievalStagesOnlyPrivateCiphertext() {
        val record = record()
        store.save(record)
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        val candidate = controller.retrieve(record)
        assertEquals("fictional-candidate", candidates.read(candidate).decodeToString())
        assertEquals(record.linkId, candidate.linkId)
        assertEquals(record.vaultId, candidate.expectedVaultId)
        assertEquals(1, transport.snapshotCalls)
    }

    @Test
    fun cancellationDeletesThePartialCandidate() {
        val record = record()
        store.save(record)
        val control = PcTransferControl()
        transport.onSnapshot = { control.cancel() }
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        assertThrows(PcLinkException::class.java) { controller.retrieve(record, control) }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun aTruncatedTransferLeavesNoCandidate() {
        val record = record()
        store.save(record)
        transport.partialSnapshot = byteArrayOf(1, 2, 3)
        transport.snapshotFailure = PcLinkException(PcLinkErrorKind.SnapshotTruncated)
        assertThrows(PcLinkException::class.java) { controller.retrieve(record) }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun anOversizedTransferLeavesNoCandidate() {
        val record = record()
        store.save(record)
        transport.snapshotFailure = PcLinkException(PcLinkErrorKind.SnapshotTooLarge)
        assertThrows(PcLinkException::class.java) { controller.retrieve(record) }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun aLinkForgottenDuringTransferRejectsTheCandidate() {
        val record = record()
        store.save(record)
        transport.onSnapshot = { authority.invalidate() }
        assertThrows(PcLinkException::class.java) { controller.retrieve(record) }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun aChangedAddressIsRecoveredOnlyWithTheSamePin() {
        val record = record()
        store.save(record)
        transport.snapshotErrors.add(PcLinkException(PcLinkErrorKind.Unreachable))
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        discovery.results = listOf(
            PcDiscoveredPc(
                serviceName = "Sesame PC",
                endpoint = PcEndpoint("192.168.1.77", 4433),
                pairingPort = null,
                desktopPin = pin,
            ),
        )
        val candidate = controller.retrieve(record)
        assertNotNull(candidate)
        assertEquals(listOf("192.168.1.20", "192.168.1.77"), transport.snapshotHosts)
        assertEquals("192.168.1.77", (store.load() as PcLinkLoad.Linked).record.host)
    }

    @Test
    fun aDiscoveryResultWithAnotherPinIsNotUsed() {
        val record = record()
        store.save(record)
        transport.snapshotErrors.add(PcLinkException(PcLinkErrorKind.Unreachable))
        discovery.results = listOf(
            PcDiscoveredPc(
                serviceName = "Other PC",
                endpoint = PcEndpoint("192.168.1.77", 4433),
                pairingPort = null,
                desktopPin = "b".repeat(64),
            ),
        )
        assertThrows(PcLinkException::class.java) { controller.retrieve(record) }
        assertEquals(listOf("192.168.1.20"), transport.snapshotHosts)
    }

    @Test
    fun authenticatedInspectionUsesTheExpectedVaultAndRecordsTheTime() {
        val record = record()
        store.save(record)
        val session = unlocked()
        session.backupInspection = inspection()
        val candidate = candidate(record)
        val password = engine.correctPassword.copyOf()
        val authentication = controller.inspectCandidate(record, candidate, password, candidate.authority)
        assertEquals(record.vaultId, session.inspectPcBackupCalls.last().third)
        assertTrue(authentication.retrievalTimeRecorded)
        assertEquals(wall, (store.load() as PcLinkLoad.Linked).record.lastRetrievedAt)
        assertTrue(password.all { it == 0.toByte() })
    }

    @Test
    fun aWrongVaultBindingDeletesTheCandidate() {
        val record = record()
        store.save(record)
        val session = unlocked()
        session.pcMismatch = true
        val candidate = candidate(record)
        assertThrows(VaultException::class.java) {
            controller.inspectCandidate(record, candidate, engine.correctPassword.copyOf(), candidate.authority)
        }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun aWrongPasswordKeepsTheCandidateForAnotherAttempt() {
        val record = record()
        store.save(record)
        val session = unlocked()
        session.inspectFailure = VaultException(VaultErrorKind.BackupWrongSecret)
        val candidate = candidate(record)
        assertThrows(VaultException::class.java) {
            controller.inspectCandidate(record, candidate, engine.correctPassword.copyOf(), candidate.authority)
        }
        assertTrue(candidates.hasCandidates())
    }

    @Test
    fun lockingAfterInspectionPreventsReplacement() {
        val record = record()
        store.save(record)
        val session = unlocked()
        session.backupInspection = inspection()
        val candidate = candidate(record)
        val authentication = controller.inspectCandidate(
            record,
            candidate,
            engine.correctPassword.copyOf(),
            candidate.authority,
        )
        sessions.lock()
        assertThrows(VaultException::class.java) {
            controller.replaceCandidate(candidate, authentication.inspection, candidate.authority)
        }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun replacementWinsIfItStartedBeforeUnlink() {
        val record = record()
        store.save(record)
        val session = unlocked()
        session.backupInspection = inspection()
        val candidate = candidate(record)
        val authentication = controller.inspectCandidate(
            record,
            candidate,
            engine.correctPassword.copyOf(),
            candidate.authority,
        )
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        session.replaceGate = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val replacing = executor.submit<ReplaceOutcome> {
                controller.replaceCandidate(candidate, authentication.inspection, candidate.authority)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val forgetting = executor.submit<PcForgetOutcome> { controller.forget(record, remote = false) }
            release.countDown()
            assertNotNull(replacing.get(5, TimeUnit.SECONDS))
            assertTrue(forgetting.get(5, TimeUnit.SECONDS).localRemoved)
            assertEquals(PcLinkLoad.None, controller.load())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun unlinkBeforeReplacementPreventsTheMutation() {
        val record = record()
        store.save(record)
        val session = unlocked()
        session.backupInspection = inspection()
        val candidate = candidate(record)
        val authentication = controller.inspectCandidate(
            record,
            candidate,
            engine.correctPassword.copyOf(),
            candidate.authority,
        )
        controller.forget(record, remote = false)
        assertThrows(PcLinkException::class.java) {
            controller.replaceCandidate(candidate, authentication.inspection, candidate.authority)
        }
        assertTrue(session.replaceCalls.isEmpty())
    }

    @Test
    fun unlockingAVaultAfterStagingInvalidatesTheCandidate() {
        val record = record()
        store.save(record)
        val candidate = candidate(record)
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        assertThrows(VaultException::class.java) {
            controller.importFirst(record, candidate, engine.correctPassword.copyOf(), candidate.authority)
        }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun aLateRetryCommitCannotRecreateAForgottenLink() {
        val record = record(active = false)
        store.save(record)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        transport.commitGate = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val retrying = executor.submit<PcLinkRecord> { controller.retryCommit(record) }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val forgetting = executor.submit<PcForgetOutcome> { controller.forget(record, remote = false) }
            assertTrue(forgetting.get(5, TimeUnit.SECONDS).localRemoved)
            release.countDown()
            val failure = assertThrows(java.util.concurrent.ExecutionException::class.java) {
                retrying.get(5, TimeUnit.SECONDS)
            }
            assertTrue(failure.cause is PcLinkException)
            assertEquals(PcLinkLoad.None, store.load())
            assertFalse(keys.hasSigningKey(record.signingKeyAlias))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun aLateCommitCannotSaveActiveAfterForget() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434),
            pin,
            "Android phone",
            "ABCDEFGHJK".toByteArray(),
        )
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        val confirmed = controller.pollPairing(attempt) as PcPairingPoll.Confirmed
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        transport.commitGate = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val executor = Executors.newFixedThreadPool(1)
        try {
            val completing = executor.submit<PcPairingOutcome> {
                controller.completePairing(attempt, confirmed.issued)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val pending = (store.load() as PcLinkLoad.Linked).record
            assertFalse(pending.active)
            assertTrue(controller.forget(pending, remote = false).localRemoved)
            release.countDown()
            assertThrows(java.util.concurrent.ExecutionException::class.java) {
                completing.get(5, TimeUnit.SECONDS)
            }
            assertEquals(PcLinkLoad.None, store.load())
            assertFalse(keys.hasSigningKey(attempt.alias))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun aFailedLateCommitCannotReturnAPendingLinkAfterForget() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434),
            pin,
            "Android phone",
            "ABCDEFGHJK".toByteArray(),
        )
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        val confirmed = controller.pollPairing(attempt) as PcPairingPoll.Confirmed
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        transport.commitGate = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val executor = Executors.newFixedThreadPool(1)
        try {
            val completing = executor.submit<PcPairingOutcome> {
                controller.completePairing(attempt, confirmed.issued)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val pending = (store.load() as PcLinkLoad.Linked).record
            assertTrue(controller.forget(pending, remote = false).localRemoved)
            transport.commitFailures.add(PcLinkException(PcLinkErrorKind.PcUnavailable))
            release.countDown()
            assertThrows(java.util.concurrent.ExecutionException::class.java) {
                completing.get(5, TimeUnit.SECONDS)
            }
            assertEquals(PcLinkLoad.None, store.load())
            assertFalse(keys.hasSigningKey(attempt.alias))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun aLateActivateCannotSavePendingAfterNoSessionLock() {
        val attempt = controller.startPairing(
            PcEndpoint("192.168.1.20", 4434),
            pin,
            "Android phone",
            "ABCDEFGHJK".toByteArray(),
        )
        transport.statusResponse = PcStatusResponse("confirmed", leaf, ca, 4433)
        val confirmed = controller.pollPairing(attempt) as PcPairingPoll.Confirmed
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        transport.activateGate = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val executor = Executors.newFixedThreadPool(1)
        try {
            val completing = executor.submit<PcPairingOutcome> {
                controller.completePairing(attempt, confirmed.issued)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            sessions.lock()
            release.countDown()
            assertThrows(java.util.concurrent.ExecutionException::class.java) {
                completing.get(5, TimeUnit.SECONDS)
            }
            assertEquals(PcLinkLoad.None, store.load())
            assertFalse(keys.hasSigningKey(attempt.alias))
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun endpointSaveAndForgetSerializeWithoutResurrection() {
        val record = record()
        store.save(record)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        store.onSave = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val updating = executor.submit<PcLinkRecord> {
                controller.updateEndpoint(record, PcEndpoint("192.168.1.77", 4433))
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val forgetting = executor.submit<PcForgetOutcome> { controller.forget(record, remote = false) }
            release.countDown()
            assertEquals("192.168.1.77", updating.get(5, TimeUnit.SECONDS).host)
            assertTrue(forgetting.get(5, TimeUnit.SECONDS).localRemoved)
            assertEquals(PcLinkLoad.None, store.load())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun aStaleEndpointUpdateCannotRecreateAForgottenLink() {
        val record = record()
        store.save(record)
        assertTrue(controller.forget(record, remote = false).localRemoved)
        assertThrows(PcLinkException::class.java) {
            controller.updateEndpoint(record, PcEndpoint("192.168.1.77", 4433))
        }
        assertEquals(PcLinkLoad.None, store.load())
    }

    @Test
    fun aNoSessionLockBeforeFirstImportWinsAndWipesThePassword() {
        val record = record()
        store.save(record)
        val candidate = candidate(record)
        sessions.lock()
        val password = engine.correctPassword.copyOf()
        assertThrows(VaultException::class.java) {
            controller.importFirst(record, candidate, password, candidate.authority)
        }
        assertTrue(password.all { it == 0.toByte() })
        assertTrue(engine.pcImports.isEmpty())
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun aFirstImportThatStartedBeforeLockCompletesWithoutDeadlock() {
        val record = record()
        store.save(record)
        val candidate = candidate(record)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        engine.pcImportGate = {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
        }
        val executor = Executors.newFixedThreadPool(2)
        try {
            val importing = executor.submit<PcFirstImport> {
                controller.importFirst(record, candidate, engine.correctPassword.copyOf(), candidate.authority)
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val locking = executor.submit<Unit> { sessions.lock() }
            release.countDown()
            val result = importing.get(5, TimeUnit.SECONDS)
            assertEquals(record.vaultId, engine.pcImports.single().expectedVaultId)
            assertTrue(result.imported.vaultName.isNotEmpty())
            locking.get(5, TimeUnit.SECONDS)
            assertFalse(sessions.isUnlocked())
            assertFalse(candidates.hasCandidates())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun firstImportRefusesAnExistingDestination() {
        val record = record()
        store.save(record)
        val candidate = candidate(record)
        File(repository.vaultPath).also {
            it.parentFile?.mkdirs()
            it.writeText("existing")
        }
        val password = engine.correctPassword.copyOf()
        assertThrows(VaultException::class.java) {
            controller.importFirst(record, candidate, password, candidate.authority)
        }
        assertTrue(password.all { it == 0.toByte() })
        assertTrue(candidates.hasCandidates())
    }

    @Test
    fun firstImportUsesTheExpectedVaultAndDeletesTheCandidate() {
        val record = record()
        store.save(record)
        val candidate = candidate(record)
        val result = controller.importFirst(
            record,
            candidate,
            engine.correctPassword.copyOf(),
            candidate.authority,
        )
        assertEquals(record.vaultId, engine.pcImports.last().expectedVaultId)
        assertTrue(result.retrievalTimeRecorded)
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun firstImportWithAnotherVaultDeletesTheCandidate() {
        val record = record()
        store.save(record)
        val candidate = candidate(record).copy(expectedVaultId = PcWire.randomIdentifier())
        assertThrows(PcLinkException::class.java) {
            controller.importFirst(record, candidate, engine.correctPassword.copyOf(), candidate.authority)
        }
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun forgetVaultLeavesALinkForAnotherVaultAndRemovesItsOwnLink() {
        val record = record(vaultId = "fictional-vault-a")
        store.save(record)
        assertFalse(controller.forgetVault("fictional-vault-b"))
        assertEquals(PcLinkLoad.Linked(record), controller.load())
        assertTrue(controller.forgetVault("fictional-vault-a"))
        assertEquals(PcLinkLoad.None, controller.load())
        assertFalse(record.signingKeyAlias in keys.aliases)
    }

    @Test
    fun forgetVaultRemovesItsBrokenLinkRecord() {
        val record = record(vaultId = "fictional-vault-a")
        store.save(record)
        keys.aliases.remove(record.signingKeyAlias)
        assertTrue(controller.forgetVault("fictional-vault-a"))
        assertEquals(PcLinkLoad.None, controller.load())
    }

    @Test
    fun forgetRemovesTheFileKeysAndCandidateAndReportsRemoteAttempt() {
        val record = record()
        store.save(record)
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        controller.retrieve(record)
        val outcome = controller.forget(record, remote = true)
        assertTrue(outcome.remoteAttempted)
        assertTrue(outcome.remoteConfirmed)
        assertTrue(outcome.localRemoved)
        assertEquals(PcLinkLoad.None, controller.load())
        assertFalse(candidates.hasCandidates())
    }
}

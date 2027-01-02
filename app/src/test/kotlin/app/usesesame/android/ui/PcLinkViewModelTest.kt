package app.usesesame.android.ui

import app.usesesame.android.pclink.FakePcDiscovery
import app.usesesame.android.pclink.FakePcLinkKeys
import app.usesesame.android.pclink.FakePcLinkTransport
import app.usesesame.android.pclink.InMemoryPcLinkStore
import app.usesesame.android.pclink.PcCandidateStore
import app.usesesame.android.pclink.PcLinkAliases
import app.usesesame.android.pclink.PcLinkAuthority
import app.usesesame.android.pclink.PcLinkBrokenReason
import app.usesesame.android.pclink.PcLinkController
import app.usesesame.android.pclink.PcLinkLoad
import app.usesesame.android.pclink.PcLinkRecord
import app.usesesame.android.pclink.PcLinkTestData
import app.usesesame.android.pclink.PcWire
import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ReplaceCase
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.VaultRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class PcLinkViewModelTest {
    private lateinit var engine: FakeVaultEngine
    private lateinit var sessions: SessionHolder
    private lateinit var repository: VaultRepository
    private lateinit var store: InMemoryPcLinkStore
    private lateinit var keys: FakePcLinkKeys
    private lateinit var transport: FakePcLinkTransport
    private lateinit var candidates: PcCandidateStore
    private lateinit var controller: PcLinkController
    private lateinit var scheduler: ManualScheduler
    private lateinit var model: PcLinkViewModel
    private lateinit var directory: File

    @Before
    fun setUp() {
        directory = Files.createTempDirectory("sesame-pc-viewmodel").toFile()
        engine = FakeVaultEngine()
        sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
        repository = VaultRepository(File(directory, "vault"), engine)
        keys = FakePcLinkKeys(PcLinkTestData.POINT)
        transport = FakePcLinkTransport()
        candidates = PcCandidateStore(File(directory, "candidates"))
        scheduler = ManualScheduler()
        useStore(InMemoryPcLinkStore())
    }

    private fun useStore(used: InMemoryPcLinkStore) {
        store = used
        controller = PcLinkController(
            store = store,
            keys = keys,
            transport = transport,
            discovery = FakePcDiscovery(),
            candidates = candidates,
            sessions = sessions,
            repository = repository,
            authority = PcLinkAuthority { sessions.currentEpoch() },
            elapsed = { 1_000L },
            wallClock = { 1_793_880_000_000L },
        )
        model = PcLinkViewModel(controller, sessions, repository, scheduler)
    }

    private fun record(): PcLinkRecord {
        val alias = PcLinkAliases.SIGNING_PREFIX + PcWire.randomIdentifier()
        keys.aliases.add(alias)
        return PcLinkRecord(
            active = true,
            linkId = PcWire.randomIdentifier(),
            vaultId = PcWire.randomIdentifier(),
            vaultName = "Example vault",
            desktopPin = PcLinkTestData.PIN,
            caCertificate = PcLinkTestData.CA,
            leafCertificate = PcLinkTestData.LEAF,
            signingKeyAlias = alias,
            host = "192.168.1.20",
            retrievalPort = 4433,
            pairingPort = 4434,
            scope = null,
            lastRetrievedAt = null,
        )
    }

    private fun inspection() = BackupInspection(
        token = "fictional-token",
        vaultName = "Example vault",
        itemCount = 4,
        loginCount = 2,
        backupRevision = 5UL,
        phoneRevision = 5UL,
        sameVault = true,
        changedOnPhone = false,
        backupIsOlder = false,
        setupComplete = true,
        case = ReplaceCase.SameVault,
    )

    private fun openWith(record: PcLinkRecord) {
        store.save(record)
        model.open()
        scheduler.settle()
        assertEquals(PcLinkLoad.Linked(record), model.link)
    }

    @Test
    fun openingWithNoLinkShowsTheNotLinkedSummary() {
        model.open()
        scheduler.settle()
        assertEquals(PcLinkLoad.None, model.link)
        assertEquals(PcLinkStage.Overview, model.stage)
        assertEquals(PcLinkCopy.NOT_LINKED, model.summary)
    }

    @Test
    fun anOrdinaryBuildHidesPcLinkWithoutASavedLink() {
        assertFalse(model.pairingOffered)
        assertFalse(model.reachable)
        model.open()
        scheduler.settle()
        assertFalse(model.reachable)
    }

    @Test
    fun aSavedLinkCanStillBeForgottenAndThenPcLinkIsHidden() {
        listOf(record(), record().copy(active = false)).forEach { saved ->
            store.save(saved)
            model.reload()
            scheduler.settle()
            assertTrue(model.reachable)
            assertFalse(model.pairingOffered)
            model.forget(remote = false)
            scheduler.settle()
            assertFalse(model.reachable)
            assertEquals(PcLinkLoad.None, store.load())
            assertFalse(keys.aliases.contains(saved.signingKeyAlias))
        }
    }

    @Test
    fun aBrokenLinkCanStillBeForgotten() {
        useStore(InMemoryPcLinkStore(PcLinkLoad.Broken(PcLinkBrokenReason.Tampered)))
        model.open()
        scheduler.settle()
        assertTrue(model.reachable)
        model.forgetBroken()
        scheduler.settle()
        assertFalse(model.reachable)
    }

    @Test
    fun aDroppedLoadIsRestartedWhenSettingsIsShown() {
        model.open()
        assertNull(model.summary)
        scheduler.deferMain = true
        scheduler.runBackground()
        model.leave()
        scheduler.runMain()
        assertNull(model.summary)

        scheduler.deferMain = false
        model.open()
        scheduler.settle()
        assertEquals(PcLinkCopy.NOT_LINKED, model.summary)
    }

    @Test
    fun firstSetupStagesTheCandidateThenImportsOnlyAfterAuthentication() {
        val record = record()
        openWith(record)
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        model.getLatest()
        scheduler.settle()
        val candidateStage = model.stage as PcLinkStage.CandidatePassword
        assertTrue(candidateStage.firstImport)
        assertTrue(candidates.hasCandidates())
        assertEquals(0, engine.pcImports.size)

        model.checkCandidate(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(PcLinkStage.Overview, model.stage)
        assertTrue(model.firstImportComplete)
        assertEquals(1, engine.pcImports.size)
        assertEquals(record.vaultId, engine.pcImports.last().expectedVaultId)
        assertTrue(sessions.isUnlocked())
        assertFalse(candidates.hasCandidates())
        assertTrue(model.consumeFirstImportComplete())
        assertFalse(model.firstImportComplete)
    }

    @Test
    fun refreshShowsReviewAndReplacementLocksTheVault() {
        val record = record()
        openWith(record)
        File(repository.vaultPath).also {
            it.parentFile?.mkdirs()
            it.writeText("fictional")
        }
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        val session = engine.sessions.last()
        session.backupInspection = inspection()
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        model.getLatest()
        scheduler.settle()
        assertFalse((model.stage as PcLinkStage.CandidatePassword).firstImport)

        model.checkCandidate(engine.correctPassword.copyOf())
        scheduler.settle()
        val review = model.stage as PcLinkStage.Review
        assertEquals(record.vaultName, review.inspection.vaultName)

        model.replaceCandidate()
        scheduler.settle()
        assertEquals(PcLinkStage.Overview, model.stage)
        assertEquals(1, session.replaceCalls.size)
        assertFalse(sessions.isUnlocked())
        assertFalse(candidates.hasCandidates())
    }

    @Test
    fun aWrongVaultBindingRemovesTheCandidateAndShowsAnExplicitError() {
        val record = record()
        openWith(record)
        engine.pcImportFailure = VaultException(VaultErrorKind.PcVaultMismatch)
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        model.getLatest()
        scheduler.settle()
        model.checkCandidate(engine.correctPassword.copyOf())
        scheduler.settle()
        assertEquals(PcLinkStage.Overview, model.stage)
        assertTrue(model.error!!.contains("different vault"))
        assertFalse(candidates.hasCandidates())
        assertFalse(model.firstImportComplete)
    }

    @Test
    fun lockingWhileACandidateIsStagedRemovesIt() {
        val record = record()
        openWith(record)
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        transport.snapshotBytes = "fictional-candidate".toByteArray()
        model.getLatest()
        scheduler.settle()
        assertTrue(model.stage is PcLinkStage.CandidatePassword)
        sessions.lock()
        scheduler.settle()
        assertEquals(PcLinkStage.Overview, model.stage)
        assertFalse(candidates.hasCandidates())
    }
}

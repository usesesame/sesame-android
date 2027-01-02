package app.usesesame.android.ui

import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.FidelityCounts
import app.usesesame.android.vault.ImportAccounting
import app.usesesame.android.vault.ImportFidelity
import app.usesesame.android.vault.ImportPreview
import app.usesesame.android.vault.ImportResult
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import app.usesesame.android.vault.readExport
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import kotlin.concurrent.thread

class ImportViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
    private lateinit var model: ImportViewModel

    private val exportText = "name,login_username,login_password\nExample shop,ada,fictional-shop-pass\n"

    private val zero = FidelityCounts(0, 0, 0, 0, 0)
    private val preview = ImportPreview(
        token = "fictional-token",
        totalEntries = 1,
        alreadySaved = 0,
        duplicateEntries = 0,
        missingUrls = 1,
        invalidUrls = 0,
        noTotp = 1,
        invalidTotp = 0,
        preservedLegacyFields = 0,
        secureNotes = 0,
        cards = 0,
        identities = 0,
        sshKeys = 0,
        documents = 0,
        documentsAlreadySaved = 0,
        partsNotImported = 0,
        referencesNotFollowed = 0,
        codesKeptHidden = 0,
        passkeysNotImported = 0,
        intentionallyOmittedItems = 0,
        accounting = ImportAccounting(1, 1, 0, 0, 0, emptyList()),
        fidelity = ImportFidelity(zero, zero, zero, zero, zero, zero, zero),
    )
    private val result = ImportResult(1, 0, 0, 0, 0, 0, 0)

    @Before
    fun setUp() {
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        session().importPreview = preview
        session().importResult = result
        model = ImportViewModel(sessions, scheduler)
    }

    private fun session(): FakeSession = engine.sessions.single()

    private fun opened(): ImportViewModel {
        model.open()
        scheduler.settle()
        return model
    }

    private fun picked(bytes: ByteArray = exportText.toByteArray(), name: String = "export.csv") =
        PickedExport(name = { name }, read = { _ -> bytes })

    private fun reviewing(bytes: ByteArray = exportText.toByteArray()): ImportStage.Review {
        opened().selectFormat("bitwarden-csv")
        model.chooseFile(picked(bytes))
        scheduler.settle()
        return model.stage as ImportStage.Review
    }

    @Test
    fun openingListsTheFormatsOffTheCallingThreadAndKeepsBitwardenJsonSelected() {
        model.open()
        assertTrue(model.formats.isEmpty())
        scheduler.settle()
        assertEquals(listOf("bitwarden-json", "bitwarden-csv", "aegis-json", "keepass-kdbx"), model.formats.map { it.id })
        assertEquals("bitwarden-json", model.selectedId)
        assertEquals(false, model.authenticator)
    }

    @Test
    fun onlyAListedFormatCanBeSelected() {
        opened().selectFormat("aegis-json")
        assertEquals("aegis-json", model.selectedId)
        assertTrue(model.authenticator)
        model.selectFormat("not-a-format")
        assertEquals("aegis-json", model.selectedId)
    }

    @Test
    fun choosingAFileReadsAndPreviewsItInTheBackgroundAndWipesTheBytes() {
        val bytes = exportText.toByteArray()
        opened().selectFormat("bitwarden-csv")
        model.chooseFile(picked(bytes))
        assertSame(ImportStage.Reading, model.stage)
        assertTrue(session().previewCalls.isEmpty())
        scheduler.settle()
        val review = model.stage as ImportStage.Review
        assertEquals(preview, review.preview)
        assertEquals("export.csv", review.fileName)
        assertEquals("bitwarden-csv", session().previewCalls.single().first)
        assertArrayEquals(exportText.toByteArray(), session().previewContentCopies.single())
        assertTrue(bytes.all { it == 0.toByte() })
        assertNull(model.error)
    }

    private fun openingDatabase(reads: MutableList<ByteArray> = mutableListOf()): ImportStage.Password {
        opened().selectFormat("keepass-kdbx")
        model.chooseFile(
            PickedExport(name = { "home.kdbx" }, read = { _ -> "fictional database".toByteArray().also(reads::add) }),
        )
        scheduler.settle()
        return model.stage as ImportStage.Password
    }

    @Test
    fun aDatabaseAsksForItsPasswordAndWipesItAndTheFile() {
        val reads = mutableListOf<ByteArray>()
        assertEquals("home.kdbx", openingDatabase(reads).fileName)
        assertTrue(session().previewCalls.isEmpty())
        model.openDatabase(session().databasePassword.toByteArray())
        assertTrue((model.stage as ImportStage.Password).checking)
        scheduler.settle()
        assertEquals("home.kdbx", (model.stage as ImportStage.Review).fileName)
        assertTrue((reads + session().keepassPasswords).all { bytes -> bytes.all { it == 0.toByte() } })
    }

    @Test
    fun aWrongDatabasePasswordCanBeTypedAgain() {
        openingDatabase()
        model.openDatabase("a wrong guess".toByteArray())
        scheduler.settle()
        assertFalse((model.stage as ImportStage.Password).checking)
        assertEquals(Copy.errorMessage(VaultErrorKind.KeepassWrongPassword), model.error)
        assertTrue(session().keepassPasswords.single().all { it == 0.toByte() })
        model.openDatabase(session().databasePassword.toByteArray())
        assertNull(model.error)
        scheduler.settle()
        assertTrue(model.stage is ImportStage.Review)
    }

    @Test
    fun aDatabaseSesameCannotReadSaysWhatToChange() {
        openingDatabase()
        session().previewFailure = VaultException(VaultErrorKind.KeepassRefused, explanation = "Choose KDBX 4.")
        model.openDatabase(session().databasePassword.toByteArray())
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals("Choose KDBX 4.", model.error)
    }

    private fun openingSlowly(during: () -> Unit): ByteArray {
        var whileReading = {}
        opened().selectFormat("keepass-kdbx")
        model.chooseFile(
            PickedExport(name = { "home.kdbx" }, read = { _ -> whileReading(); "fictional database".toByteArray() }),
        )
        scheduler.settle()
        whileReading = during
        return session().databasePassword.toByteArray().also(model::openDatabase)
    }

    private fun assertWiped(password: ByteArray) = assertTrue(password.all { it == 0.toByte() })

    @Test
    fun anEmptyDatabasePasswordIsAskedForAgain() {
        openingDatabase()
        model.openDatabase(ByteArray(0))
        assertEquals(ImportCopy.DATABASE_PASSWORD_MISSING, model.error)
        assertFalse((model.stage as ImportStage.Password).checking)
    }

    @Test
    fun goingBackDuringASlowReadWipesThePasswordAndOpensNothing() {
        var stopped = { false }
        opened().selectFormat("keepass-kdbx")
        model.chooseFile(
            PickedExport(name = { "home.kdbx" }, read = { stop -> stopped = stop; "fictional database".toByteArray() }),
        )
        scheduler.settle()
        val password = session().databasePassword.toByteArray()
        model.openDatabase(password)
        session().previewGate = { throw AssertionError("The database was opened after going back.") }
        assertTrue(model.leave())
        assertWiped(password)
        scheduler.settle()
        assertTrue(stopped())
        assertSame(ImportStage.Choose, model.stage)
        assertNull(model.error)
    }

    @Test
    fun goingBackWhileTheFileIsStillComingInOpensNothing() {
        lateinit var password: ByteArray
        password = openingSlowly {
            model.leave()
            assertWiped(password)
        }
        scheduler.settle()
        assertTrue(session().previewCalls.isEmpty())
        assertSame(ImportStage.Choose, model.stage)
    }

    @Test
    fun lockingWipesTheDatabasePasswordAtOnce() {
        val password = openingSlowly { }
        sessions.lock()
        assertWiped(password)
        assertSame(ImportStage.Choose, model.stage)
        scheduler.settle()
        assertTrue(session().previewCalls.isEmpty())
    }

    private fun lockAndUnlock() {
        sessions.lock()
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        engine.sessions.last().importPreview = preview
    }

    private fun assertTheNewSessionSawNothing() {
        scheduler.settle()
        assertEquals(2, engine.sessions.size)
        assertTrue(engine.sessions.last().previewCalls.isEmpty())
        assertTrue(engine.sessions.last().commitImportCalls.isEmpty())
        assertSame(ImportStage.Choose, model.stage)
    }

    @Test
    fun anImportNeverReachesTheNextSession() {
        openingSlowly {
            scheduler.deferMain = true
            lockAndUnlock()
        }
        assertTheNewSessionSawNothing()
    }

    @Test
    fun aDatabaseChosenBeforeALockIsNotOpenedAfterIt() {
        openingDatabase()
        scheduler.deferMain = true
        lockAndUnlock()
        model.openDatabase(engine.sessions.last().databasePassword.toByteArray())
        scheduler.runBackground()
        assertTheNewSessionSawNothing()
    }

    @Test
    fun aReviewFromBeforeALockAddsNothingAfterIt() {
        reviewing()
        scheduler.deferMain = true
        lockAndUnlock()
        model.confirm()
        scheduler.runBackground()
        assertTheNewSessionSawNothing()
    }

    @Test
    fun theRestOfSesameDoesNotWaitForADatabaseToOpen() {
        openingSlowly { }
        var unlocked = false
        session().previewGate = {
            val other = thread { unlocked = sessions.isUnlocked() }
            other.join(5_000)
            assertFalse(other.isAlive)
        }
        scheduler.settle()
        assertTrue(unlocked)
        assertTrue(model.stage is ImportStage.Review)
    }

    @Test
    fun closingSesameWhileADatabaseOpensLeavesNothingWaiting() {
        val password = openingSlowly { }
        session().previewGate = model::release
        scheduler.settle()
        assertWiped(password)
        assertNull(session().pendingImportToken)
    }

    @Test
    fun leavingTheAppDropsAWaitingImportAndSaysSo() {
        openingDatabase()
        model.onLeft()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals(ImportCopy.LEFT, model.error)

        val password = openingSlowly { }
        model.onLeft()
        assertWiped(password)
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)

        reviewing()
        model.onLeft()
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertNull(session().pendingImportToken)
    }

    @Test
    fun choosingAFileOrAddingLoginsGoesOnOutsideTheApp() {
        opened().onLeft()
        assertNull(model.error)
        reviewing()
        model.confirm()
        model.onLeft()
        scheduler.settle()
        model.onLeft()
        assertTrue(model.stage is ImportStage.Done)
        assertNull(model.error)
    }

    private fun told(preview: ImportPreview) =
        ImportCopy.notes(preview, "keepass-kdbx", authenticator = false).map { "${it.title}. ${it.body}" }

    @Test
    fun theReviewOfADatabaseSaysHowMuchStaysBehind() {
        val several = told(preview.copy(partsNotImported = 3, referencesNotFollowed = 2, codesKeptHidden = 4))
        listOf(
            "3 attached files or fields are left out. Save them from KeePassXC separately.",
            "2 fields point to another login. Copy their values from KeePassXC.",
            "4 secrets for 2FA make no code here. They're kept as hidden fields.",
        ).forEach { assertTrue("$it in $several", it in several) }
        val one = told(preview.copy(partsNotImported = 1, referencesNotFollowed = 1, codesKeptHidden = 1))
        listOf(
            "1 attached file or field is left out. Save it from KeePassXC separately.",
            "1 field points to another login. Copy its value from KeePassXC.",
            "1 secret for 2FA makes no code here. It's kept as a hidden field.",
        ).forEach { assertTrue("$it in $one", it in one) }
        val nothing = told(preview)
        listOf("left out", "point", "no code").forEach { left -> assertFalse(left, nothing.any { left in it }) }
    }

    @Test
    fun theReviewOfADatabaseSaysWhereGroupsAndDeletedLoginsGo() {
        val database = told(preview).joinToString()
        listOf("Groups become folders", "Deleted and expired logins", "recycle bin", "Older versions").forEach {
            assertTrue(it, it in database)
        }
        assertFalse("Attachments aren't" in database)
        val csv = ImportCopy.notes(preview, "keepass-csv", authenticator = false).joinToString { it.title }
        assertTrue("Attachments aren't" in csv)
        assertFalse("Deleted" in csv)
    }

    @Test
    fun whatMayAlreadyBeSavedIsCounted() {
        val rows = ImportCopy.previewRows(preview.copy(alreadySaved = 5, documentsAlreadySaved = 2))
            .associate { it.label to it.count }
        assertEquals(5, rows["Possible matches in your vault"])
        assertEquals(2, rows["Possible document matches"])
        assertTrue(told(preview.copy(documentsAlreadySaved = 2)).any { "Nothing is overwritten" in it })
        assertFalse(told(preview).any { "Nothing is overwritten" in it })
    }

    @Test
    fun aFailedPreviewWipesTheBytesAndReturnsToChoosingWithAMessage() {
        session().previewFailure = VaultException(VaultErrorKind.ImportParseFailed)
        val bytes = exportText.toByteArray()
        opened().chooseFile(picked(bytes))
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.ImportParseFailed), model.error)
        assertTrue(bytes.all { it == 0.toByte() })
    }

    @Test
    fun anExportOverTheLimitIsRefusedBeforeRustSeesIt() {
        val failing = PickedExport(
            name = { "huge.json" },
            read = { _ -> readExport(ByteArrayInputStream(ByteArray(25 * 1024 * 1024 + 1))) },
        )
        opened().chooseFile(failing)
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.ImportTooLarge), model.error)
        assertTrue(session().previewCalls.isEmpty())
    }

    @Test
    fun anUnexpectedReadFailureBecomesAnInternalError() {
        val failing = PickedExport(name = { "export.csv" }, read = { _ -> throw IllegalStateException("fictional") })
        opened().chooseFile(failing)
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.Internal), model.error)
    }

    @Test
    fun confirmingCommitsThePreviewedTokenOnceWithTheSkipChoice() {
        reviewing()
        model.chooseSkipExactDuplicates(false)
        model.confirm()
        assertTrue((model.stage as ImportStage.Review).adding)
        model.confirm()
        model.chooseSkipExactDuplicates(true)
        scheduler.settle()
        assertEquals(listOf("fictional-token" to false), session().commitImportCalls)
        assertEquals(result, (model.stage as ImportStage.Done).result)
    }

    @Test
    fun skippingExactDuplicatesIsOnByDefault() {
        reviewing()
        model.confirm()
        scheduler.settle()
        assertEquals(listOf("fictional-token" to true), session().commitImportCalls)
    }

    @Test
    fun aStaleTokenReturnsToChoosingWithAMessage() {
        reviewing()
        session().pendingImportToken = null
        model.confirm()
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals(Copy.errorMessage(VaultErrorKind.ImportStale), model.error)
    }

    @Test
    fun aVaultFullRefusalUsesTheImportMessage() {
        reviewing()
        session().commitImportFailure = VaultException(
            VaultErrorKind.Validation,
            reason = app.usesesame.android.vault.ValidationReason.VaultFull,
        )
        model.confirm()
        scheduler.settle()
        assertEquals(ImportCopy.VAULT_FULL, model.error)
    }

    @Test
    fun choosingAnotherFileCancelsThePendingImport() {
        reviewing()
        model.chooseAnother()
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals(1, session().cancelImportCalls)
        assertNull(session().pendingImportToken)
    }

    @Test
    fun leavingAReviewCancelsThePendingImportAndLeavingTheChoiceDoesNot() {
        opened().leave()
        scheduler.settle()
        assertEquals(0, session().cancelImportCalls)
        reviewing()
        model.leave()
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertEquals(1, session().cancelImportCalls)
    }

    @Test
    fun leavingWhileACommitRunsKeepsTheReviewOpenAndDoesNotCancelIt() {
        reviewing()
        scheduler.deferMain = true
        model.confirm()
        scheduler.runBackground()
        assertTrue(model.committing)
        assertFalse(model.leave())
        assertTrue(model.committing)
        assertEquals(0, session().cancelImportCalls)
        scheduler.deferMain = false
        scheduler.settle()
        assertTrue(model.stage is ImportStage.Done)
    }

    @Test
    fun lockingDropsTheReviewAndALateResultIsIgnored() {
        opened().chooseFile(picked())
        scheduler.runBackground()
        sessions.lock()
        scheduler.settle()
        assertSame(ImportStage.Choose, model.stage)
        assertNull(model.error)
    }

    @Test
    fun aPreviewThatFinishesAfterLockingIsNotShown() {
        scheduler.deferMain = true
        opened()
        scheduler.runMain()
        model.chooseFile(picked())
        scheduler.runBackground()
        sessions.lock()
        scheduler.runMain()
        assertSame(ImportStage.Choose, model.stage)
    }

    @Test
    fun releasingCancelsThePendingImportAndShutsTheSchedulerDown() {
        reviewing()
        model.release()
        assertEquals(1, session().cancelImportCalls)
        assertEquals(1, scheduler.shutdowns)
        assertSame(ImportStage.Choose, model.stage)
        model.release()
        assertEquals(1, scheduler.shutdowns)
    }
}

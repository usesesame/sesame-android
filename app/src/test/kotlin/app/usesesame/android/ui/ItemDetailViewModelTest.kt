package app.usesesame.android.ui

import app.usesesame.android.clipboard.ClipboardPort
import app.usesesame.android.clipboard.ClipReading
import app.usesesame.android.clipboard.testClipboard
import app.usesesame.android.session.IDLE_TIMEOUT_MS
import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemField
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.SecretSlot
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class RecordingPort : ClipboardPort {
    val copied = mutableListOf<String>()

    override fun put(text: String, token: String) {
        copied.add(text)
    }

    override fun read() = ClipReading.Readable(null)

    override fun clear() = Unit

    override fun watch(onChange: () -> Unit) = Unit
}

private const val LOGIN_ID = "login-1"
private const val PASSWORD = "fictional-pass-4711"

class ItemDetailViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val port = RecordingPort()
    private val clipboard = testClipboard(port)
    private var now = 1_000L
    private val sessions = SessionHolder(engine, { now }, NoIdleScheduler())
    private lateinit var model: ItemDetailViewModel

    private val detail = ItemDetail(
        id = LOGIN_ID,
        kind = ItemKind.Login,
        revision = 1u,
        title = "Example mail",
        favourite = false,
        folderId = null,
        folderName = null,
        tags = emptyList(),
        createdAt = 1UL,
        updatedAt = 2UL,
        fields = listOf(ItemField("username", "", "ada@example.test")),
        secrets = listOf(
            SecretSlot("password", "", true),
            SecretSlot("backupCodes", "", true),
        ),
        hasTotp = true,
    )

    @Before
    fun setUp() {
        engine.details = mapOf(LOGIN_ID to detail)
        engine.secrets = mapOf(
            (LOGIN_ID to "password") to PASSWORD.toByteArray(),
            (LOGIN_ID to "backupCodes") to "code-a\ncode-b".toByteArray(),
        )
        engine.currentCodes = mapOf(LOGIN_ID to CurrentCode("123456", 20, 30))
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        model = ItemDetailViewModel(sessions, scheduler, clipboard, LOGIN_ID, ItemKind.Login)
    }

    private fun session(): FakeSession = engine.sessions.single()

    private fun open() {
        model.open()
        scheduler.settle()
    }

    private fun grant(password: ByteArray = engine.correctPassword.copyOf()) {
        model.submitPresence(password)
        scheduler.settle()
    }

    private fun revealedText(key: String): String? = model.revealed[key]?.text

    @Test
    fun openLoadsTheDetailOffTheCallingThread() {
        model.open()
        assertTrue(model.content is DetailContent.Loading)
        assertEquals(0, session().detailCalls)
        scheduler.settle()
        val loaded = model.content as DetailContent.Loaded
        assertEquals("Example mail", loaded.detail.title)
        assertEquals(listOf("username", "password", "backupCodes"), loaded.layout.rows.map { it.key })
    }

    @Test
    fun aMissingItemShowsAFailure() {
        session().details = emptyMap()
        open()
        assertEquals(VaultErrorKind.ItemNotFound, (model.content as DetailContent.Failed).kind)
    }

    @Test
    fun revealWithoutAGrantAsksForThePasswordAndShowsNothing() {
        open()
        model.reveal("password", "Password")
        scheduler.settle()
        assertEquals("Password", model.prompt?.label)
        assertTrue(model.revealed.isEmpty())
        assertNull(model.failure)
    }

    @Test
    fun aCorrectPasswordGrantsAndThenRevealsTheRequestedField() {
        open()
        model.reveal("password", "Password")
        scheduler.settle()
        val typed = engine.correctPassword.copyOf()
        grant(typed)
        assertNull(model.prompt)
        assertEquals(PASSWORD, revealedText("password"))
        assertTrue(typed.all { it == 0.toByte() })
        assertEquals(1, session().grantCalls.size)
        assertEquals(2, session().revealCalls.size)
    }

    @Test
    fun aWrongPasswordKeepsThePromptWithTheReasonAndWipesTheBytes() {
        open()
        model.reveal("password", "Password")
        scheduler.settle()
        val typed = "fictional-wrong".toByteArray()
        grant(typed)
        assertEquals(VaultErrorKind.PasswordIncorrect, model.prompt?.error)
        assertFalse(model.prompt!!.busy)
        assertTrue(model.revealed.isEmpty())
        assertTrue(typed.all { it == 0.toByte() })
        grant()
        assertNull(model.prompt)
        assertEquals(PASSWORD, revealedText("password"))
    }

    @Test
    fun aCooldownRefusalIsShownAndNothingIsRevealed() {
        open()
        model.reveal("password", "Password")
        scheduler.settle()
        session().grantFailure = VaultErrorKind.PresenceCooldown
        grant()
        assertEquals(VaultErrorKind.PresenceCooldown, model.prompt?.error)
        assertTrue(model.revealed.isEmpty())
    }

    @Test
    fun cancellingThePromptForgetsTheRequestAndLaterPasswordsAreWipedUnused() {
        open()
        model.reveal("password", "Password")
        scheduler.settle()
        model.dismissPrompt()
        assertNull(model.prompt)
        val typed = engine.correctPassword.copyOf()
        grant(typed)
        assertTrue(typed.all { it == 0.toByte() })
        assertTrue(session().grantCalls.isEmpty())
        assertTrue(model.revealed.isEmpty())
    }

    @Test
    fun withALiveGrantRevealNeedsNoPrompt() {
        open()
        session().presenceGranted = true
        model.reveal("password", "Password")
        scheduler.settle()
        assertNull(model.prompt)
        assertEquals(PASSWORD, revealedText("password"))
    }

    @Test
    fun aRevealedValueHidesAfterExactlyThirtySecondsAndItsBytesAreWiped() {
        open()
        session().presenceGranted = true
        model.reveal("password", "Password")
        scheduler.settle()
        val bytes = model.revealed.getValue("password").bytes
        assertEquals(PASSWORD, String(bytes))
        scheduler.advance(REVEAL_VISIBLE_MS - 1)
        assertNotNull(model.revealed["password"])
        scheduler.advance(1)
        assertTrue(model.revealed.isEmpty())
        assertTrue(bytes.all { it == 0.toByte() })
        assertEquals(30_000L, REVEAL_VISIBLE_MS)
    }

    @Test
    fun revealingAgainRestartsTheThirtySecondClockAndWipesTheOldBytes() {
        open()
        session().presenceGranted = true
        model.reveal("password", "Password")
        scheduler.settle()
        val first = model.revealed.getValue("password").bytes
        scheduler.advance(20_000)
        model.reveal("password", "Password")
        scheduler.settle()
        assertTrue(first.all { it == 0.toByte() })
        scheduler.advance(20_000)
        assertNotNull(model.revealed["password"])
        scheduler.advance(10_000)
        assertTrue(model.revealed.isEmpty())
    }

    @Test
    fun hidingByHandWipesTheBytesAndCancelsTheTimer() {
        open()
        session().presenceGranted = true
        model.reveal("password", "Password")
        scheduler.settle()
        val bytes = model.revealed.getValue("password").bytes
        model.hide("password")
        assertTrue(model.revealed.isEmpty())
        assertTrue(bytes.all { it == 0.toByte() })
        assertEquals(0, scheduler.pendingDelayed())
    }

    @Test
    fun leavingTheScreenHidesEveryValueAndWipesItsBytes() {
        open()
        model.onShown()
        session().presenceGranted = true
        model.reveal("password", "Password")
        model.reveal("backupCodes", "Backup codes")
        scheduler.settle()
        val arrays = model.revealed.values.map { it.bytes }
        assertEquals(2, arrays.size)
        model.onLeft()
        assertTrue(model.revealed.isEmpty())
        assertTrue(arrays.all { bytes -> bytes.all { it == 0.toByte() } })
        assertEquals(0, scheduler.pendingDelayed())
    }

    @Test
    fun lockClearsEverythingAndWipesTheBytes() {
        open()
        model.onShown()
        session().presenceGranted = true
        model.reveal("password", "Password")
        scheduler.settle()
        model.copyText("Username", "ada@example.test")
        val bytes = model.revealed.getValue("password").bytes
        assertNotNull(model.code)
        sessions.lock()
        assertTrue(model.revealed.isEmpty())
        assertTrue(bytes.all { it == 0.toByte() })
        assertTrue(model.content is DetailContent.Loading)
        assertNull(model.prompt)
        assertNull(model.notice)
        assertNull(model.code)
        assertEquals(0, scheduler.pendingDelayed())
    }

    @Test
    fun lockWhilePromptingDropsThePromptAndTheRequest() {
        open()
        model.reveal("password", "Password")
        scheduler.settle()
        assertNotNull(model.prompt)
        sessions.lock()
        assertNull(model.prompt)
        val typed = engine.correctPassword.copyOf()
        grant(typed)
        assertTrue(typed.all { it == 0.toByte() })
        assertTrue(model.revealed.isEmpty())
    }

    @Test
    fun aResultThatArrivesAfterLockIsDiscardedAndWiped() {
        open()
        session().presenceGranted = true
        scheduler.deferMain = true
        model.reveal("password", "Password")
        scheduler.runBackground()
        val delivered = session().revealedArrays.single()
        sessions.lock()
        scheduler.runMain()
        assertTrue(model.revealed.isEmpty())
        assertTrue(delivered.all { it == 0.toByte() })
    }

    @Test
    fun copyGoesToTheClipboardWithoutShowingTheValueAndWipesTheBytes() {
        open()
        session().presenceGranted = true
        model.copy("password", "Password")
        scheduler.settle()
        assertEquals(listOf(PASSWORD), port.copied)
        assertTrue(session().revealedArrays.single().all { it == 0.toByte() })
        assertTrue(model.revealed.isEmpty())
        assertEquals(Copy.copied("Password"), model.notice)
    }

    @Test
    fun copyingASecretRecordsTheUseOfTheItem() {
        open()
        session().presenceGranted = true
        model.copy("password", "Password")
        scheduler.settle()
        assertEquals(listOf(LOGIN_ID), session().recordedUses)
        assertEquals(listOf(PASSWORD), port.copied)
    }

    @Test
    fun aRefusedUseRecordStillCopiesTheSecret() {
        open()
        session().presenceGranted = true
        session().recordUseFailure = VaultException(VaultErrorKind.StorageFailed)
        model.copy("password", "Password")
        scheduler.settle()
        assertEquals(listOf(PASSWORD), port.copied)
        assertEquals(Copy.copied("Password"), model.notice)
        assertNull(model.failure)
    }

    @Test
    fun copyWithoutAGrantPromptsAndThenCopies() {
        open()
        model.copy("password", "Password")
        scheduler.settle()
        assertTrue(port.copied.isEmpty())
        assertNotNull(model.prompt)
        grant()
        assertEquals(listOf(PASSWORD), port.copied)
        assertTrue(model.revealed.isEmpty())
        assertNull(model.prompt)
    }

    @Test
    fun copyingAPlainFieldNeedsNoGrant() {
        open()
        model.copyText("Username", "ada@example.test")
        assertEquals(listOf("ada@example.test"), port.copied)
        assertTrue(session().revealCalls.isEmpty())
    }

    @Test
    fun aRefusedFieldShowsTheReasonWithoutAPrompt() {
        open()
        session().presenceGranted = true
        model.reveal("nonsense", "Nonsense")
        scheduler.settle()
        assertEquals(VaultErrorKind.UnknownSlot, model.failure)
        assertNull(model.prompt)
    }

    @Test
    fun theCodeRefreshesOnceASecondWhileVisibleAndStopsWhenLeft() {
        open()
        model.onShown()
        scheduler.settle()
        assertEquals("123456", model.code?.code)
        assertEquals(1, session().currentCodeCalls.size)
        session().currentCodes = mapOf(LOGIN_ID to CurrentCode("654321", 19, 30))
        scheduler.advance(CODE_REFRESH_MS - 1)
        scheduler.settle()
        assertEquals(1, session().currentCodeCalls.size)
        scheduler.advance(1)
        scheduler.settle()
        assertEquals(2, session().currentCodeCalls.size)
        assertEquals("654321", model.code?.code)
        scheduler.advance(CODE_REFRESH_MS)
        scheduler.settle()
        assertEquals(3, session().currentCodeCalls.size)
        model.onLeft()
        scheduler.advance(5 * CODE_REFRESH_MS)
        scheduler.settle()
        assertEquals(3, session().currentCodeCalls.size)
        assertEquals(1_000L, CODE_REFRESH_MS)
    }

    @Test
    fun noCodeIsFetchedForAnItemWithoutATotp() {
        session().details = mapOf(LOGIN_ID to detail.copy(hasTotp = false))
        open()
        model.onShown()
        scheduler.advance(3 * CODE_REFRESH_MS)
        scheduler.settle()
        assertTrue(session().currentCodeCalls.isEmpty())
        assertNull(model.code)
    }

    @Test
    fun anUnusableSeedShowsTheUnavailableState() {
        session().currentCodes = emptyMap()
        open()
        model.onShown()
        scheduler.settle()
        assertTrue(model.codeUnavailable)
        assertNull(model.code)
    }

    @Test
    fun theCodeTickDoesNotKeepAnIdleVaultOpen() {
        open()
        model.onShown()
        scheduler.settle()
        now += IDLE_TIMEOUT_MS - 500
        scheduler.advance(CODE_REFRESH_MS)
        scheduler.settle()
        assertEquals(2, session().currentCodeCalls.size)
        now += 500
        scheduler.advance(CODE_REFRESH_MS)
        scheduler.settle()
        assertFalse(sessions.isUnlocked())
        assertTrue(session().locked)
    }

    @Test
    fun copyingTheCodeUsesTheClipboard() {
        open()
        model.onShown()
        scheduler.settle()
        model.copyCode()
        assertEquals(listOf("123456"), port.copied)
    }

    @Test
    fun releaseWipesStopsTimersAndShutsTheSchedulerDown() {
        open()
        model.onShown()
        session().presenceGranted = true
        model.reveal("password", "Password")
        scheduler.settle()
        val bytes = model.revealed.getValue("password").bytes
        model.release()
        assertTrue(bytes.all { it == 0.toByte() })
        assertEquals(0, scheduler.pendingDelayed())
        assertEquals(1, scheduler.shutdowns)
        model.reveal("password", "Password")
        scheduler.settle()
        assertTrue(model.revealed.isEmpty())
    }

    @Test
    fun revealedBytesAreAnIndependentCopyOfTheStoredSecret() {
        open()
        session().presenceGranted = true
        model.reveal("password", "Password")
        scheduler.settle()
        model.hide("password")
        assertArrayEquals(PASSWORD.toByteArray(), engine.secrets.getValue(LOGIN_ID to "password"))
    }
}

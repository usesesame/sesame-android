package app.usesesame.android.ui

import app.usesesame.android.clipboard.ClipReading
import app.usesesame.android.clipboard.ClipboardPort
import app.usesesame.android.clipboard.testClipboard
import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemField
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.SecretSlot
import app.usesesame.android.vault.VaultErrorKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val MAIL = "login-1"
private const val MAIL_PASSWORD = "fictional-pass-4711"

class QuickCopyViewModelTest {
    private class Port : ClipboardPort {
        val copied = mutableListOf<String>()

        override fun put(text: String, token: String) {
            copied.add(text)
        }

        override fun read() = ClipReading.Readable(null)

        override fun clear() = Unit

        override fun watch(onChange: () -> Unit) = Unit
    }

    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val port = Port()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())
    private lateinit var model: QuickCopyViewModel

    @Before
    fun setUp() {
        engine.details = mapOf(MAIL to detail("username" to "river.otter"))
        engine.secrets = mapOf((MAIL to "password") to MAIL_PASSWORD.toByteArray())
        engine.currentCodes = mapOf(MAIL to CurrentCode("123456", 20, 30))
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        session().presenceGranted = true
        model = QuickCopyViewModel(sessions, scheduler, testClipboard(port))
    }

    private fun detail(vararg fields: Pair<String, String>, filled: Boolean = true, code: Boolean = true) = ItemDetail(
        id = MAIL,
        kind = ItemKind.Login,
        revision = 1u,
        title = "Example mail",
        favourite = false,
        folderId = null,
        folderName = null,
        tags = emptyList(),
        createdAt = 1UL,
        updatedAt = 2UL,
        fields = fields.map { (key, value) -> ItemField(key, "", value) },
        secrets = listOf(SecretSlot("password", "", filled)),
        hasTotp = code,
    )

    private fun session(): FakeSession = engine.sessions.single()

    private fun hold(kind: ItemKind = ItemKind.Login) {
        model.hold(ItemSummary(MAIL, kind, "Example mail", "river.otter", false, null))
        scheduler.settle()
    }

    private fun copy(choice: CopyChoice) {
        hold()
        model.copy(choice)
        scheduler.settle()
    }

    @Test
    fun holdingALoginOffersWhatItHas() {
        hold()
        assertEquals(MAIL, model.menu?.itemId)
        assertEquals(listOf(CopyChoice.Username, CopyChoice.Password, CopyChoice.Code), model.menu?.choices)
        session().details = mapOf(MAIL to detail("email" to "river@example.test", filled = false, code = false))
        hold()
        assertEquals(listOf(CopyChoice.Email), model.menu?.choices)
    }

    @Test
    fun holdingAnotherKindOfItemOffersNothing() {
        hold(ItemKind.Card)
        assertNull(model.menu)
    }

    @Test
    fun copyingPutsTheChosenValueOnTheClipboardAndSaysSo() {
        copy(CopyChoice.Username)
        assertEquals(Copy.copied("Username"), model.notice)
        copy(CopyChoice.Password)
        assertEquals(Copy.copied("Password"), model.notice)
        copy(CopyChoice.Code)
        assertEquals(listOf("river.otter", MAIL_PASSWORD, "123456"), port.copied)
        assertNull(model.menu)
        assertTrue(session().revealedArrays.single().all { it == 0.toByte() })
    }

    @Test
    fun theReadLimitAsksForTheMasterPasswordAndThenCopies() {
        session().presenceGranted = false
        copy(CopyChoice.Password)
        assertEquals("Password", model.prompt?.label)
        assertTrue(port.copied.isEmpty())
        assertNull(model.notice)
        val typed = engine.correctPassword.copyOf()
        model.submitPresence(typed)
        scheduler.settle()
        assertNull(model.prompt)
        assertEquals(listOf(MAIL_PASSWORD), port.copied)
        assertTrue(typed.all { it == 0.toByte() })
    }

    @Test
    fun aWrongMasterPasswordCopiesNothing() {
        session().presenceGranted = false
        copy(CopyChoice.Password)
        model.submitPresence("wrong".toByteArray())
        scheduler.settle()
        assertEquals(VaultErrorKind.PasswordIncorrect, model.prompt?.error)
        assertTrue(port.copied.isEmpty())
    }

    @Test
    fun lockingClosesTheMenuAndDropsACopyOnItsWay() {
        hold()
        scheduler.deferMain = true
        model.copy(CopyChoice.Password)
        scheduler.runBackground()
        scheduler.deferMain = false
        sessions.lock()
        scheduler.runMain()
        assertTrue(port.copied.isEmpty())
        assertTrue(session().revealedArrays.single().all { it == 0.toByte() })
        hold()
        assertNull(model.menu)
        assertNull(model.notice)
    }

    @Test
    fun lockingDuringTheMasterPasswordScreenWipesTheTypedPassword() {
        session().presenceGranted = false
        copy(CopyChoice.Password)
        val typed = engine.correctPassword.copyOf()
        model.submitPresence(typed)
        sessions.lock()
        scheduler.settle()
        assertTrue(typed.all { it == 0.toByte() })
        assertNull(model.prompt)
        assertTrue(port.copied.isEmpty())
    }
}

package app.usesesame.android.journey

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import app.usesesame.android.MainActivity
import app.usesesame.android.sesame
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.PasswordChangeCopy
import app.usesesame.android.vault.VaultErrorKind
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val TIMEOUT_MS = 30_000L
private const val NEW_PASSWORD = "fictional-heron-lantern-77"
private const val WRONG_PASSWORD = "fictional-wrong-password-0"

@RunWith(AndroidJUnit4::class)
class RecoveryJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext.sesame
    private val fixture = VaultFixture(instrumentation)
    private var kit = ByteArray(0)

    @Before
    fun setUp() {
        fixture.restore()
        device.wakeUp()
        val created = app.repository.createVault("Fictional vault", MASTER_PASSWORD.toByteArray())
        kit = created.recoveryKit
        try {
            created.session.completeRecoverySetup(kit.copyOf())
        } finally {
            created.session.lock()
            created.session.close()
        }
    }

    @After
    fun tearDown() {
        kit.fill(0)
        fixture.restore()
    }

    @Test
    fun recoveryKitUnlockChangesThePassword() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue("The unlock screen did not open the keyboard", scenario.awaitKeyboard(TIMEOUT_MS))
            click("Use recovery kit")
            field("Recovery kit", String(kit, Charsets.US_ASCII))
            click(Copy.UNLOCK)
            await(PasswordChangeCopy.STEP_NEW_PASSWORD)
            field(PasswordChangeCopy.NEW_PASSWORD, NEW_PASSWORD)
            field(PasswordChangeCopy.CONFIRM_NEW_PASSWORD, NEW_PASSWORD)
            clickLast(PasswordChangeCopy.ACTION)
            await(PasswordChangeCopy.KIT_TITLE)
            click(Copy.KIT_READABLE)
            val description = device.wait(Until.findObject(By.descStartsWith("Group 1:")), TIMEOUT_MS)
                ?.contentDescription ?: throw AssertionError("Recovery kit was not readable")
            val groups = description.split(". ").map { it.substringAfter(": ").replace(", ", "") }
            assertTrue(groups.size == 5 && groups.all { it.length == 5 })
            click(Copy.KIT_CONTINUE)
            await(Copy.VERIFY_TITLE)
            val requested = (1..5).filter { device.hasObject(By.desc(Copy.kitGroup(it))) }
            assertTrue(requested.size == 2)
            requested.forEach { field(Copy.kitGroup(it), groups[it - 1]) }
            click(Copy.VERIFY_ACTION)
            await(PasswordChangeCopy.DONE_TITLE)
            click(PasswordChangeCopy.DONE_ACTION)
            click(Copy.MORE)
            click(Copy.LOCK)
            field(Copy.MASTER_PASSWORD, MASTER_PASSWORD)
            click(Copy.UNLOCK)
            await(Copy.errorMessage(VaultErrorKind.UnlockFailed))
            field(Copy.MASTER_PASSWORD, NEW_PASSWORD)
            click(Copy.UNLOCK)
            await(Copy.MORE)
            assertTrue(app.sessions.isUnlocked())
        }
    }

    @Test
    fun replacementRequestRejectsWrongPasswordAndCanBeCancelled() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue("The unlock screen did not open the keyboard", scenario.awaitKeyboard(TIMEOUT_MS))
            field(Copy.MASTER_PASSWORD, MASTER_PASSWORD)
            click(Copy.UNLOCK)
            click(Copy.MORE)
            click(Copy.SETTINGS)
            click("Recovery kit")
            click("Request a new recovery kit")
            field(Copy.MASTER_PASSWORD, WRONG_PASSWORD)
            click("Continue")
            await(Copy.errorMessage(VaultErrorKind.PasswordIncorrect))
            assertFalse(app.sessions.withSession { it.recoveryReplacementStatus() }.pending)
            field(Copy.MASTER_PASSWORD, MASTER_PASSWORD)
            click("Continue")
            await("Cancel request")
            val pending = app.sessions.withSession { it.recoveryReplacementStatus() }
            assertTrue(pending.pending)
            assertFalse(pending.ready)
            assertTrue(pending.secondsRemaining in 1uL..259201uL)
            click("Cancel request")
            await("There is no recovery kit request.")
            assertFalse(app.sessions.withSession { it.recoveryReplacementStatus() }.pending)
        }
    }

    private fun await(text: String) {
        assertTrue("Did not see $text", find(text))
    }

    private fun find(text: String): Boolean {
        repeat(4) {
            if (device.wait(Until.hasObject(By.text(text)), TIMEOUT_MS / 4)) return true
            device.swipe(device.displayWidth / 2, device.displayHeight * 3 / 4, device.displayWidth / 2, device.displayHeight / 3, 20)
        }
        return false
    }

    private fun click(text: String) {
        assertTrue("Did not see $text", find(text))
        assertTrue("$text kept moving", device.tapWhenStill(TIMEOUT_MS) { findObject(By.text(text)) })
    }

    private fun clickLast(text: String) {
        assertTrue("Did not see $text", find(text))
        assertTrue("$text kept moving", device.tapWhenStill(TIMEOUT_MS) { findObjects(By.text(text)).lastOrNull() })
    }

    private fun field(label: String, value: String) {
        device.wait(Until.findObject(By.desc(label)), TIMEOUT_MS)?.setText(value)
            ?: throw AssertionError("Did not see $label")
    }
}

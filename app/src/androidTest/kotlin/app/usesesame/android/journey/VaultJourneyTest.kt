package app.usesesame.android.journey

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import app.usesesame.android.MainActivity
import app.usesesame.android.pclink.AndroidPcLinkCipher
import app.usesesame.android.pclink.AndroidPcLinkKeys
import app.usesesame.android.pclink.PcLinkAliases
import app.usesesame.android.pclink.PcLinkFileStore
import app.usesesame.android.pclink.PcLinkLoad
import app.usesesame.android.pclink.PcLinkRecord
import app.usesesame.android.pclink.PcWire
import app.usesesame.android.sesame
import app.usesesame.android.ui.BackupCopy
import app.usesesame.android.ui.Copy
import app.usesesame.android.ui.ImportCopy
import app.usesesame.android.ui.PasswordChangeCopy
import app.usesesame.android.ui.PcLinkCopy
import app.usesesame.android.ui.SyncCopy
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val TIMEOUT = 30_000L

@RunWith(AndroidJUnit4::class)
class VaultJourneyTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val device = UiDevice.getInstance(instrumentation)
    private val app = instrumentation.targetContext.sesame
    private val vault = VaultFixture(instrumentation)

    @Before
    fun setUp() {
        vault.restore()
        device.wakeUp()
    }

    @After
    fun tearDown() {
        vault.restore()
    }

    @Test
    fun newVaultRejectsMismatchedPasswordsBeforeCreatingAFile() {
        ActivityScenario.launch(MainActivity::class.java).use {
            click(Copy.WELCOME_CREATE)
            field(Copy.MASTER_PASSWORD, MASTER_PASSWORD)
            field(Copy.CONFIRM_MASTER_PASSWORD, "fictional-wrong-value-0")
            click(Copy.CREATE_ACTION)
            await(Copy.SETUP_PASSWORDS_DIFFER)
            assertFalse(app.sessions.isUnlocked())
            assertFalse(File(app.repository.vaultPath).exists())
        }
    }

    @Test
    fun bringingAVaultDoesNotOfferPcLink() {
        ActivityScenario.launch(MainActivity::class.java).use {
            click(Copy.WELCOME_HAVE_VAULT)
            await(Copy.BRING_FILE)
            assertFalse(device.hasObject(By.text(Copy.BRING_COMPUTER)))
        }
    }

    @Test
    fun itemManagementAndTagEditorAreReachable() {
        vault.replaceWithFictionalVault()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue("The unlock screen did not open the keyboard", scenario.awaitKeyboard(TIMEOUT))
            field(Copy.MASTER_PASSWORD, MASTER_PASSWORD)
            click(Copy.UNLOCK)
            await(Copy.MORE)
            clickScrolling("Example Login")
            assertTrue("Did not see ${Copy.MORE} standing still", device.tapWhenStill(TIMEOUT) { findObject(By.desc(Copy.MORE)) })
            await(Copy.FAVOURITE_ADD)
            await(Copy.MOVE_TO_FOLDER)
            await(Copy.HISTORY)
            await(Copy.DELETE)
            device.pressBack()
            clickScrolling(Copy.MANAGE_TAGS)
            scrollTo(By.desc(Copy.ADD_TAG))
        }
    }

    @Test
    fun settingsRoutesReturnAndLockTheVault() {
        vault.replaceWithFictionalVault()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            assertTrue("The unlock screen did not open the keyboard", scenario.awaitKeyboard(TIMEOUT))
            field(Copy.MASTER_PASSWORD, MASTER_PASSWORD)
            click(Copy.UNLOCK)
            click(Copy.MORE)
            click(Copy.SETTINGS)
            await(Copy.FOLDERS)
            scrollTo(By.text(SyncCopy.SETTINGS_ENTRY))
            assertFalse(device.hasObject(By.text(PcLinkCopy.SETTINGS_ENTRY)))
            click(ImportCopy.OPEN_ACTION)
            await(ImportCopy.CHOOSE_FILE)
            device.pressBack()
            click(PasswordChangeCopy.TITLE)
            await(PasswordChangeCopy.STEP_CREDENTIALS)
            device.pressBack()
            click(Copy.MORE)
            click(BackupCopy.TITLE)
            await(BackupCopy.CREATE_ACTION)
            device.pressBack()
            await(Copy.ALL_ITEMS)
            click(Copy.MORE)
            click(Copy.LOCK)
            await(Copy.UNLOCK_TITLE)
            assertFalse(app.sessions.isUnlocked())
        }
    }

    @Test
    fun aPcLinkThatWasNeverFinishedCanBeDiscarded() {
        vault.replaceWithFictionalVault()
        val cipher = AndroidPcLinkCipher()
        val store = PcLinkFileStore(File(app.noBackupFilesDir, "pc-link/link.bin"), cipher)
        val unfinished = PcLinkRecord(
            active = false,
            linkId = PcWire.randomIdentifier(),
            vaultId = PcWire.randomIdentifier(),
            vaultName = "Example vault",
            desktopPin = "a".repeat(64),
            caCertificate = "AQID",
            leafCertificate = "BAUG",
            signingKeyAlias = PcLinkAliases.SIGNING_PREFIX + PcWire.randomIdentifier(),
            host = "192.168.1.20",
            retrievalPort = 4433,
            pairingPort = 4434,
            scope = null,
            lastRetrievedAt = null,
        )
        AndroidPcLinkKeys(cipher).ensureSigningKey(unfinished.signingKeyAlias)
        store.save(unfinished)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                assertTrue("The unlock screen did not open the keyboard", scenario.awaitKeyboard(TIMEOUT))
                field(Copy.MASTER_PASSWORD, MASTER_PASSWORD)
                click(Copy.UNLOCK)
                click(Copy.MORE)
                click(Copy.SETTINGS)
                clickScrolling(PcLinkCopy.SETTINGS_ENTRY)
                await(PcLinkCopy.DISCARD_LINK)
                assertFalse(device.hasObject(By.text(PcLinkCopy.FINISH_LINKING)))
                click(PcLinkCopy.DISCARD_LINK)
                await(PcLinkCopy.FORGOT_LOCAL)
                assertEquals(PcLinkLoad.None, app.pcLink.load())
            }
        } finally {
            app.pcLink.forgetVault(unfinished.vaultId)
        }
    }

    private fun await(text: String) {
        assertTrue("Did not see $text", device.wait(Until.hasObject(By.text(text)), TIMEOUT))
    }

    private fun click(text: String) {
        assertTrue("Did not see $text standing still", device.tapWhenStill(TIMEOUT) { findObject(By.text(text)) })
    }

    private fun clickScrolling(text: String) {
        scrollTo(By.text(text))
        click(text)
    }

    private fun scrollTo(selector: BySelector): UiObject2 {
        repeat(5) {
            device.wait(Until.findObject(selector), 1_000)?.let { return it }
            device.swipe(
                device.displayWidth / 2,
                device.displayHeight * 3 / 4,
                device.displayWidth / 2,
                device.displayHeight / 3,
                20,
            )
        }
        throw AssertionError("Did not reach the expected control by scrolling.")
    }

    private fun field(label: String, value: String) {
        device.wait(Until.findObject(By.desc(label)), TIMEOUT)?.setText(value)
            ?: throw AssertionError("Did not see $label")
    }
}

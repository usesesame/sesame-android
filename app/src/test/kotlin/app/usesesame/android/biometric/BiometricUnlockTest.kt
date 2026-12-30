package app.usesesame.android.biometric

import app.usesesame.android.session.IdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.SETUP_KIT
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import java.io.File
import java.security.KeyStoreException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val TRANSFORMATION = "AES/GCM/NoPadding"

private class PhoneKeys : BiometricKeys {
    var key: SecretKey? = null
    var refusesNewKeys = false

    override fun newSealingCipher(): Cipher {
        if (refusesNewKeys) throw KeyStoreException()
        val made = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
        return Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, made) }
    }

    override fun openingCipher(iv: ByteArray): Cipher {
        val saved = key ?: throw KeyStoreException()
        return Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.DECRYPT_MODE, saved, GCMParameterSpec(128, iv)) }
    }

    override fun delete() {
        key = null
    }
}

private object NoIdleLock : IdleScheduler {
    override fun postDelayed(delayMs: Long, action: () -> Unit) = Unit
    override fun cancel() = Unit
}

class BiometricUnlockTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val engine = FakeVaultEngine()
    private val keys = PhoneKeys()
    private val sessions: SessionHolder = SessionHolder(
        engine,
        { 0L },
        NoIdleLock,
        onVaultWrite = {},
        onUnlockRetired = { biometric.turnOff() },
    )
    private val file by lazy { File(folder.root, "device/unlock.bin") }
    private val biometric: BiometricUnlock by lazy { BiometricUnlock(file, keys, sessions) { "/vault" } }
    private val confirm: AskBiometric = { BiometricAnswer.Confirmed(it) }
    private val mustNotAsk: AskBiometric = { error("the sensor was asked") }

    private fun unlockWithPassword() = sessions.unlock("/vault", engine.correctPassword.copyOf())

    private fun turnOn(ask: AskBiometric = confirm) = runBlocking {
        biometric.turnOn(engine.correctPassword.copyOf(), ask)
    }

    private fun unlock(ask: AskBiometric = confirm) = runBlocking { biometric.unlock(ask) }

    private fun turnedOnAndLocked() {
        unlockWithPassword()
        assertEquals(BiometricOutcome.Done, turnOn())
        sessions.lock()
    }

    private fun assertOff() {
        assertFalse(biometric.isOn)
        assertFalse(file.exists())
        assertEquals(null, keys.key)
    }

    private fun assertRefused(kind: VaultErrorKind, block: () -> Unit) {
        assertEquals(kind, assertThrows(VaultException::class.java) { block() }.kind)
    }

    private fun assertWiped(secret: ByteArray) = assertTrue(secret.isNotEmpty() && secret.all { it == 0.toByte() })

    @Test
    fun aConfirmedFingerprintUnlocksEveryTime() {
        turnedOnAndLocked()
        repeat(2) {
            assertEquals(BiometricOutcome.Done, unlock())
            assertTrue(sessions.isUnlocked())
            sessions.lock()
        }
        assertTrue(biometric.isOn)
    }

    @Test
    fun turningOnNeedsTheMasterPassword() {
        unlockWithPassword()
        assertRefused(VaultErrorKind.PasswordIncorrect) {
            runBlocking { biometric.turnOn("fictional-wrong-password".toByteArray(), mustNotAsk) }
        }
        assertOff()
    }

    @Test
    fun turningOnStaysOffWithoutAConfirmedFingerprint() {
        unlockWithPassword()
        val answers = mapOf(
            BiometricAnswer.Dismissed to BiometricOutcome.Dismissed,
            BiometricAnswer.LockedOut to BiometricOutcome.LockedOut,
            BiometricAnswer.SensorFailed to BiometricOutcome.SensorFailed,
        )
        answers.forEach { (answer, outcome) ->
            assertEquals(outcome, turnOn { answer })
            assertOff()
        }
        keys.refusesNewKeys = true
        assertEquals(BiometricOutcome.SensorFailed, turnOn(mustNotAsk))
        assertOff()
    }

    @Test
    fun turningOnStopsWhenTheVaultLocksWhileWaiting() {
        unlockWithPassword()
        assertRefused(VaultErrorKind.Locked) {
            turnOn {
                sessions.lock()
                BiometricAnswer.Confirmed(it)
            }
        }
        assertOff()
    }

    @Test
    fun theVaultStaysLockedWhenThePhoneLocksWhileWaiting() {
        turnedOnAndLocked()
        assertRefused(VaultErrorKind.Locked) {
            unlock {
                sessions.lock()
                BiometricAnswer.Confirmed(it)
            }
        }
        assertFalse(sessions.isUnlocked())
        assertTrue(biometric.isOn)
    }

    @Test
    fun anUnansweredOrRefusedPromptKeepsTheVaultLockedAndTheOptionOn() {
        turnedOnAndLocked()
        assertEquals(BiometricOutcome.Dismissed, unlock { BiometricAnswer.Dismissed })
        assertEquals(BiometricOutcome.LockedOut, unlock { BiometricAnswer.LockedOut })
        assertEquals(BiometricOutcome.SensorFailed, unlock { BiometricAnswer.SensorFailed })
        assertFalse(sessions.isUnlocked())
        assertTrue(biometric.isOn)
    }

    @Test
    fun aKeyAndroidDestroyedTurnsTheOptionOff() {
        turnedOnAndLocked()
        keys.key = null
        assertEquals(BiometricOutcome.TurnedOff, unlock(mustNotAsk))
        assertFalse(sessions.isUnlocked())
        assertOff()
    }

    @Test
    fun aDamagedFileTurnsTheOptionOff() {
        val damage = listOf<(ByteArray) -> ByteArray>(
            { it.also { bytes -> bytes[bytes.size - 1] = (bytes.last() + 1).toByte() } },
            { it.copyOf(12) },
            { ByteArray(0) },
            { ByteArray(1024 * 1024) },
        )
        damage.forEach { damaged ->
            turnedOnAndLocked()
            file.writeBytes(damaged(file.readBytes()))
            assertEquals(BiometricOutcome.TurnedOff, unlock())
            assertFalse(sessions.isUnlocked())
            assertOff()
        }
    }

    @Test
    fun aVaultThatNoLongerMatchesTurnsTheOptionOff() {
        turnedOnAndLocked()
        engine.deviceUnlockKey = "fictional-key-of-another-vault".toByteArray()
        assertEquals(BiometricOutcome.TurnedOff, unlock())
        assertFalse(sessions.isUnlocked())
        assertOff()
    }

    @Test
    fun aProblemReadingTheVaultKeepsTheOptionOn() {
        turnedOnAndLocked()
        engine.onUnlock = { throw VaultException(VaultErrorKind.StorageFailed) }
        assertRefused(VaultErrorKind.StorageFailed) { unlock() }
        assertTrue(biometric.isOn)
    }

    @Test
    fun aNewMasterPasswordTurnsTheOptionOff() {
        val kit = SETUP_KIT.toByteArray()
        unlockWithPassword()
        turnOn()
        sessions.withSession {
            it.changeMasterPassword(engine.correctPassword.copyOf(), kit, "fictional-heron-lantern-77".toByteArray())
        }
        assertOff()
    }

    @Test
    fun aNewRecoveryKitTurnsTheOptionOff() {
        unlockWithPassword()
        turnOn()
        val session = engine.sessions.last()
        session.replacementStatus = session.replacementStatus.copy(ready = true)
        sessions.withSession { it.completeRecoveryReplacement(engine.correctPassword.copyOf()) }
        assertOff()
    }

    @Test
    fun removingTheVaultTurnsTheOptionOff() {
        unlockWithPassword()
        turnOn()
        sessions.withSession { it.deleteLocalVault(engine.correctPassword.copyOf()) }
        assertOff()
    }

    @Test
    fun theSavedFileDoesNotHoldTheKeyItself() {
        turnedOnAndLocked()
        val saved = String(file.readBytes(), Charsets.ISO_8859_1)
        assertFalse(saved.contains(String(engine.deviceUnlockKey, Charsets.ISO_8859_1)))
        assertEquals(listOf(file.name), file.parentFile?.list()?.toList())
    }

    @Test
    fun secretsAreWipedAfterUse() {
        unlockWithPassword()
        val typed = engine.correctPassword.copyOf()
        runBlocking { biometric.turnOn(typed, confirm) }
        assertWiped(typed)
        turnOn { BiometricAnswer.Dismissed }
        turnOn()
        assertEquals(3, engine.sessions.last().issuedDeviceUnlockKeys.onEach(::assertWiped).size)
        sessions.lock()
        unlock()
        assertWiped(engine.deviceUnlockCalls.single())
    }

    @Test
    fun leavingTheScreenWhileWaitingWipesTheKeyAndStaysOff() = runBlocking {
        unlockWithPassword()
        val typed = engine.correctPassword.copyOf()
        val asked = CompletableDeferred<Unit>()
        val turningOn = launch(start = CoroutineStart.UNDISPATCHED) {
            biometric.turnOn(typed) {
                asked.complete(Unit)
                CompletableDeferred<BiometricAnswer>().await()
            }
            fail("turned on without an answer")
        }
        asked.await()
        turningOn.cancelAndJoin()
        assertWiped(typed)
        assertWiped(engine.sessions.last().issuedDeviceUnlockKeys.single())
        assertOff()
    }
}

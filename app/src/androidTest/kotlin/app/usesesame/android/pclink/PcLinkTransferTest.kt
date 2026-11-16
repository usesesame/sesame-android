package app.usesesame.android.pclink

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.usesesame.android.SesameApp
import app.usesesame.android.vault.ReplaceCase
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStore
import java.security.PrivateKey

@RunWith(AndroidJUnit4::class)
class PcLinkTransferTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun requireValidationPackage() {
        check(context.packageName == VALIDATION_PACKAGE) {
            "PC link transfer tests require $VALIDATION_PACKAGE"
        }
    }

    private fun app(): SesameApp = context.applicationContext as SesameApp

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun requiredArgument(name: String): String {
        val value = InstrumentationRegistry.getArguments().getString(name)
        if (value.isNullOrBlank()) throw AssertionError("Missing required instrumentation argument $name")
        return value
    }

    private fun requiredPort(name: String): Int {
        val value = requiredArgument(name).toIntOrNull()
        if (value == null || value !in 1..65535) {
            throw AssertionError("Invalid instrumentation argument $name")
        }
        return value
    }

    private fun fingerprint(): String = PcWire.requireFingerprint(requiredArgument("pcFingerprint"))

    private fun cleanupValidationState(app: SesameApp) {
        app.sessions.lock()
        File(app.repository.vaultPath).parentFile?.deleteRecursively()
        File(context.noBackupFilesDir, "pc-link").deleteRecursively()
        val store = keyStore()
        store.aliases().toList()
            .filter { it == PcLinkAliases.STORE || it.startsWith(PcLinkAliases.SIGNING_PREFIX) }
            .forEach { runCatching { store.deleteEntry(it) } }
    }

    private fun awaitConfirmed(app: SesameApp, attempt: PcPairingAttempt): PcPairingPoll.Confirmed {
        val deadline = SystemClock.elapsedRealtime() + PAIRING_TIMEOUT_MS
        while (true) {
            when (val poll = app.pcLink.pollPairing(attempt)) {
                PcPairingPoll.Pending -> {
                    if (SystemClock.elapsedRealtime() >= deadline) {
                        throw AssertionError("Pairing did not finish within 60 seconds")
                    }
                    Thread.sleep(POLL_INTERVAL_MS)
                }
                is PcPairingPoll.Confirmed -> return poll
                PcPairingPoll.Rejected -> throw AssertionError("The desktop rejected the test phone")
                PcPairingPoll.Expired -> throw AssertionError("The pairing window expired")
            }
        }
    }

    private fun finishCommit(app: SesameApp, outcome: PcPairingOutcome): PcLinkRecord {
        if (outcome is PcPairingOutcome.Active) return outcome.record
        val pending = (outcome as PcPairingOutcome.PendingCommit).record
        val deadline = SystemClock.elapsedRealtime() + COMMIT_TIMEOUT_MS
        var failure: Exception? = null
        while (SystemClock.elapsedRealtime() < deadline) {
            try {
                return app.pcLink.retryCommit(pending)
            } catch (error: Exception) {
                failure = error
                Thread.sleep(POLL_INTERVAL_MS)
            }
        }
        throw AssertionError("The desktop did not confirm the link", failure)
    }

    @Test(timeout = 120_000)
    fun pairAndImportFromDesktop() {
        requireValidationPackage()
        val app = app()
        val fingerprint = fingerprint()
        val pairPort = requiredPort("pcPairPort")
        val retrievalPort = requiredPort("pcRetrievalPort")
        cleanupValidationState(app)
        assertEquals(PcLinkLoad.None, app.pcLink.load())
        assertFalse(app.repository.hasVault())

        val endpoint = PcEndpoint(ENDPOINT_HOST, pairPort)
        val wrongPin = "0".repeat(64)
        assertNotEquals(fingerprint, wrongPin)
        assertThrows(PcLinkException::class.java) {
            app.pcLink.startPairing(
                endpoint,
                wrongPin,
                PHONE_LABEL,
                PAIRING_CODE.toByteArray(Charsets.US_ASCII),
            )
        }
        assertEquals(PcLinkLoad.None, app.pcLink.load())
        assertTrue(
            keyStore().aliases().toList().none { it.startsWith(PcLinkAliases.SIGNING_PREFIX) },
        )

        val attempt = app.pcLink.startPairing(
            endpoint,
            fingerprint,
            PHONE_LABEL,
            PAIRING_CODE.toByteArray(Charsets.US_ASCII),
        )
        val confirmed = awaitConfirmed(app, attempt)
        val record = finishCommit(app, app.pcLink.completePairing(attempt, confirmed.issued))
        assertTrue(record.active)
        assertEquals(EXPECTED_VAULT_ID, record.vaultId)
        assertEquals(fingerprint, record.desktopPin)
        assertEquals(ENDPOINT_HOST, record.host)
        assertEquals(pairPort, record.pairingPort)
        assertEquals(retrievalPort, record.retrievalPort)

        val candidate = app.pcLink.retrieve(record)
        assertEquals(EXPECTED_SNAPSHOT_BYTES, candidate.sizeBytes)
        assertEquals(EXPECTED_VAULT_ID, candidate.expectedVaultId)
        assertEquals(record.linkId, candidate.linkId)

        val password = FIXTURE_PASSWORD.toByteArray()
        try {
            val imported = app.pcLink.importFirst(
                record,
                candidate,
                password.copyOf(),
                candidate.authority,
            )
            assertTrue(imported.imported.vaultName.isNotEmpty())
            assertTrue(app.repository.hasVault())
            app.sessions.unlock(app.repository.vaultPath, password.copyOf())
            val status = app.sessions.withSession(touch = false) { it.backupStatus() }
            assertTrue(status.baselineKnown)
            assertEquals(3UL, status.revision)
            assertEquals(10, status.itemCount)
            assertFalse(status.changedOnPhone)
            assertEquals(10, app.sessions.withSession(touch = false) { it.items(null).size })

            val persisted = (app.pcLink.load() as PcLinkLoad.Linked).record
            assertNotNull(persisted.lastRetrievedAt)
            assertTrue(persisted.lastRetrievedAt!! > 0L)

            val key = keyStore().getKey(persisted.signingKeyAlias, null) as PrivateKey
            assertNull(key.encoded)
            assertEquals("EC", key.algorithm)

            val linkFile = File(context.noBackupFilesDir, "pc-link/link.bin")
            assertTrue(linkFile.isFile)
            assertTrue(
                linkFile.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath),
            )
            assertEquals(
                PosixFilePermissions.fromString("rw-------"),
                Files.getPosixFilePermissions(linkFile.toPath()),
            )
            val linkText = linkFile.readBytes().toString(Charsets.ISO_8859_1)
            assertFalse(linkText.contains(FIXTURE_PASSWORD))
            assertFalse(linkText.contains(PAIRING_CODE))
            assertFalse(linkText.contains(PHONE_LABEL))
            assertFalse(linkText.contains(EXPECTED_VAULT_ID))
            assertFalse(linkText.contains(fingerprint))
        } finally {
            password.fill(0)
            app.sessions.lock()
        }
    }

    @Test(timeout = 120_000)
    fun refreshAndRevokeAfterReopen() {
        requireValidationPackage()
        val app = app()
        assertTrue(app.repository.hasVault())
        var record = (app.pcLink.load() as? PcLinkLoad.Linked)?.record
            ?: throw AssertionError("The remembered PC link is missing")
        assertTrue(record.active)
        assertEquals(EXPECTED_VAULT_ID, record.vaultId)

        if (InstrumentationRegistry.getArguments().containsKey("pcRetrievalPort")) {
            val original = record
            record = app.pcLink.updateEndpoint(
                record,
                PcEndpoint(ENDPOINT_HOST, requiredPort("pcRetrievalPort")),
            )
            assertEquals(original.linkId, record.linkId)
            assertEquals(original.desktopPin, record.desktopPin)
            assertEquals(original.signingKeyAlias, record.signingKeyAlias)
        }

        val password = FIXTURE_PASSWORD.toByteArray()
        try {
            app.sessions.unlock(app.repository.vaultPath, password.copyOf())
            val item = app.sessions.withSession(touch = false) {
                it.items(null).firstOrNull()
            } ?: throw AssertionError("The imported fixture has no items")
            app.sessions.withSession { it.setFavourite(item.id, !item.favourite) }

            val changedStatus = app.sessions.withSession(touch = false) { it.backupStatus() }
            assertTrue(changedStatus.changedOnPhone)
            assertTrue(changedStatus.revision > 3UL)
            val phoneBytes = File(app.repository.vaultPath).readBytes()

            val candidate = app.pcLink.retrieve(record)
            assertEquals(EXPECTED_SNAPSHOT_BYTES, candidate.sizeBytes)
            val authentication = app.pcLink.inspectCandidate(
                record,
                candidate,
                password.copyOf(),
                candidate.authority,
            )
            val inspection = authentication.inspection
            assertEquals(ReplaceCase.SameVaultChangedOnPhone, inspection.case)
            assertTrue(inspection.sameVault)
            assertTrue(inspection.changedOnPhone)
            assertTrue(inspection.backupIsOlder)
            assertEquals(3UL, inspection.backupRevision)
            assertTrue(inspection.phoneRevision > inspection.backupRevision)
            assertArrayEquals(phoneBytes, File(app.repository.vaultPath).readBytes())

            val outcome = app.pcLink.replaceCandidate(candidate, inspection, candidate.authority)
            assertTrue(outcome.safetyCopy.isNotEmpty())
            val safetyCopy = File(
                File(app.repository.vaultPath).parentFile,
                "backups/${outcome.safetyCopy}",
            )
            assertTrue(safetyCopy.isFile)
            assertArrayEquals(phoneBytes, safetyCopy.readBytes())

            app.sessions.lock()
            assertFalse(app.sessions.isUnlocked())
            app.sessions.unlock(app.repository.vaultPath, password.copyOf())
            val baseline = app.sessions.withSession(touch = false) { it.backupStatus() }
            assertTrue(baseline.baselineKnown)
            assertEquals(3UL, baseline.revision)
            assertEquals(10, baseline.itemCount)
            assertFalse(baseline.changedOnPhone)
            assertEquals(10, app.sessions.withSession(touch = false) { it.items(null).size })

            val current = (app.pcLink.load() as? PcLinkLoad.Linked)?.record
                ?: throw AssertionError("The remembered PC link is missing after replacement")
            val forget = app.pcLink.forget(current, remote = true)
            assertTrue(forget.remoteAttempted)
            assertTrue(forget.remoteConfirmed)
            assertTrue(forget.localRemoved)
            assertEquals(PcLinkLoad.None, app.pcLink.load())
            assertFalse(File(context.noBackupFilesDir, "pc-link/link.bin").exists())
            val store = keyStore()
            assertFalse(store.containsAlias(current.signingKeyAlias))
            assertFalse(store.containsAlias(PcLinkAliases.STORE))
            assertTrue(File(app.repository.vaultPath).isFile)
        } finally {
            password.fill(0)
            app.sessions.lock()
        }
    }

    private companion object {
        const val VALIDATION_PACKAGE = "app.usesesame.passwords.pclinkvalidation"
        const val ENDPOINT_HOST = "10.0.2.2"
        const val PHONE_LABEL = "Sesame test phone"
        const val PAIRING_CODE = "ABCDEFGHJK"
        const val FIXTURE_PASSWORD = "fictional-otter-meadow-42"
        const val EXPECTED_VAULT_ID = "629onBLQlMmpPc4H"
        const val EXPECTED_SNAPSHOT_BYTES = 22_560L
        const val PAIRING_TIMEOUT_MS = 60_000L
        const val COMMIT_TIMEOUT_MS = 15_000L
        const val POLL_INTERVAL_MS = 500L
    }
}

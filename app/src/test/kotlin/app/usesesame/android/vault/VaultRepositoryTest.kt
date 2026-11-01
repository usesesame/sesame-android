package app.usesesame.android.vault

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VaultRepositoryTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val engine = FakeVaultEngine()

    private fun repository(maxBytes: Long = 1024) =
        VaultRepository(folder.root.resolve("vault"), engine, maxBytes)

    private class EndlessZeros : InputStream() {
        var served = 0L
        override fun read(): Int {
            served += 1
            return 0
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            buffer.fill(0, offset, offset + length)
            served += length
            return length
        }
    }

    @Test
    fun importPassesBytesPasswordAndDestinationToTheEngine() {
        val repository = repository()
        val data = ByteArray(300) { it.toByte() }
        val result = repository.importFrom(ByteArrayInputStream(data), "pw".toByteArray())
        val call = engine.imports.single()
        assertArrayEquals(data, call.source)
        assertArrayEquals("pw".toByteArray(), call.password)
        assertEquals(repository.vaultPath, call.destination)
        assertTrue(repository.vaultPath.endsWith("/vault/vault.sesame"))
        assertEquals("Example vault", result.vaultName)
    }

    @Test
    fun importWipesThePasswordAfterTheCall() {
        val password = "secret".toByteArray()
        repository().importFrom(ByteArrayInputStream(ByteArray(10)), password)
        assertArrayEquals(ByteArray(password.size), password)
    }

    @Test
    fun importCreatesAnOwnerOnlyDirectory() {
        val repository = repository()
        repository.importFrom(ByteArrayInputStream(ByteArray(10)), "pw".toByteArray())
        val directory = folder.root.resolve("vault").toPath()
        assertEquals("rwx------", PosixFilePermissions.toString(Files.getPosixFilePermissions(directory)))
    }

    @Test
    fun fileExactlyAtTheLimitIsAccepted() {
        repository(1024).importFrom(ByteArrayInputStream(ByteArray(1024)), "pw".toByteArray())
        assertEquals(1024, engine.imports.single().source.size)
    }

    @Test
    fun fileOneByteOverTheLimitIsRefusedWithoutCallingTheEngine() {
        val password = "pw".toByteArray()
        try {
            repository(1024).importFrom(ByteArrayInputStream(ByteArray(1025)), password)
            fail("expected a refusal")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.TooLarge, error.kind)
        }
        assertTrue(engine.imports.isEmpty())
        assertArrayEquals(ByteArray(password.size), password)
    }

    @Test
    fun endlessStreamStopsReadingJustPastTheLimit() {
        val stream = EndlessZeros()
        try {
            repository(100_000).importFrom(stream, "pw".toByteArray())
            fail("expected a refusal")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.TooLarge, error.kind)
        }
        assertTrue(stream.served <= 100_000 + 64 * 1024)
        assertTrue(engine.imports.isEmpty())
    }

    @Test
    fun readFailureBecomesAStorageError() {
        val broken = object : InputStream() {
            override fun read(): Int = throw IOException("broken")
        }
        try {
            repository().importFrom(broken, "pw".toByteArray())
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.StorageFailed, error.kind)
        }
        assertTrue(engine.imports.isEmpty())
    }

    @Test
    fun engineFailurePropagatesAndLeavesNoVault() {
        engine.importFailure = VaultException(VaultErrorKind.UnlockFailed)
        val repository = repository()
        try {
            repository.importFrom(ByteArrayInputStream(ByteArray(10)), "pw".toByteArray())
            fail("expected a failure")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.UnlockFailed, error.kind)
        }
        assertFalse(repository.hasVault())
    }

    @Test
    fun hasVaultSeesTheFileTheEngineWrote() {
        val repository = repository()
        assertFalse(repository.hasVault())
        val directory = folder.root.resolve("vault")
        directory.mkdirs()
        directory.resolve("vault.sesame").writeBytes(ByteArray(3))
        assertTrue(repository.hasVault())
    }

    @Test
    fun readBoundedReturnsAllBytesOfASmallStream() {
        val data = ByteArray(200_000) { (it % 251).toByte() }
        assertArrayEquals(data, readBounded(ByteArrayInputStream(data), 1_000_000))
    }

    @Test
    fun createPassesTheNamePasswordAndDestinationAndWipesThePassword() {
        val repository = repository()
        val password = "fictional-otter-meadow-42".toByteArray()
        val created = repository.createVault("Fictional phone vault", password)
        val call = engine.creations.single()
        assertEquals("Fictional phone vault", call.name)
        assertEquals(repository.vaultPath, call.destination)
        assertArrayEquals("fictional-otter-meadow-42".toByteArray(), call.password)
        assertArrayEquals(ByteArray(password.size), password)
        assertEquals(SETUP_KIT, String(created.recoveryKit))
        assertTrue(folder.root.resolve("vault").isDirectory)
    }

    @Test
    fun createWipesThePasswordWhenTheEngineRefuses() {
        engine.createFailure = VaultException(VaultErrorKind.DestinationExists)
        val password = "fictional-otter-meadow-42".toByteArray()
        try {
            repository().createVault("Fictional phone vault", password)
            fail("expected a refusal")
        } catch (error: VaultException) {
            assertEquals(VaultErrorKind.DestinationExists, error.kind)
        }
        assertArrayEquals(ByteArray(password.size), password)
    }
}

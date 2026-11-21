package app.usesesame.android.sync

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import uniffi.sesame_mobile.SyncHttpRequest as RustHttpRequest
import uniffi.sesame_mobile.SyncHttpHeader as RustHttpHeader
import uniffi.sesame_mobile.SyncProtectionException as UniFfiProtectionException
import uniffi.sesame_mobile.SyncTransportException

class SyncAdaptersTest {
    @Test
    fun theTransportAdapterCarriesTheMethodUrlHeadersAndBody() {
        var seen: SyncHttpRequest? = null
        val adapter = UniFfiSyncTransport(
            object : SyncHttp {
                override fun execute(request: SyncHttpRequest): SyncHttpResponse {
                    seen = request
                    return SyncHttpResponse(201, mapOf("content-type" to "application/json"), byteArrayOf(7, 8))
                }
            },
        )
        val response = adapter.execute(
            RustHttpRequest(
                method = "POST",
                url = "https://api.usesesame.app/v1/desktop/link",
                headers = listOf(RustHttpHeader("Content-Type", "application/json")),
                body = byteArrayOf(1, 2, 3),
                maxResponseBytes = 4096,
            ),
        )
        assertEquals("POST", seen?.method)
        assertEquals("https://api.usesesame.app/v1/desktop/link", seen?.url)
        assertEquals("Content-Type", seen?.headers?.single()?.name)
        assertArrayEquals(byteArrayOf(1, 2, 3), seen?.body)
        assertEquals(4096L, seen?.maxResponseBytes)
        assertEquals(201, response.status)
        assertEquals("application/json", response.headers["content-type"])
        assertArrayEquals(byteArrayOf(7, 8), response.body)
    }

    @Test
    fun theTransportAdapterMapsEachFailure() {
        val cases = mapOf<SyncHttpException, Class<out SyncTransportException>>(
            SyncHttpException.Offline() to SyncTransportException.Offline::class.java,
            SyncHttpException.Timeout() to SyncTransportException.Timeout::class.java,
            SyncHttpException.TooLarge(1) to SyncTransportException.TooLarge::class.java,
            SyncHttpException.Refused() to SyncTransportException.Refused::class.java,
            SyncHttpException.TlsFailure() to SyncTransportException.Tls::class.java,
            SyncHttpException.InvalidRequest("bad") to SyncTransportException.InvalidRequest::class.java,
            SyncHttpException.InsecureUrl("bad") to SyncTransportException.InvalidRequest::class.java,
        )
        cases.forEach { (failure, expected) ->
            val adapter = UniFfiSyncTransport(
                object : SyncHttp {
                    override fun execute(request: SyncHttpRequest): SyncHttpResponse = throw failure
                },
            )
            val thrown = assertThrows(SyncTransportException::class.java) {
                adapter.execute(
                    RustHttpRequest("GET", "https://example.test", emptyList(), null, 1024),
                )
            }
            assertEquals(expected, thrown.javaClass)
        }
    }

    @Test
    fun anInvalidatedKeystoreKeyStaysDistinct() {
        val adapter = UniFfiSyncDeviceProtector(FailingProtector(SyncProtectionException.KeyInvalidated()))
        val thrown = assertThrows(UniFfiProtectionException::class.java) {
            adapter.ensureAvailable()
        }
        assertTrue(thrown is UniFfiProtectionException.KeyInvalidated)
    }

    @Test
    fun aKeyThatCannotBeMadeIsReportedAsUnavailable() {
        val adapter = UniFfiSyncDeviceProtector(FailingProtector(SyncProtectionException.Unavailable()))
        val thrown = assertThrows(UniFfiProtectionException::class.java) {
            adapter.createKey()
        }
        assertTrue(thrown is UniFfiProtectionException.Unavailable)
    }

    @Test
    fun tamperedProtectionStaysDistinct() {
        val adapter = UniFfiSyncDeviceProtector(FailingProtector(SyncProtectionException.Tampered()))
        val thrown = assertThrows(UniFfiProtectionException::class.java) {
            adapter.unprotect(byteArrayOf(1))
        }
        assertTrue(thrown is UniFfiProtectionException.Tampered)
    }

    @Test
    fun anUnavailableKeystoreIsNotReportedAsALostKey() {
        val adapter = UniFfiSyncDeviceProtector(FailingProtector(SyncProtectionException.Unavailable()))
        val thrown = assertThrows(UniFfiProtectionException::class.java) {
            adapter.protect(byteArrayOf(1))
        }
        assertTrue(thrown is UniFfiProtectionException.Unavailable)
    }

    private class FailingProtector(private val failure: SyncProtectionException) : DeviceProtector {
        override fun protect(plaintext: ByteArray): ByteArray = throw failure

        override fun unprotect(blob: ByteArray): ByteArray = throw failure

        override fun ensureAvailable(): Unit = throw failure

        override fun createKey(): Unit = throw failure

        override fun deleteKey(): Boolean = throw failure
    }
}

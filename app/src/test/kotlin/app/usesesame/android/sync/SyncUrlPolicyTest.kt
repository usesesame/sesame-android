package app.usesesame.android.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.URL

class SyncUrlPolicyTest {
    @Test
    fun httpsIsAcceptedForAnyHost() {
        val url = SyncUrlPolicy.parse("https://sync.example.test/v1/sync?since=0", allowLoopback = false)
        assertEquals("sync.example.test", url.host)
        assertEquals("/v1/sync", url.path)
        assertEquals("since=0", url.query)
    }

    @Test
    fun httpsToLoopbackIsAccepted() {
        val url = SyncUrlPolicy.parse("https://[::1]:8443/v1/sync", allowLoopback = false)
        assertEquals("[::1]", url.host)
    }

    @Test
    fun httpToANonLoopbackHostIsRejected() {
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            SyncUrlPolicy.parse("http://sync.example.test/v1/sync", allowLoopback = true)
        }
    }

    @Test
    fun httpLoopbackIsRejectedWhenTheFlagIsOff() {
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            SyncUrlPolicy.parse("http://127.0.0.1:8080/v1/sync", allowLoopback = false)
        }
    }

    @Test
    fun httpLoopbackIsAcceptedWhenTheFlagIsOn() {
        listOf(
            "http://127.0.0.1:8080/v1/sync",
            "http://localhost:8080/v1/sync",
            "http://127.10.20.30/v1/sync",
            "http://[::1]:8080/v1/sync",
        ).forEach { raw ->
            val url = SyncUrlPolicy.parse(raw, allowLoopback = true)
            assertEquals("/v1/sync", url.path)
        }
    }

    @Test
    fun aLookalikeLoopbackNameIsRejected() {
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            SyncUrlPolicy.parse("http://127.0.0.1.example.test/v1/sync", allowLoopback = true)
        }
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            SyncUrlPolicy.parse("http://localhost.example.test/v1/sync", allowLoopback = true)
        }
    }

    @Test
    fun aPrivateButNonLoopbackAddressIsRejectedOverHttp() {
        assertThrows(SyncHttpException.InsecureUrl::class.java) {
            SyncUrlPolicy.parse("http://10.0.0.5/v1/sync", allowLoopback = true)
        }
    }

    @Test
    fun otherSchemesAreRejected() {
        listOf(
            "ftp://sync.example.test/v1/sync",
            "file:///tmp/fictional",
            "ws://sync.example.test/v1/sync",
        ).forEach { raw ->
            assertThrows(SyncHttpException.InsecureUrl::class.java) {
                SyncUrlPolicy.parse(raw, allowLoopback = true)
            }
        }
    }

    @Test
    fun credentialsAndFragmentsAreRejected() {
        listOf(
            "https://user:password@sync.example.test/v1/sync",
            "https://sync.example.test/v1/sync#fragment",
        ).forEach { raw ->
            assertThrows(SyncHttpException.InvalidRequest::class.java) {
                SyncUrlPolicy.parse(raw, allowLoopback = false)
            }
        }
    }

    @Test
    fun malformedAndRelativeUrlsAreRejected() {
        listOf(
            "not a url",
            "/v1/sync",
            "https:///v1/sync",
            "https://sync.example.test:0/v1/sync",
            "https://sync.example.test:70000/v1/sync",
        ).forEach { raw ->
            assertThrows(SyncHttpException.InvalidRequest::class.java) {
                SyncUrlPolicy.parse(raw, allowLoopback = false)
            }
        }
    }

    @Test
    fun theSchemeIsMatchedWithoutCase() {
        val url: URL = SyncUrlPolicy.parse("HTTPS://sync.example.test/v1/sync", allowLoopback = false)
        assertEquals("https", url.protocol)
    }
}

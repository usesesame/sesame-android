package app.usesesame.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorParityTest {
    @Test
    fun detectsDesktopKeyTypes() {
        assertEquals("ed25519-sk", detectSshKeyType("sk-ssh-ed25519@openssh.com fictional", ""))
        assertEquals("ecdsa-sk", detectSshKeyType("sk-ecdsa-sha2-nistp256@openssh.com fictional", ""))
        assertEquals("ed25519", detectSshKeyType(" ssh-ed25519 fictional", ""))
        assertEquals("ecdsa", detectSshKeyType("ecdsa-sha2-nistp256 fictional", ""))
        assertEquals("rsa", detectSshKeyType("ssh-rsa fictional", ""))
        assertEquals("dsa", detectSshKeyType("ssh-dss fictional", ""))
        assertEquals("rsa", detectSshKeyType("unknown", "-----BEGIN RSA PRIVATE KEY-----"))
        assertEquals("ecdsa", detectSshKeyType("", "-----BEGIN EC PRIVATE KEY-----"))
        assertEquals("dsa", detectSshKeyType("", "-----BEGIN DSA PRIVATE KEY-----"))
        assertNull(detectSshKeyType("unknown", "-----BEGIN OPENSSH PRIVATE KEY-----"))
    }

    @Test
    fun wifiSuggestionsMatchDesktop() {
        assertEquals(listOf("WPA3", "WPA2/WPA3", "WPA2", "WPA", "WEP", "Open"), wifiSecuritySuggestions)
    }
}

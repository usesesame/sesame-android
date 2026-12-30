package app.usesesame.android.ui

import app.usesesame.android.vault.ItemKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorParityTest {
    private fun orderedKeys(kind: ItemKind): List<String> = EditorSpecs.parts(kind).mapNotNull { part ->
        when (part) {
            is EditorPart.Text -> part.key
            is EditorPart.Secret -> part.key
            is EditorPart.Switch -> part.key
            EditorPart.Tags -> "tags"
            EditorPart.Folder -> "folder"
            EditorPart.Totp -> TOTP_KEY
            EditorPart.NoteContent -> CONTENT_KEY
            EditorPart.CustomFields -> "customFields"
            EditorPart.BrowserFillingChoice -> MATCH_RULE_KEY
            is EditorPart.Section -> null
        }
    }

    @Test
    fun loginPutsCredentialsBeforeWebsitesTagsAndFolders() {
        val keys = orderedKeys(ItemKind.Login)
        assertEquals(TITLE_KEY, keys.first())
        assertTrue(keys.indexOf("username") < keys.indexOf("urls"))
        assertTrue(keys.indexOf("email") < keys.indexOf("urls"))
        assertTrue(keys.indexOf(PASSWORD_SLOT) < keys.indexOf("urls"))
        assertTrue(keys.indexOf("url") < keys.indexOf("urls"))
        assertTrue(keys.indexOf("urls") < keys.indexOf("tags"))
        assertTrue(keys.indexOf("tags") < keys.indexOf("folder"))
        assertEquals(
            listOf(
                TITLE_KEY,
                "username",
                "email",
                PASSWORD_SLOT,
                TOTP_KEY,
                "url",
                URLS_KEY,
                MATCH_RULE_KEY,
                RECOVERY_SWITCH_KEY,
                BACKUP_CODES_SLOT,
                "recoveryEmail",
                "recoveryPhone",
                NOTES_FIELD_KEY,
                "tags",
                "folder",
            ),
            keys,
        )
    }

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

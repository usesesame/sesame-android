package app.usesesame.android.ui

import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemField
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.SecretSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun detail(
    kind: ItemKind,
    fields: List<ItemField>,
    secrets: List<SecretSlot> = emptyList(),
) = ItemDetail(
    id = "item",
    kind = kind,
    revision = 1u,
    title = "Example",
    favourite = false,
    folderId = null,
    folderName = null,
    tags = emptyList(),
    createdAt = 0UL,
    updatedAt = 0UL,
    fields = fields,
    secrets = secrets,
    hasTotp = false,
)

private fun field(key: String, value: String, label: String = "") = ItemField(key, label, value)

private fun slot(key: String, filled: Boolean = true, label: String = "") = SecretSlot(key, label, filled)

private fun DetailLayout.summary() = rows.map { row ->
    when (row) {
        is DetailRow.Plain -> "${row.label}=${row.value}"
        is DetailRow.Secret -> "${row.label}=secret"
    }
}

class DetailLayoutTest {
    @Test
    fun aLoginShowsItsCustomFieldsInTheirOwnSectionWithSecretsHidden() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.Login,
                listOf(
                    field("username", "ada"),
                    field("field:1", "fictional-member-77", "Member number"),
                    field("field:0", "fictional-pin-hint", ""),
                ),
                listOf(slot("password"), slot("field:2", label = "Door code"), slot("field:3", filled = false)),
            ),
        )
        val custom = layout.custom.map { row ->
            when (row) {
                is DetailRow.Plain -> "${row.key}:${row.label}=${row.value}"
                is DetailRow.Secret -> "${row.key}:${row.label}=secret"
            }
        }
        assertEquals(
            listOf(
                "field:0:Field 1=fictional-pin-hint",
                "field:1:Member number=fictional-member-77",
                "field:2:Door code=secret",
            ),
            custom,
        )
        assertFalse(layout.rows.any { it.key.startsWith("field:") })
        assertTrue(layout.legacy.isEmpty())
    }

    @Test
    fun aCustomRecordKeepsItsFieldsInTheMainRows() {
        val layout = DetailLayouts.of(
            detail(ItemKind.CustomRecord, listOf(field("field:0", "value", "Label"))),
        )
        assertEquals(listOf("Label=value"), layout.summary())
        assertTrue(layout.custom.isEmpty())
    }

    @Test
    fun aCardFollowsTheDesktopOrderAndMergesTheExpiry() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.Card,
                listOf(
                    field("brand", "Fictional Visa"),
                    field("expiryYear", "29"),
                    field("cardholderName", "Ada Example"),
                    field("expiryMonth", "04"),
                    field("notes", "Spare card"),
                ),
                listOf(slot("securityCode"), slot("number")),
            ),
        )
        assertEquals(
            listOf(
                "Cardholder=Ada Example",
                "Card number=secret",
                "Expiry=04/29",
                "Security code=secret",
                "Brand=Fictional Visa",
            ),
            layout.summary(),
        )
        assertEquals("Spare card", layout.notes)
        assertTrue(layout.blocks.isEmpty())
    }

    @Test
    fun anEmptySlotIsNotShown() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.Card,
                listOf(field("cardholderName", "Ada Example")),
                listOf(slot("number"), slot("securityCode", filled = false)),
            ),
        )
        assertEquals(listOf("Cardholder=Ada Example", "Card number=secret"), layout.summary())
    }

    @Test
    fun aLoginListsItsCredentialsAndLabelsTheBackupCodeCount() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.Login,
                listOf(
                    field("notes", "Recovery is in the drawer"),
                    field("backupCodeCount", "2"),
                    field("url", "https://login.example.test"),
                    field("username", "ada"),
                    field("recoveryNotApplicable", "true"),
                ),
                listOf(slot("backupCodes"), slot("password")),
            ),
        )
        assertEquals(
            listOf(
                "Username=ada",
                "Password=secret",
                "Website=https://login.example.test",
                "Recovery=Not applicable",
                "Backup codes (2 saved)=secret",
            ),
            layout.summary(),
        )
        assertEquals("Recovery is in the drawer", layout.notes)
    }

    @Test
    fun aKeyPutsItsLongValuesInBlocks() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.SshKey,
                listOf(field("keyType", "ed25519"), field("publicKey", "ssh-ed25519 AAAA")),
                listOf(slot("privateKey"), slot("passphrase")),
            ),
        )
        assertEquals(listOf("Key type=ed25519", "Passphrase=secret"), layout.summary())
        assertEquals(listOf("Public key", "Private key"), layout.blocks.map { it.label })
        assertTrue(layout.blocks[0] is DetailRow.Plain)
        assertTrue(layout.blocks[1] is DetailRow.Secret)
    }

    @Test
    fun anOpenNoteShowsItsContentAndALockedNoteShowsASecretBlock() {
        val open = DetailLayouts.of(detail(ItemKind.SecureNote, listOf(field("content", "Plant tulips"))))
        assertTrue(open.blocks.single() is DetailRow.Plain)
        val locked = DetailLayouts.of(
            detail(ItemKind.SecureNote, emptyList(), listOf(slot("content"))),
        )
        assertTrue(locked.blocks.single() is DetailRow.Secret)
        assertEquals("Content", locked.blocks.single().label)
    }

    @Test
    fun aCustomRecordKeepsItsFieldsInTheirStoredOrderWithTheirOwnLabels() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.CustomRecord,
                listOf(
                    field("field:0", "Row 4", "Locker row"),
                    field("field:2", "Top shelf", ""),
                    field("notes", "Combination written down"),
                ),
                listOf(slot("field:1", label = "Spare code")),
            ),
        )
        assertEquals(
            listOf("Locker row=Row 4", "Spare code=secret", "Field 3=Top shelf"),
            layout.summary(),
        )
        assertEquals("Combination written down", layout.notes)
    }

    @Test
    fun legacyFieldsGoToTheirOwnSectionInTheirStoredOrder() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.Identity,
                listOf(field("fullName", "Ada Example"), field("legacy:1", "Old value", "Old field")),
                listOf(slot("legacy:0", label = "Old PIN")),
            ),
        )
        assertEquals(listOf("Full name=Ada Example"), layout.summary())
        assertEquals(listOf("Old PIN", "Old field"), layout.legacy.map { it.label })
        assertTrue(layout.legacy[0] is DetailRow.Secret)
    }

    @Test
    fun aDocumentShowsItsAttachmentCountAndNeverAFileName() {
        val layout = DetailLayouts.of(
            detail(
                ItemKind.Document,
                listOf(field("documentType", "Residence card"), field("attachmentCount", "1")),
                listOf(slot("documentNumber")),
            ),
        )
        assertEquals(
            listOf("Type=Residence card", "Number=secret", "Attachments=1"),
            layout.summary(),
        )
        assertNull(layout.notes)
    }

    @Test
    fun everyKindHasALayoutForAnEmptyDetail() {
        ItemKind.entries.forEach {
            val layout = DetailLayouts.of(detail(it, emptyList()))
            assertTrue(layout.rows.isEmpty() && layout.blocks.isEmpty() && layout.legacy.isEmpty())
        }
    }

    @Test
    fun additionalWebsitesBecomeOneRowEachWithoutThePrimary() {
        val rows = listOf(
            DetailRow.Plain("url", "Website", "https://mail.example.test"),
            DetailRow.Plain(
                "urls",
                "Additional websites",
                "https://alt.example.test\n https://mail.example.test \n\nhttps://second.example.test",
            ),
        )
        val additional = expandWebsiteRows(rows)
            .filter { it.key == "urls" }
            .map { (it as DetailRow.Plain).value }
        assertEquals(listOf("https://alt.example.test", "https://second.example.test"), additional)
    }

    @Test
    fun onlyHttpAndHttpsWebsitesOpen() {
        assertTrue(isHttpWebsite("https://mail.example.test"))
        assertTrue(isHttpWebsite(" HTTP://mail.example.test "))
        assertFalse(isHttpWebsite("javascript:alert(1)"))
        assertFalse(isHttpWebsite("mailto:river@example.test"))
        assertFalse(isHttpWebsite(""))
    }

    @Test
    fun codesAreGroupedForReading() {
        assertEquals("123 456", formatCode("123456"))
        assertEquals("1234 5678", formatCode("12345678"))
        assertEquals("12345", formatCode("12345"))
    }
}

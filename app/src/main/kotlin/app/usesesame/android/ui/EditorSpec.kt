package app.usesesame.android.ui

import app.usesesame.android.vault.ItemKind

enum class TextEntry { Plain, Email, Phone, Url, Number }

sealed interface EditorPart {
    class Text(
        val key: String,
        val label: String,
        val maxLength: Int,
        val hint: String? = null,
        val entry: TextEntry = TextEntry.Plain,
        val multiline: Boolean = false,
        val monospace: Boolean = false,
    ) : EditorPart

    class Secret(
        val key: String,
        val label: String,
        val maxLength: Int,
        val hint: String? = null,
        val multiline: Boolean = false,
        val generates: Boolean = false,
    ) : EditorPart

    class Switch(val key: String, val label: String, val hint: String?) : EditorPart

    class Section(val label: String, val hint: String?) : EditorPart

    data object Tags : EditorPart

    data object Folder : EditorPart

    data object Totp : EditorPart

    data object BrowserFillingChoice : EditorPart

    data object NoteContent : EditorPart

    data object CustomFields : EditorPart
}

enum class BrowserFilling(val key: String) {
    Exact("exact"),
    Site("site"),
    Never("never"),
}

const val TITLE_KEY = "title"
const val TOTP_KEY = "totp"
const val CONTENT_KEY = "content"
const val NOTES_FIELD_KEY = "notes"
const val RECOVERY_SWITCH_KEY = "recoveryNotApplicable"
const val BACKUP_CODES_SLOT = "backupCodes"
const val PASSWORD_SLOT = "password"
const val URLS_KEY = "urls"
const val MATCH_RULE_KEY = "matchRule"
const val MAX_TITLE_LENGTH = 160
const val MAX_TAGS_LENGTH = 500
const val MAX_NOTE_LENGTH = 4_000
const val MAX_CUSTOM_LABEL_LENGTH = 160
const val MAX_CUSTOM_VALUE_LENGTH = 4_000
const val MAX_CUSTOM_FIELDS = 50

object EditorSpecs {
    fun parts(kind: ItemKind): List<EditorPart> {
        val title = EditorPart.Text(TITLE_KEY, Copy.titleFieldLabel(kind), MAX_TITLE_LENGTH, null)
        val notes = EditorPart.Text(NOTES_FIELD_KEY, Copy.FIELD_NOTES, MAX_NOTE_LENGTH, multiline = true)
        return when (kind) {
            ItemKind.Login -> listOf(
                title,
                EditorPart.Section(Copy.CREDENTIALS, null),
                EditorPart.Text("username", Copy.FIELD_USERNAME, 2_048, null),
                EditorPart.Text("email", Copy.FIELD_EMAIL, 2_048, Copy.FIELD_EMAIL_HINT, TextEntry.Email),
                EditorPart.Secret(PASSWORD_SLOT, Copy.FIELD_PASSWORD, 8_192, generates = true),
                EditorPart.Totp,
                EditorPart.Section(Copy.WHERE_IT_FILLS, null),
                EditorPart.Text("url", Copy.FIELD_WEBSITE, 2_048, null, TextEntry.Url),
                EditorPart.Text(
                    URLS_KEY,
                    Copy.FIELD_MORE_WEBSITES,
                    100_000,
                    Copy.FIELD_MORE_WEBSITES_HINT,
                    TextEntry.Url,
                    multiline = true,
                ),
                EditorPart.BrowserFillingChoice,
                EditorPart.Section(Copy.SECTION_RECOVERY, null),
                EditorPart.Switch(RECOVERY_SWITCH_KEY, Copy.FIELD_NO_RECOVERY, null),
                EditorPart.Secret(
                    BACKUP_CODES_SLOT,
                    Copy.FIELD_BACKUP_CODES,
                    100_000,
                    Copy.FIELD_BACKUP_CODES_HINT,
                    multiline = true,
                ),
                EditorPart.Text("recoveryEmail", Copy.FIELD_RECOVERY_EMAIL, 2_048, entry = TextEntry.Email),
                EditorPart.Text("recoveryPhone", Copy.FIELD_RECOVERY_PHONE, 2_048, entry = TextEntry.Phone),
                EditorPart.Text(NOTES_FIELD_KEY, Copy.FIELD_NOTES, 20_000, multiline = true),
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.Card -> listOf(
                title,
                EditorPart.Section(Copy.CARD_DETAILS, null),
                EditorPart.Text("cardholderName", Copy.FIELD_CARDHOLDER, 256),
                EditorPart.Secret("number", Copy.FIELD_CARD_NUMBER, 32),
                EditorPart.Text("expiryMonth", Copy.FIELD_EXPIRY_MONTH, 2, Copy.FIELD_EXPIRY_MONTH_HINT, TextEntry.Number),
                EditorPart.Text("expiryYear", Copy.FIELD_EXPIRY_YEAR, 4, Copy.FIELD_EXPIRY_YEAR_HINT, TextEntry.Number),
                EditorPart.Secret("securityCode", Copy.FIELD_SECURITY_CODE, 4),
                EditorPart.Text("brand", Copy.FIELD_NETWORK, 64),
                notes,
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.Identity -> listOf(
                title,
                EditorPart.Section(Copy.IDENTITY, null),
                EditorPart.Text("fullName", Copy.FIELD_FULL_NAME, 256),
                EditorPart.Text("email", Copy.FIELD_EMAIL, 320, entry = TextEntry.Email),
                EditorPart.Text("phone", Copy.FIELD_PHONE, 64, entry = TextEntry.Phone),
                EditorPart.Section(Copy.SECTION_ADDRESS, null),
                EditorPart.Text("addressLine1", Copy.FIELD_ADDRESS_1, 256),
                EditorPart.Text("addressLine2", Copy.FIELD_ADDRESS_2, 256),
                EditorPart.Text("city", Copy.FIELD_CITY, 128),
                EditorPart.Text("region", Copy.FIELD_REGION, 128, Copy.FIELD_REGION_HINT),
                EditorPart.Text("postalCode", Copy.FIELD_POSTAL_CODE, 32),
                EditorPart.Text("country", Copy.FIELD_COUNTRY, 128),
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.SecureNote -> listOf(
                title,
                EditorPart.NoteContent,
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.WifiNetwork -> listOf(
                title,
                EditorPart.Section(Copy.NETWORK, null),
                EditorPart.Text("ssid", Copy.FIELD_SSID, 64),
                EditorPart.Secret(PASSWORD_SLOT, Copy.FIELD_PASSWORD, 256),
                EditorPart.Text("securityType", Copy.FIELD_SECURITY_TYPE, 32, null),
                notes,
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.SshKey -> listOf(
                title,
                EditorPart.Section(Copy.KEY_DETAILS, null),
                EditorPart.Text("keyType", Copy.FIELD_KEY_TYPE, 32, Copy.FIELD_KEY_TYPE_HINT),
                EditorPart.Secret("privateKey", Copy.FIELD_PRIVATE_KEY, 16_000, multiline = true),
                EditorPart.Text("publicKey", Copy.FIELD_PUBLIC_KEY, 4_000, multiline = true, monospace = true),
                EditorPart.Secret("passphrase", Copy.FIELD_PASSPHRASE, 256),
                notes,
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.SoftwareLicense -> listOf(
                title,
                EditorPart.Section(Copy.LICENCE_DETAILS, null),
                EditorPart.Text("productName", Copy.FIELD_PRODUCT, 256),
                EditorPart.Secret("licenseKey", Copy.FIELD_LICENCE_KEY, 512),
                EditorPart.Text("purchasedFrom", Copy.FIELD_PURCHASED_FROM, 256),
                EditorPart.Text("purchaseDate", Copy.FIELD_PURCHASE_DATE, 32),
                notes,
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.Document -> listOf(
                title,
                EditorPart.Section(Copy.DOCUMENT_DETAILS, null),
                EditorPart.Text("documentType", Copy.FIELD_DOCUMENT_TYPE, 64, Copy.FIELD_DOCUMENT_TYPE_HINT),
                EditorPart.Secret("documentNumber", Copy.FIELD_DOCUMENT_NUMBER, 128),
                EditorPart.Text("issuingAuthority", Copy.FIELD_ISSUER, 256),
                EditorPart.Text("issueDate", Copy.FIELD_ISSUE_DATE, 32),
                EditorPart.Text("expiryDate", Copy.FIELD_EXPIRY_DATE, 32),
                notes,
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
            ItemKind.CustomRecord -> listOf(
                title,
                EditorPart.CustomFields,
                notes,
                EditorPart.Section(Copy.ORGANIZATION, null),
                EditorPart.Tags,
                EditorPart.Folder,
            )
        }
    }

    fun textParts(kind: ItemKind): List<EditorPart.Text> = parts(kind).filterIsInstance<EditorPart.Text>()

    fun secretParts(kind: ItemKind): List<EditorPart.Secret> = parts(kind).filterIsInstance<EditorPart.Secret>()
}

val editableKinds: Set<ItemKind> = ItemKind.entries.toSet()

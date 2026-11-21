package app.usesesame.android.ui

import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemKind

sealed interface DetailRow {
    val key: String
    val label: String

    class Plain(override val key: String, override val label: String, val value: String) : DetailRow

    class Secret(override val key: String, override val label: String) : DetailRow
}

class DetailLayout(
    val rows: List<DetailRow>,
    val blocks: List<DetailRow>,
    val notes: String?,
    val legacy: List<DetailRow>,
    val custom: List<DetailRow> = emptyList(),
)

internal fun expandWebsiteRows(rows: List<DetailRow>): List<DetailRow> {
    val primary = (rows.firstOrNull { it.key == WEBSITE_KEY } as? DetailRow.Plain)?.value?.trim()
    return rows.flatMap { row ->
        if (row is DetailRow.Plain && row.key == MORE_WEBSITES_KEY) {
            row.value
                .split('\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != primary }
                .map { DetailRow.Plain(row.key, row.label, it) }
        } else {
            listOf(row)
        }
    }
}

private const val WEBSITE_KEY = "url"
private const val MORE_WEBSITES_KEY = "urls"

internal fun isHttpWebsite(value: String): Boolean {
    val trimmed = value.trim()
    return trimmed.startsWith("http://", ignoreCase = true) ||
        trimmed.startsWith("https://", ignoreCase = true)
}

enum class DetailCommand { Favourite, Move, History, Attachments, Delete }

fun detailCommands(kind: ItemKind): List<DetailCommand> = buildList {
    add(DetailCommand.Favourite)
    add(DetailCommand.Move)
    add(DetailCommand.History)
    if (kind == ItemKind.Document) add(DetailCommand.Attachments)
    add(DetailCommand.Delete)
}

private const val NOTES_KEY = "notes"
private const val LEGACY_PREFIX = "legacy:"
private const val CUSTOM_PREFIX = "field:"
private const val EXPIRY_KEY = "expiry"
private const val BACKUP_CODES_KEY = "backupCodes"
private const val BACKUP_CODE_COUNT_KEY = "backupCodeCount"
private const val NOT_APPLICABLE_KEY = "recoveryNotApplicable"

private val blockKeys = setOf("content", "publicKey", "privateKey")

private fun rowOrder(kind: ItemKind): List<String> = when (kind) {
    ItemKind.Login -> listOf(
        "username", "email", "password", "url", "urls",
        "recoveryEmail", "recoveryPhone", NOT_APPLICABLE_KEY, BACKUP_CODES_KEY,
    )
    ItemKind.Identity -> listOf(
        "fullName", "email", "phone", "addressLine1", "addressLine2",
        "city", "region", "postalCode", "country",
    )
    ItemKind.SecureNote -> listOf("content")
    ItemKind.Card -> listOf("cardholderName", "number", EXPIRY_KEY, "securityCode", "brand")
    ItemKind.WifiNetwork -> listOf("ssid", "password", "securityType")
    ItemKind.SshKey -> listOf("keyType", "publicKey", "privateKey", "passphrase")
    ItemKind.SoftwareLicense -> listOf("productName", "licenseKey", "purchasedFrom", "purchaseDate")
    ItemKind.Document -> listOf(
        "documentType", "documentNumber", "issuingAuthority", "issueDate", "expiryDate", "attachmentCount",
    )
    ItemKind.CustomRecord -> emptyList()
}

object DetailLayouts {
    fun of(detail: ItemDetail): DetailLayout {
        val fields = detail.fields.associateBy { it.key }
        val filled = detail.secrets.filter { it.filled }.associateBy { it.key }

        fun rowFor(key: String): DetailRow? {
            if (key == EXPIRY_KEY) {
                val expiry = listOf("expiryMonth", "expiryYear")
                    .mapNotNull { fields[it]?.value }
                    .joinToString("/")
                return expiry.takeIf { it.isNotEmpty() }
                    ?.let { DetailRow.Plain(key, Copy.fieldLabel(key), it) }
            }
            fields[key]?.let { field ->
                val label = when {
                    key.startsWith(CUSTOM_PREFIX) -> Copy.customFieldLabel(field.label, key)
                    key.startsWith(LEGACY_PREFIX) -> Copy.legacyFieldLabel(field.label)
                    else -> Copy.fieldLabel(key)
                }
                val value = if (key == NOT_APPLICABLE_KEY) Copy.NOT_APPLICABLE else field.value
                return DetailRow.Plain(key, label, value)
            }
            filled[key]?.let { slot ->
                val label = when {
                    key.startsWith(CUSTOM_PREFIX) -> Copy.customFieldLabel(slot.label, key)
                    key.startsWith(LEGACY_PREFIX) -> Copy.legacyFieldLabel(slot.label)
                    key == BACKUP_CODES_KEY ->
                        Copy.backupCodes(fields[BACKUP_CODE_COUNT_KEY]?.value?.toIntOrNull())
                    else -> Copy.fieldLabel(key)
                }
                return DetailRow.Secret(key, label)
            }
            return null
        }

        val order = if (detail.kind == ItemKind.CustomRecord) {
            (fields.keys + filled.keys)
                .filter { it.startsWith(CUSTOM_PREFIX) }
                .sortedBy { it.substringAfter(':').toIntOrNull() ?: Int.MAX_VALUE }
        } else {
            rowOrder(detail.kind)
        }
        val ordered = order.mapNotNull(::rowFor)
        fun extraRows(prefix: String) = (fields.keys + filled.keys)
            .filter { it.startsWith(prefix) }
            .sortedBy { it.substringAfter(':').toIntOrNull() ?: Int.MAX_VALUE }
            .mapNotNull(::rowFor)
        return DetailLayout(
            rows = ordered.filter { it.key !in blockKeys },
            blocks = ordered.filter { it.key in blockKeys },
            notes = fields[NOTES_KEY]?.value,
            legacy = extraRows(LEGACY_PREFIX),
            custom = if (detail.kind == ItemKind.CustomRecord) emptyList() else extraRows(CUSTOM_PREFIX),
        )
    }
}

fun formatCode(code: String): String = when (code.length) {
    6 -> "${code.substring(0, 3)} ${code.substring(3)}"
    8 -> "${code.substring(0, 4)} ${code.substring(4)}"
    else -> code
}

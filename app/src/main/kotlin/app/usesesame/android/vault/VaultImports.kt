package app.usesesame.android.vault

const val MAX_IMPORT_BYTES: Long = 25L * 1024 * 1024

data class ImportFormat(
    val id: String,
    val name: String,
    val authenticator: Boolean,
    val extension: String,
)

enum class ImportReason {
    CounterBasedCode,
    SteamCode,
    UnsupportedCodeType,
    TransferLink,
    UnsupportedItemType,
    UnsupportedAlgorithm,
    UnknownAlgorithm,
    UnusableCode,
    MissingCredentials,
    UnreadableRow,
}

data class ImportReasonCount(
    val reason: ImportReason,
    val count: Int,
)

data class ImportAccounting(
    val supplied: Int,
    val accepted: Int,
    val retained: Int,
    val unsupported: Int,
    val malformed: Int,
    val reasons: List<ImportReasonCount>,
)

data class FidelityCounts(
    val imported: Int,
    val transformed: Int,
    val legacy: Int,
    val malformed: Int,
    val intentionallyOmitted: Int,
)

data class ImportFidelity(
    val logins: FidelityCounts,
    val secureNotes: FidelityCounts,
    val cards: FidelityCounts,
    val identities: FidelityCounts,
    val sshKeys: FidelityCounts,
    val passkeys: FidelityCounts,
    val unsupportedItems: FidelityCounts,
)

data class ImportPreview(
    val token: String,
    val totalEntries: Int,
    val alreadySaved: Int,
    val duplicateEntries: Int,
    val missingUrls: Int,
    val invalidUrls: Int,
    val noTotp: Int,
    val invalidTotp: Int,
    val preservedLegacyFields: Int,
    val secureNotes: Int,
    val cards: Int,
    val identities: Int,
    val sshKeys: Int,
    val documents: Int,
    val documentsAlreadySaved: Int,
    val partsNotImported: Int,
    val referencesNotFollowed: Int,
    val codesKeptHidden: Int,
    val passkeysNotImported: Int,
    val intentionallyOmittedItems: Int,
    val accounting: ImportAccounting,
    val fidelity: ImportFidelity,
)

data class ImportResult(
    val importedEntries: Int,
    val importedSecureNotes: Int,
    val importedCards: Int,
    val importedIdentities: Int,
    val importedSshKeys: Int,
    val importedDocuments: Int,
    val skippedExactDuplicates: Int,
    val safetyCopy: String = "",
)

interface ImportOps {
    fun importFormats(): List<ImportFormat>
    fun previewImport(format: String, content: ByteArray): ImportPreview
    fun previewKeepassImport(database: ByteArray, password: ByteArray): ImportPreview
    fun commitImport(token: String, skipExactDuplicates: Boolean): ImportResult
    fun cancelImport()
}

package app.usesesame.android.vault

import uniffi.sesame_mobile.importFormats as rustImportFormats
import uniffi.sesame_mobile.FidelityCounts as RustFidelityCounts
import uniffi.sesame_mobile.ImportAccounting as RustImportAccounting
import uniffi.sesame_mobile.ImportFidelity as RustImportFidelity
import uniffi.sesame_mobile.ImportFormat as RustImportFormat
import uniffi.sesame_mobile.ImportPreview as RustImportPreview
import uniffi.sesame_mobile.ImportReason as RustImportReason
import uniffi.sesame_mobile.ImportResult as RustImportResult
import uniffi.sesame_mobile.VaultSession

internal class RustImportOps(private val session: VaultSession) : ImportOps {
    override fun importFormats(): List<ImportFormat> = guarded {
        rustImportFormats().map { it.toDomain() }
    }

    override fun previewImport(format: String, content: ByteArray): ImportPreview = guarded {
        session.previewImport(format, content).toDomain()
    }

    override fun previewKeepassImport(database: ByteArray, password: ByteArray): ImportPreview = guarded {
        session.previewKeepassImport(database, password).toDomain()
    }

    override fun commitImport(token: String, skipExactDuplicates: Boolean): ImportResult = guarded {
        session.commitImport(token, skipExactDuplicates).toDomain()
    }

    override fun cancelImport() = guarded { session.cancelImport() }
}

private fun RustImportFormat.toDomain() = ImportFormat(id, name, authenticator, extension)

private fun RustImportReason.toDomain(): ImportReason = when (this) {
    RustImportReason.COUNTER_BASED_CODE -> ImportReason.CounterBasedCode
    RustImportReason.STEAM_CODE -> ImportReason.SteamCode
    RustImportReason.UNSUPPORTED_CODE_TYPE -> ImportReason.UnsupportedCodeType
    RustImportReason.TRANSFER_LINK -> ImportReason.TransferLink
    RustImportReason.UNSUPPORTED_ITEM_TYPE -> ImportReason.UnsupportedItemType
    RustImportReason.UNSUPPORTED_ALGORITHM -> ImportReason.UnsupportedAlgorithm
    RustImportReason.UNKNOWN_ALGORITHM -> ImportReason.UnknownAlgorithm
    RustImportReason.UNUSABLE_CODE -> ImportReason.UnusableCode
    RustImportReason.MISSING_CREDENTIALS -> ImportReason.MissingCredentials
    RustImportReason.UNREADABLE_ROW -> ImportReason.UnreadableRow
}

private fun RustImportAccounting.toDomain() = ImportAccounting(
    supplied = supplied.toInt(),
    accepted = accepted.toInt(),
    retained = retained.toInt(),
    unsupported = unsupported.toInt(),
    malformed = malformed.toInt(),
    reasons = reasons.map { ImportReasonCount(it.reason.toDomain(), it.count.toInt()) },
)

private fun RustFidelityCounts.toDomain() = FidelityCounts(
    imported = imported.toInt(),
    transformed = transformed.toInt(),
    legacy = legacy.toInt(),
    malformed = malformed.toInt(),
    intentionallyOmitted = intentionallyOmitted.toInt(),
)

private fun RustImportFidelity.toDomain() = ImportFidelity(
    logins = logins.toDomain(),
    secureNotes = secureNotes.toDomain(),
    cards = cards.toDomain(),
    identities = identities.toDomain(),
    sshKeys = sshKeys.toDomain(),
    passkeys = passkeys.toDomain(),
    unsupportedItems = unsupportedItems.toDomain(),
)

internal fun RustImportPreview.toDomain() = ImportPreview(
    token = token,
    totalEntries = totalEntries.toInt(),
    alreadySaved = alreadySaved.toInt(),
    duplicateEntries = duplicateEntries.toInt(),
    missingUrls = missingUrls.toInt(),
    invalidUrls = invalidUrls.toInt(),
    noTotp = noTotp.toInt(),
    invalidTotp = invalidTotp.toInt(),
    preservedLegacyFields = preservedLegacyFields.toInt(),
    secureNotes = secureNotes.toInt(),
    cards = cards.toInt(),
    identities = identities.toInt(),
    sshKeys = sshKeys.toInt(),
    documents = documents.toInt(),
    documentsAlreadySaved = documentsAlreadySaved.toInt(),
    partsNotImported = partsNotImported.toInt(),
    referencesNotFollowed = referencesNotFollowed.toInt(),
    codesKeptHidden = codesKeptHidden.toInt(),
    passkeysNotImported = passkeysNotImported.toInt(),
    intentionallyOmittedItems = intentionallyOmittedItems.toInt(),
    accounting = accounting.toDomain(),
    fidelity = fidelity.toDomain(),
)

private fun RustImportResult.toDomain() = ImportResult(
    importedEntries = importedEntries.toInt(),
    importedSecureNotes = importedSecureNotes.toInt(),
    importedCards = importedCards.toInt(),
    importedIdentities = importedIdentities.toInt(),
    importedSshKeys = importedSshKeys.toInt(),
    importedDocuments = importedDocuments.toInt(),
    skippedExactDuplicates = skippedExactDuplicates.toInt(),
    safetyCopy = safetyCopy,
)

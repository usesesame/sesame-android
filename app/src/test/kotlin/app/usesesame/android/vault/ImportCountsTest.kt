package app.usesesame.android.vault

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import uniffi.sesame_mobile.FidelityCounts as RustFidelityCounts
import uniffi.sesame_mobile.ImportAccounting as RustImportAccounting
import uniffi.sesame_mobile.ImportFidelity as RustImportFidelity
import uniffi.sesame_mobile.ImportPreview as RustImportPreview

class ImportCountsTest {
    private val zero = 0.toUInt()
    private val none = RustFidelityCounts(zero, zero, zero, zero, zero)

    @Test
    fun everyCountOfAPreviewArrives() {
        val preview = RustImportPreview(
            token = "fictional-token",
            totalEntries = 1u,
            alreadySaved = 2u,
            duplicateEntries = 3u,
            missingUrls = 4u,
            invalidUrls = 5u,
            noTotp = 6u,
            invalidTotp = 7u,
            preservedLegacyFields = 8u,
            secureNotes = 9u,
            cards = 10u,
            identities = 11u,
            sshKeys = 12u,
            documents = 13u,
            documentsAlreadySaved = 14u,
            partsNotImported = 15u,
            referencesNotFollowed = 16u,
            codesKeptHidden = 17u,
            passkeysNotImported = 18u,
            intentionallyOmittedItems = 19u,
            accounting = RustImportAccounting(zero, zero, zero, zero, zero, emptyList()),
            fidelity = RustImportFidelity(none, none, none, none, none, none, none),
        ).toDomain()
        val counts = with(preview) {
            listOf(
                totalEntries, alreadySaved, duplicateEntries, missingUrls, invalidUrls, noTotp, invalidTotp,
                preservedLegacyFields, secureNotes, cards, identities, sshKeys, documents, documentsAlreadySaved,
                partsNotImported, referencesNotFollowed, codesKeptHidden, passkeysNotImported,
                intentionallyOmittedItems,
            )
        }
        assertEquals((1..19).toList(), counts)
    }

    @Test
    fun aReadStopsAfterThePartItIsIn() {
        var reads = 0
        val stream = StoppableStream(ByteArrayInputStream(ByteArray(1024 * 1024))) { ++reads > 2 }
        val failure = assertThrows(VaultException::class.java) { readExport(stream) }
        assertEquals(VaultErrorKind.StorageFailed, failure.kind)
        assertEquals(3, reads)
    }
}

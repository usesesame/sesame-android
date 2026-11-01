package app.usesesame.android.vault

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FakeWritesTest {
    private val engine = FakeVaultEngine()

    private fun session(): FakeSession =
        engine.unlock("unused", engine.correctPassword) as FakeSession

    private fun draft(
        id: String? = null,
        revision: UInt? = null,
        title: String = "Fictional card",
        secret: ByteArray = "fictional-number".toByteArray(),
    ) = ItemDraft(
        id = id,
        kind = ItemKind.Card,
        expectedRevision = revision,
        title = title,
        folderId = null,
        tags = emptyList(),
        fields = listOf(DraftField("brand", "Fictional Visa")),
        secrets = listOf(DraftSecret("number", secret), DraftSecret("securityCode", null)),
        totp = null,
    )

    private fun failure(block: () -> Unit): VaultException {
        try {
            block()
        } catch (error: VaultException) {
            return error
        }
        fail("expected a VaultException")
        throw IllegalStateException()
    }

    @Test
    fun savingWipesTheDraftSecretsAndKeepsACopyForTheTest() {
        val session = session()
        val secret = "fictional-number".toByteArray()
        val totp = "JBSWY3DPEHPK3PXP".toByteArray()
        val saved = session.saveItem(
            ItemDraft(null, ItemKind.Login, null, "New login", null, emptyList(), emptyList(),
                listOf(DraftSecret("password", secret)), totp),
        )
        assertEquals("New login", saved.title)
        assertTrue(secret.all { it == 0.toByte() })
        assertTrue(totp.all { it == 0.toByte() })
        assertArrayEquals("fictional-number".toByteArray(), session.savedDrafts.single().secrets["password"])
        assertArrayEquals("JBSWY3DPEHPK3PXP".toByteArray(), session.savedDrafts.single().totp)
    }

    @Test
    fun aRefusedSaveStillWipesTheSecrets() {
        val session = session()
        val secret = "fictional-number".toByteArray()
        val error = failure { session.saveItem(draft(title = " ", secret = secret)) }
        assertEquals(VaultErrorKind.Validation, error.kind)
        assertEquals(ValidationReason.Required, error.reason)
        assertEquals("title", error.fieldKey)
        assertTrue(secret.all { it == 0.toByte() })
    }

    @Test
    fun aStaleRevisionConflictsAndTheCurrentOneSaves() {
        val session = session()
        val created = session.saveItem(draft())
        assertEquals(1u, session.revisionOf(created.id))
        assertEquals(
            VaultErrorKind.RevisionConflict,
            failure { session.saveItem(draft(created.id, 5u)) }.kind,
        )
        assertEquals(VaultErrorKind.IdTaken, failure { session.saveItem(draft(created.id)) }.kind)
        session.saveItem(draft(created.id, 1u, "Renamed"))
        assertEquals(2u, session.revisionOf(created.id))
        assertEquals(
            VaultErrorKind.ItemNotFound,
            failure { session.saveItem(draft("missing", 1u)) }.kind,
        )
    }

    @Test
    fun deletingMovesToTrashAndRestoringBringsItBack() {
        val session = session()
        val created = session.saveItem(draft())
        assertEquals(
            VaultErrorKind.RevisionConflict,
            failure { session.deleteItem(created.id, 9u) }.kind,
        )
        session.deleteItem(created.id, 1u)
        assertTrue(session.items(null).none { it.id == created.id })
        assertEquals(created.id, session.trash().single().item.id)
        assertEquals(created.id, session.restoreItem(created.id).id)
        assertTrue(session.trash().isEmpty())
    }

    @Test
    fun foldersRefuseBlankAndDuplicateNames() {
        val session = session()
        val folder = session.createFolder(" Travel ")
        assertEquals("Travel", folder.name)
        val duplicate = failure { session.createFolder("TRAVEL") }
        assertEquals(ValidationReason.Duplicate, duplicate.reason)
        assertEquals(ValidationReason.Required, failure { session.createFolder("  ") }.reason)
        session.renameFolder(folder.id, "Journeys")
        assertEquals("Journeys", session.folders().single().name)
        session.setItemFolder("1", folder.id)
        assertEquals(folder.id, session.folderOf("1"))
        session.deleteFolder(folder.id)
        assertEquals(null, session.folderOf("1"))
        assertEquals(ValidationReason.FolderMissing, failure { session.deleteFolder(folder.id) }.reason)
    }

    @Test
    fun tagsAndFavouritesBumpTheRevisionAndAWriteFailureSurfaces() {
        val session = session()
        session.addTag("1", " work ")
        session.addTag("1", "WORK")
        assertEquals(listOf("work"), session.tagsOf("1"))
        session.removeTag("1", "Work")
        assertEquals(emptyList<String>(), session.tagsOf("1"))
        session.setFavourite("2", true)
        assertTrue(session.items(null).first { it.id == "2" }.favourite)
        session.writeFailure = VaultException(VaultErrorKind.StorageFailed)
        assertEquals(VaultErrorKind.StorageFailed, failure { session.setFavourite("2", false) }.kind)
    }

    @Test
    fun historyListsSeededVersionsAndRestoresOnlyKnownOnes() {
        val session = session()
        session.versions = mapOf("1" to listOf(HistoryEntry("v1", 10UL, VersionOperation.Edit, listOf("title"))))
        assertEquals("v1", session.history("1").single().version)
        assertEquals("1", session.restoreVersion("1", "v1").id)
        assertEquals(VaultErrorKind.ItemNotFound, failure { session.restoreVersion("1", "nope") }.kind)
    }
}

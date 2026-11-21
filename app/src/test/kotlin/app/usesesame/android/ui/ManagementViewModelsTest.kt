package app.usesesame.android.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.usesesame.android.generator.FakeGeneratorEngine
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.DraftField
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.HistoryEntry
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemDraft
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VersionOperation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun detailOf(id: String, folderId: String? = null, favourite: Boolean = false) = ItemDetail(
    id = id,
    kind = ItemKind.Login,
    revision = 1u,
    title = "Example mail",
    favourite = favourite,
    folderId = folderId,
    folderName = folderId,
    tags = listOf("daily"),
    createdAt = 1UL,
    updatedAt = 2UL,
    fields = emptyList(),
    secrets = emptyList(),
    hasTotp = false,
)

private class Harness {
    val engine = FakeVaultEngine()
    val scheduler = ManualScheduler()
    val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())

    init {
        engine.details = mapOf("1" to detailOf("1"), "2" to detailOf("2"))
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
    }

    fun session(): FakeSession = engine.sessions.single()

    fun settle() = scheduler.settle()
}

class TrashViewModelTest {
    private val h = Harness()
    private val model = TrashViewModel(h.sessions, h.scheduler)

    @Test
    fun theTrashListsDeletedItemsWithTheirDeletedTimes() {
        h.session().deleteItem("2", 1u)
        model.open()
        h.settle()
        val loaded = model.content as ListContent.Loaded
        assertEquals(listOf("2"), loaded.items.map { it.item.id })
        assertEquals(1_000UL, loaded.items.single().deletedAt)
    }

    @Test
    fun restoringPutsTheItemBackAndRefreshesTheList() {
        h.session().deleteItem("2", 1u)
        model.open()
        h.settle()
        model.restore((model.content as ListContent.Loaded).items.single())
        h.settle()
        assertEquals(Copy.restoredNotice("Example shop"), model.notice)
        assertTrue((model.content as ListContent.Loaded).items.isEmpty())
        assertTrue(h.session().items(null).any { it.id == "2" })
        assertNull(model.restoringId)
    }

    @Test
    fun aTakenIdIsRefusedAndTheItemStaysInTrash() {
        h.session().deleteItem("2", 1u)
        h.session().saveItem(
            ItemDraft("2", ItemKind.Login, null, "Replacement", null, emptyList(), emptyList(), emptyList(), null),
        )
        model.open()
        h.settle()
        model.restore((model.content as ListContent.Loaded).items.single())
        h.settle()
        assertEquals(VaultErrorKind.IdTaken, model.failure)
        assertNull(model.notice)
        assertEquals(1, (model.content as ListContent.Loaded).items.size)
    }

    @Test
    fun lockingClearsTheListAndTheNotice() {
        h.session().deleteItem("2", 1u)
        model.open()
        h.settle()
        h.sessions.lock()
        h.settle()
        assertTrue(model.content is ListContent.Loading)
        assertNull(model.notice)
    }
}

class HistoryViewModelTest {
    private val h = Harness()
    private val model = HistoryViewModel(h.sessions, h.scheduler, "1")

    private val entry = HistoryEntry("v1", 10UL, VersionOperation.Edit, listOf("password", "username"))

    @Test
    fun theVersionsOfOneItemAreListed() {
        h.session().versions = mapOf("1" to listOf(entry))
        model.open()
        h.settle()
        assertEquals(listOf("v1"), (model.content as ListContent.Loaded).items.map { it.version })
    }

    @Test
    fun restoringAsksFirstAndThenRestoresTheChosenVersion() {
        h.session().versions = mapOf("1" to listOf(entry))
        model.open()
        h.settle()
        model.requestRestore(entry)
        assertEquals(entry, model.confirming)
        model.cancelRestore()
        assertNull(model.confirming)
        model.requestRestore(entry)
        model.restore()
        h.settle()
        assertTrue(model.restored)
        assertNull(model.confirming)
        assertEquals(2u, h.session().revisionOf("1"))
    }

    @Test
    fun aVersionThatIsGoneIsReportedAndNothingIsRestored() {
        h.session().versions = mapOf("1" to listOf(entry))
        model.open()
        h.settle()
        h.session().versions = emptyMap()
        model.requestRestore(entry)
        model.restore()
        h.settle()
        assertEquals(VaultErrorKind.ItemNotFound, model.failure)
        assertFalse(model.restored)
        assertNotNull(model.confirming)
    }

    @Test
    fun lockingForgetsTheListAndAnOpenConfirmation() {
        h.session().versions = mapOf("1" to listOf(entry))
        model.open()
        h.settle()
        model.requestRestore(entry)
        h.sessions.lock()
        h.settle()
        assertTrue(model.content is ListContent.Loading)
        assertNull(model.confirming)
    }

    @Test
    fun changeSummariesReadAsSentences() {
        assertEquals("No field changed", Copy.historyChange(emptyList()))
        assertEquals("Password changed", Copy.historyChange(listOf("password")))
        assertEquals("Password and username changed", Copy.historyChange(listOf("password", "username")))
        assertEquals("Website, notes and 2 more changed", Copy.historyChange(listOf("website", "notes", "a", "b")))
    }
}

class FoldersViewModelTest {
    private val h = Harness()
    private val model = FoldersViewModel(h.sessions, h.scheduler)

    private fun folders() = (model.content as ListContent.Loaded<Folder>).items

    @Test
    fun creatingAFolderClearsTheNameAndListsIt() {
        model.open()
        h.settle()
        model.newName.setTextAndPlaceCursorAtEnd("  Travel ")
        model.create()
        h.settle()
        assertEquals(listOf("Travel"), folders().map { it.name })
        assertEquals("", model.newName.text.toString())
        assertNull(model.failure)
    }

    @Test
    fun aBlankOrRepeatedNameIsRefusedWithAMessageAndKeepsTheText() {
        model.open()
        h.settle()
        model.newName.setTextAndPlaceCursorAtEnd("   ")
        model.create()
        h.settle()
        assertEquals("Enter a value for Folder name.", model.failure?.message)
        model.newName.setTextAndPlaceCursorAtEnd("Travel")
        model.create()
        h.settle()
        model.newName.setTextAndPlaceCursorAtEnd("travel")
        model.create()
        h.settle()
        assertEquals("Folder name is already used.", model.failure?.message)
        assertEquals("travel", model.newName.text.toString())
        assertEquals(1, folders().size)
    }

    @Test
    fun renamingStartsFromTheCurrentNameAndSaves() {
        model.open()
        h.settle()
        model.newName.setTextAndPlaceCursorAtEnd("Travel")
        model.create()
        h.settle()
        val folder = folders().single()
        model.startRename(folder)
        assertEquals("Travel", model.renameName.text.toString())
        model.renameName.setTextAndPlaceCursorAtEnd("Journeys")
        model.saveRename()
        h.settle()
        assertNull(model.renaming)
        assertEquals(listOf("Journeys"), folders().map { it.name })
        model.startRename(folders().single())
        model.cancelRename()
        assertNull(model.renaming)
        assertEquals("", model.renameName.text.toString())
    }

    @Test
    fun deletingAsksFirstAndTheItemsInTheFolderAreUnfiled() {
        model.open()
        h.settle()
        model.newName.setTextAndPlaceCursorAtEnd("Travel")
        model.create()
        h.settle()
        val folder = folders().single()
        h.session().setItemFolder("1", folder.id)
        model.requestDelete(folder)
        assertEquals(folder, model.confirmingDelete)
        model.cancelDelete()
        assertNull(model.confirmingDelete)
        model.requestDelete(folder)
        model.delete()
        h.settle()
        assertTrue(folders().isEmpty())
        assertNull(model.confirmingDelete)
        assertNull(h.session().folderOf("1"))
    }

    @Test
    fun deletingAFolderThatIsAlreadyGoneSaysSoOnTheConfirmation() {
        model.open()
        h.settle()
        val gone = Folder("folder-9", "Gone")
        model.requestDelete(gone)
        model.delete()
        h.settle()
        assertEquals("That folder no longer exists.", model.failure?.message)
        assertEquals(gone, model.confirmingDelete)
        model.cancelDelete()
        assertNull(model.confirmingDelete)
    }

    @Test
    fun lockingClearsTheListAndTheTypedNames() {
        model.open()
        h.settle()
        model.newName.setTextAndPlaceCursorAtEnd("Travel")
        h.sessions.lock()
        h.settle()
        assertEquals("", model.newName.text.toString())
        assertTrue(model.content is ListContent.Loading)
    }
}

class FolderPickerViewModelTest {
    private val h = Harness()
    private val model = FolderPickerViewModel(h.sessions, h.scheduler, "1")

    @Test
    fun theCurrentFolderAndTheChoicesAreLoaded() {
        h.session().createFolder("Travel")
        h.engine.sessions.single().details = mapOf("1" to detailOf("1", folderId = "folder-1"))
        model.open()
        h.settle()
        val options = (model.content as ListContent.Loaded).items.single()
        assertEquals("folder-1", options.currentId)
        assertEquals(listOf("Travel"), options.folders.map { it.name })
    }

    @Test
    fun pickingMovesTheItemAndPickingNoFolderUnfilesIt() {
        val folder = h.session().createFolder("Travel")
        model.open()
        h.settle()
        model.pick(folder.id)
        h.settle()
        assertTrue(model.moved)
        assertEquals(folder.id, h.session().folderOf("1"))
        val again = FolderPickerViewModel(h.sessions, h.scheduler, "1")
        again.pick(null)
        h.settle()
        assertTrue(again.moved)
        assertNull(h.session().folderOf("1"))
    }

    @Test
    fun aFolderThatWasDeletedMeanwhileIsRefused() {
        model.open()
        h.settle()
        model.pick("folder-9")
        h.settle()
        assertEquals(VaultErrorKind.Validation, model.failure)
        assertFalse(model.moved)
    }
}

class ItemDetailWritesTest {
    private val h = Harness()
    private val clipboard = app.usesesame.android.clipboard.testClipboard(
        object : app.usesesame.android.clipboard.ClipboardPort {
            override fun put(text: String, token: String) = Unit
            override fun read() = app.usesesame.android.clipboard.ClipReading.Readable(null)
            override fun clear() = Unit
            override fun watch(onChange: () -> Unit) = Unit
        },
    )
    private val model = ItemDetailViewModel(h.sessions, h.scheduler, clipboard, "1", ItemKind.Login)

    private fun open() {
        model.open()
        h.settle()
    }

    @Test
    fun favouriteTogglesThroughTheVaultAndReloadsTheDetail() {
        val second = ItemDetailViewModel(h.sessions, h.scheduler, clipboard, "2", ItemKind.Login)
        second.open()
        h.settle()
        val before = h.session().detailCalls
        assertFalse(h.session().items(null).first { it.id == "2" }.favourite)
        second.toggleFavourite()
        h.settle()
        assertTrue(h.session().items(null).first { it.id == "2" }.favourite)
        assertEquals(before + 1, h.session().detailCalls)
        assertEquals(2u, h.session().revisionOf("2"))
        assertFalse(second.working)
    }

    @Test
    fun addingATagClearsTheFieldAndABlankTagIsRefused() {
        open()
        model.addTag()
        h.settle()
        assertEquals("Enter a value for Add a tag.", model.tagError)
        model.tagInput.setTextAndPlaceCursorAtEnd("  work ")
        model.addTag()
        h.settle()
        assertEquals(listOf("work"), h.session().tagsOf("1"))
        assertEquals("", model.tagInput.text.toString())
        assertNull(model.tagError)
        model.removeTag("work")
        h.settle()
        assertEquals(emptyList<String>(), h.session().tagsOf("1"))
    }

    @Test
    fun deletingAsksFirstThenMovesTheItemToTrash() {
        open()
        model.requestDelete()
        assertTrue(model.confirmingDelete)
        model.cancelDelete()
        assertFalse(model.confirmingDelete)
        model.requestDelete()
        model.delete()
        h.settle()
        assertTrue(model.deleted)
        assertEquals("1", h.session().trash().single().item.id)
    }

    @Test
    fun deletingAChangedItemReportsTheConflictAndReloads() {
        open()
        h.session().setFavourite("1", true)
        model.requestDelete()
        model.delete()
        h.settle()
        assertFalse(model.deleted)
        assertEquals(VaultErrorKind.RevisionConflict, model.failure)
        assertFalse(model.confirmingDelete)
        assertEquals(2u, (model.content as DetailContent.Loaded).detail.revision)
        assertTrue(h.session().trash().isEmpty())
    }

    @Test
    fun aWriteFailureIsShownAndTheItemStaysOpen() {
        open()
        h.session().writeFailure = app.usesesame.android.vault.VaultException(VaultErrorKind.StorageFailed)
        model.toggleFavourite()
        h.settle()
        assertEquals(VaultErrorKind.StorageFailed, model.failure)
        assertTrue(model.content is DetailContent.Loaded)
    }

    @Test
    fun lockingDropsAnOpenDeleteConfirmationAndTheTagText() {
        open()
        model.tagInput.setTextAndPlaceCursorAtEnd("work")
        model.requestDelete()
        h.sessions.lock()
        h.settle()
        assertFalse(model.confirmingDelete)
        assertEquals("", model.tagInput.text.toString())
        assertTrue(model.content is DetailContent.Loading)
    }
}

class NavigationViewModelTest {
    private val h = Harness()
    private val made = mutableListOf<ItemEditorViewModel>()
    private val navigation = NavigationViewModel(h.sessions, h.scheduler) { kind, id ->
        ItemEditorViewModel(h.sessions, ManualScheduler(), FakeGeneratorEngine(), { PasswordOptions() }, kind, id)
            .also { made.add(it) }
    }
    private val item = ItemSummary("1", ItemKind.Login, "Example mail", "", false, null)

    @Test
    fun theKindChooserIsReplacedByTheEditorAndBackReleasesIt() {
        navigation.chooseKind()
        assertTrue(navigation.current is Screen.KindChooser)
        navigation.startNew(ItemKind.Card)
        assertEquals(1, navigation.stack.size)
        val editor = (navigation.current as Screen.Editor).model
        assertEquals(ItemKind.Card, editor.kind)
        assertTrue(editor.isNew)
        navigation.back()
        assertNull(navigation.current)
    }

    @Test
    fun editingOpensTheEditorOverTheDetails() {
        navigation.openItem(item)
        navigation.edit(item)
        assertEquals(2, navigation.stack.size)
        val editor = (navigation.current as Screen.Editor).model
        assertFalse(editor.isNew)
        navigation.back()
        assertTrue(navigation.current is Screen.Detail)
    }

    @Test
    fun lockingEmptiesTheStackAndWipesTheEditor() {
        navigation.openItem(item)
        navigation.edit(item)
        val editor = made.single()
        editor.texts.getValue("title").setTextAndPlaceCursorAtEnd("Draft title")
        h.sessions.lock()
        h.settle()
        assertTrue(navigation.stack.isEmpty())
        assertEquals("", editor.texts.getValue("title").text.toString())
        assertNotNull(editor)
    }
}

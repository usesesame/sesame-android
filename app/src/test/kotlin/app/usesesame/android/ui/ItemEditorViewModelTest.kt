package app.usesesame.android.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import app.usesesame.android.generator.FakeGeneratorEngine
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.session.ManualScheduler
import app.usesesame.android.session.NoIdleScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.FakeSession
import app.usesesame.android.vault.FakeVaultEngine
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemField
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.SavedDraft
import app.usesesame.android.vault.SecretSlot
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private class TypedText(initial: String) : PasswordText {
    var chars = initial.toCharArray()
    var wipes = 0

    override val length: Int get() = chars.size

    override fun get(index: Int): Char = chars[index]

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence =
        String(chars).subSequence(startIndex, endIndex)

    override fun wipe() {
        wipes++
        chars.fill('\u0000')
        chars = CharArray(0)
    }

    override fun replaceWith(text: CharSequence) {
        chars.fill('\u0000')
        chars = CharArray(text.length) { text[it] }
    }

    fun text() = String(chars)
}

private const val ITEM = "1"

private fun detail(
    kind: ItemKind,
    fields: List<ItemField> = emptyList(),
    secrets: List<SecretSlot> = emptyList(),
    title: String = "Example item",
    hasTotp: Boolean = false,
    tags: List<String> = emptyList(),
    folderId: String? = null,
) = ItemDetail(
    id = ITEM,
    kind = kind,
    revision = 1u,
    title = title,
    favourite = false,
    folderId = folderId,
    folderName = folderId,
    tags = tags,
    createdAt = 1UL,
    updatedAt = 2UL,
    fields = fields,
    secrets = secrets,
    hasTotp = hasTotp,
)

private fun field(key: String, value: String, label: String = "") = ItemField(key, label, value)

private fun slot(key: String, filled: Boolean = true, label: String = "") = SecretSlot(key, label, filled)

class ItemEditorViewModelTest {
    private val engine = FakeVaultEngine()
    private val scheduler = ManualScheduler()
    private val generator = FakeGeneratorEngine()
    private val sessions = SessionHolder(engine, { 1_000L }, NoIdleScheduler())

    @Test
    fun sshDetectionKeepsManualTypeAndDoesNotConsumePrivateKey() {
        val model = editor(ItemKind.SshKey)
        val privateKey = TypedText("-----BEGIN RSA PRIVATE KEY-----")
        model.secrets.getValue("privateKey").attach(privateKey)
        model.detectKeyType()
        assertEquals("rsa", model.texts.getValue("keyType").text.toString())
        assertEquals("-----BEGIN RSA PRIVATE KEY-----", privateKey.text())
        model.texts.getValue("keyType").setTextAndPlaceCursorAtEnd("manual")
        model.texts.getValue("publicKey").setTextAndPlaceCursorAtEnd("ssh-ed25519 fictional")
        model.detectKeyType()
        assertEquals("manual", model.texts.getValue("keyType").text.toString())
        model.secrets.getValue("privateKey").detach(privateKey)
        assertEquals(1, privateKey.wipes)
    }

    private fun session(): FakeSession = engine.sessions.single()

    private fun editor(kind: ItemKind, existing: ItemDetail? = null): ItemEditorViewModel {
        if (existing != null) engine.details = mapOf(existing.id to existing)
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        val model = ItemEditorViewModel(
            sessions,
            scheduler,
            generator,
            { PasswordOptions(length = 24) },
            kind,
            existing?.id,
        )
        model.open()
        scheduler.settle()
        return model
    }

    private fun ItemEditorViewModel.set(key: String, value: String) =
        texts.getValue(key).setTextAndPlaceCursorAtEnd(value)

    private fun ItemEditorViewModel.type(key: String, value: String): TypedText {
        val text = TypedText(value)
        secrets.getValue(key).attach(text)
        return text
    }

    private fun ItemEditorViewModel.saveNow() {
        save()
        scheduler.settle()
    }

    private fun draft(): SavedDraft = session().savedDrafts.last()

    private fun SavedDraft.field(key: String): String? = fields.firstOrNull { it.key == key }?.value

    @Test
    fun aNewLoginSavesItsFieldsSecretsAndTwoFactorSecret() {
        val model = editor(ItemKind.Login)
        assertEquals(EditorPhase.Ready, model.phase)
        model.set("title", "  Example mail ")
        model.set("url", "https://mail.example.test")
        model.set("urls", "https://login.example.test\n\n  https://id.example.test  ")
        model.set("username", "river.otter")
        model.tags.setTextAndPlaceCursorAtEnd("daily, shared ,, ")
        val password = model.type("password", "fictional-otter-pass")
        val totp = model.type("totp", "JBSWY3DPEHPK3PXP")
        val codes = model.type("backupCodes", "code-a\ncode-b")
        model.saveNow()
        val saved = draft()
        assertNull(saved.id)
        assertNull(saved.expectedRevision)
        assertEquals(ItemKind.Login, saved.kind)
        assertEquals("  Example mail ", saved.title)
        assertEquals(listOf("daily", "shared"), saved.tags)
        assertEquals("https://mail.example.test", saved.field("url"))
        assertEquals(
            listOf("https://login.example.test", "https://id.example.test"),
            saved.fields.filter { it.key == "urls" }.map { it.value },
        )
        assertEquals("false", saved.field("recoveryNotApplicable"))
        assertArrayEquals("fictional-otter-pass".toByteArray(), saved.secrets["password"])
        assertArrayEquals("code-a\ncode-b".toByteArray(), saved.secrets["backupCodes"])
        assertArrayEquals("JBSWY3DPEHPK3PXP".toByteArray(), saved.totp)
        assertTrue(model.finished is EditorFinish.Saved)
        listOf(password, totp, codes).forEach { assertEquals(0, it.length) }
    }

    @Test
    fun aNewCardSendsOnlyTheSecretsThatWereTyped() {
        val model = editor(ItemKind.Card)
        model.set("title", "Everyday card")
        model.set("expiryMonth", "09")
        model.type("number", "4000000000000002")
        model.saveNow()
        val saved = draft()
        assertEquals(setOf("number"), saved.secrets.keys)
        assertEquals("09", saved.field("expiryMonth"))
        assertNull(saved.totp)
    }

    @Test
    fun anEditedLoginKeepsEverySavedSecretWhenNothingIsTyped() {
        val saved = detail(
            ItemKind.Login,
            fields = listOf(
                field("username", "river.otter"),
                field("url", "https://mail.example.test"),
                field("urls", "https://a.example.test\nhttps://b.example.test"),
                field("recoveryNotApplicable", "true"),
                field("notes", "Fictional notes"),
            ),
            secrets = listOf(slot("password"), slot("backupCodes")),
            hasTotp = true,
            tags = listOf("daily"),
            folderId = "folder-1",
        )
        val model = editor(ItemKind.Login, saved)
        assertEquals("Example item", model.texts.getValue("title").text.toString())
        assertEquals("a.example.test", model.texts.getValue("urls").text.toString().lines().first().removePrefix("https://"))
        assertEquals(true, model.flags["recoveryNotApplicable"])
        assertTrue(model.storedTotp)
        model.set("username", "otter.river")
        model.saveNow()
        val sent = draft()
        assertEquals(ITEM, sent.id)
        assertEquals(1u, sent.expectedRevision)
        assertEquals("folder-1", sent.folderId)
        assertEquals(listOf("daily"), sent.tags)
        assertEquals("otter.river", sent.field("username"))
        assertEquals("true", sent.field("recoveryNotApplicable"))
        assertEquals(mapOf<String, ByteArray?>("password" to null, "backupCodes" to null), sent.secrets)
        assertNull(sent.totp)
    }

    @Test
    fun aTypedSecretReplacesTheSavedOneAndTheTwoFactorSecretCanBeReplacedOrCleared() {
        val saved = detail(ItemKind.Login, secrets = listOf(slot("password")), hasTotp = true)
        val model = editor(ItemKind.Login, saved)
        model.type("password", "fictional-new-pass")
        model.type("totp", "otpauth://totp/Example?secret=JBSWY3DPEHPK3PXP")
        model.saveNow()
        assertArrayEquals("fictional-new-pass".toByteArray(), draft().secrets["password"])
        assertArrayEquals("otpauth://totp/Example?secret=JBSWY3DPEHPK3PXP".toByteArray(), draft().totp)
    }

    @Test
    fun removingTheTwoFactorSecretSendsAnEmptyValueThatClearsIt() {
        val saved = detail(ItemKind.Login, secrets = listOf(slot("password")), hasTotp = true)
        val model = editor(ItemKind.Login, saved)
        model.setRemoved(TOTP_KEY, true)
        assertTrue(model.isDirty())
        model.saveNow()
        val totp = draft().totp
        assertNotNull(totp)
        assertEquals(0, totp!!.size)
        assertEquals(mapOf<String, ByteArray?>("password" to null), draft().secrets)
    }

    @Test
    fun removingASavedSecretOmitsItAndKeepingItAgainSendsTheKeepMarker() {
        val saved = detail(
            ItemKind.Card,
            fields = listOf(field("cardholderName", "River Otter")),
            secrets = listOf(slot("number"), slot("securityCode")),
        )
        val model = editor(ItemKind.Card, saved)
        model.setRemoved("securityCode", true)
        model.setRemoved("number", true)
        model.setRemoved("number", false)
        model.saveNow()
        assertEquals(mapOf<String, ByteArray?>("number" to null), draft().secrets)
    }

    @Test
    fun anUnsavedSlotIsNotSentAsKept() {
        val saved = detail(ItemKind.Card, secrets = listOf(slot("number"), slot("securityCode", filled = false)))
        val model = editor(ItemKind.Card, saved)
        model.saveNow()
        assertEquals(setOf("number"), draft().secrets.keys)
    }

    @Test
    fun aRevisionConflictReloadsTheItemWithAPlainMessage() {
        val saved = detail(ItemKind.Card, secrets = listOf(slot("number")))
        val model = editor(ItemKind.Card, saved)
        session().setFavourite(ITEM, true)
        model.set("title", "My edit")
        val typed = model.type("securityCode", "123")
        model.saveNow()
        assertEquals(Copy.EDITOR_CONFLICT, model.notice)
        assertEquals(EditorPhase.Ready, model.phase)
        assertNull(model.finished)
        assertFalse(model.saving)
        assertEquals("Example item", model.texts.getValue("title").text.toString())
        assertEquals(0, typed.length)
        assertTrue(model.errors.isEmpty())
        model.set("title", "My edit again")
        model.saveNow()
        assertEquals(2u, draft().expectedRevision)
        assertTrue(model.finished is EditorFinish.Saved)
    }

    @Test
    fun aValidationErrorPointsAtTheFieldAndGivesTheTypedSecretsBack() {
        val model = editor(ItemKind.Login)
        model.set("title", "Example")
        model.set("url", "ftp://example.test")
        val password = model.type("password", "fictional-keep-me")
        model.saveNow()
        assertEquals(mapOf("url" to ValidationReason.Invalid), model.errors)
        assertNull(model.finished)
        assertFalse(model.saving)
        assertEquals("fictional-keep-me", password.text())
        assertEquals(
            "Enter a valid web address.",
            Copy.validationMessage(ValidationReason.Invalid, "url", "Website"),
        )
        model.set("url", "https://example.test")
        model.saveNow()
        assertTrue(model.errors.isEmpty())
        assertTrue(model.finished is EditorFinish.Saved)
        assertArrayEquals("fictional-keep-me".toByteArray(), draft().secrets["password"])
    }

    @Test
    fun anInvalidTwoFactorSecretIsRefusedAtItsField() {
        val model = editor(ItemKind.Login)
        model.set("title", "Example")
        val totp = model.type("totp", "not a secret!")
        model.saveNow()
        assertEquals(ValidationReason.Invalid, model.errors["totp"])
        assertEquals("not a secret!", totp.text())
        assertEquals(
            "Paste a valid setup key or otpauth:// link.",
            Copy.validationMessage(ValidationReason.Invalid, "totp", Copy.FIELD_TOTP),
        )
    }

    @Test
    fun aBlankTitleIsCaughtBeforeAnySecretIsConsumed() {
        val model = editor(ItemKind.Card)
        val number = model.type("number", "4000000000000002")
        model.saveNow()
        assertEquals(mapOf("title" to ValidationReason.Required), model.errors)
        assertTrue(session().savedDrafts.isEmpty())
        assertEquals("4000000000000002", number.text())
        assertFalse(model.saving)
    }

    @Test
    fun aTooLongFieldComesBackFromTheVaultAtItsOwnKey() {
        val model = editor(ItemKind.Card)
        model.set("title", "Card")
        model.texts.getValue("brand").setTextAndPlaceCursorAtEnd("x".repeat(80))
        model.saveNow()
        assertEquals(mapOf("brand" to ValidationReason.TooLong), model.errors)
        assertTrue(model.placed("brand"))
        assertFalse(model.placed("fields"))
    }

    @Test
    fun aStorageFailureKeepsTheFormAndTheTypedSecrets() {
        val model = editor(ItemKind.Card)
        model.set("title", "Card")
        val number = model.type("number", "4000000000000002")
        session().writeFailure = VaultException(VaultErrorKind.StorageFailed)
        model.saveNow()
        assertEquals(VaultErrorKind.StorageFailed, model.failure)
        assertEquals("4000000000000002", number.text())
        assertNull(model.finished)
        session().writeFailure = null
        model.saveNow()
        assertTrue(model.finished is EditorFinish.Saved)
    }

    @Test
    fun savingTwiceAtOnceSendsOneDraft() {
        val model = editor(ItemKind.Card)
        model.set("title", "Card")
        model.save()
        model.save()
        scheduler.settle()
        assertEquals(1, session().savedDrafts.size)
    }

    @Test
    fun leavingAnUntouchedFormClosesAtOnceAndAChangedOneAsksFirst() {
        val clean = editor(ItemKind.Identity)
        clean.requestClose()
        assertEquals(EditorFinish.Discarded, clean.finished)
        assertFalse(clean.confirmingDiscard)
    }

    @Test
    fun aChangedFormAsksToSaveOrDiscard() {
        val model = editor(ItemKind.Identity)
        model.set("fullName", "River Otter")
        assertTrue(model.isDirty())
        model.requestClose()
        assertTrue(model.confirmingDiscard)
        assertNull(model.finished)
        model.keepEditing()
        assertFalse(model.confirmingDiscard)
        model.requestClose()
        model.discard()
        assertEquals(EditorFinish.Discarded, model.finished)
        assertEquals("", model.texts.getValue("fullName").text.toString())
        assertTrue(session().savedDrafts.isEmpty())
    }

    @Test
    fun aTypedSecretCountsAsAChangeAndDiscardingWipesIt() {
        val model = editor(ItemKind.WifiNetwork)
        val password = model.type("password", "fictional-wifi-pass")
        assertTrue(model.isDirty())
        model.requestClose()
        assertTrue(model.confirmingDiscard)
        model.discard()
        assertEquals(0, password.length)
        assertTrue(password.wipes > 0)
    }

    @Test
    fun savingFromTheDiscardPromptSavesAndCloses() {
        val model = editor(ItemKind.Identity)
        model.set("title", "Personal")
        model.requestClose()
        model.save()
        scheduler.settle()
        assertTrue(model.finished is EditorFinish.Saved)
        assertFalse(model.confirmingDiscard)
    }

    @Test
    fun lockingDuringAnEditWipesEveryInputAndStopsSaving() {
        val model = editor(ItemKind.Login)
        model.set("title", "Example")
        model.set("username", "river.otter")
        model.tags.setTextAndPlaceCursorAtEnd("daily")
        val password = model.type("password", "fictional-otter-pass")
        val totp = model.type("totp", "JBSWY3DPEHPK3PXP")
        sessions.lock()
        scheduler.settle()
        assertEquals(0, password.length)
        assertEquals(0, totp.length)
        assertTrue(password.wipes > 0)
        assertEquals("", model.texts.getValue("title").text.toString())
        assertEquals("", model.texts.getValue("username").text.toString())
        assertEquals("", model.tags.text.toString())
        assertEquals(EditorPhase.Loading, model.phase)
        model.save()
        scheduler.settle()
        assertTrue(session().savedDrafts.isEmpty())
        assertNull(model.finished)
    }

    @Test
    fun lockingWhileASaveIsInFlightDropsItsResultAndWipesTheKeptCopies() {
        val model = editor(ItemKind.Card)
        model.set("title", "Card")
        val number = model.type("number", "4000000000000002")
        scheduler.deferMain = true
        model.save()
        sessions.lock()
        scheduler.runBackground()
        scheduler.runMain()
        assertNull(model.finished)
        assertEquals(0, number.length)
        assertEquals(EditorPhase.Loading, model.phase)
        assertFalse(model.saving)
        assertTrue(model.errors.isEmpty())
        assertNull(model.failure)
    }

    @Test
    fun releasingTheEditorWipesAndStopsListeningForLocks() {
        val model = editor(ItemKind.Card)
        model.set("title", "Card")
        val number = model.type("number", "4000000000000002")
        model.release()
        assertEquals(0, number.length)
        assertEquals("", model.texts.getValue("title").text.toString())
        assertEquals(1, scheduler.shutdowns)
    }

    @Test
    fun generateFillsThePasswordFromTheGeneratorWithTheChosenOptions() {
        val model = editor(ItemKind.Login)
        val password = model.type("password", "")
        model.generatePassword()
        assertEquals("fictional-password-1", password.text())
        assertEquals(Copy.GENERATED_NOTICE, model.notice)
        assertEquals(24, generator.passwordCalls.single().length)
        model.set("title", "Example")
        model.saveNow()
        assertArrayEquals("fictional-password-1".toByteArray(), draft().secrets["password"])
    }

    @Test
    fun aGeneratorFailureLeavesThePasswordAloneAndSaysSo() {
        val model = editor(ItemKind.Login)
        val password = model.type("password", "typed-by-hand")
        generator.failWith(VaultErrorKind.Internal)
        model.generatePassword()
        assertTrue(model.generatorFailed)
        assertEquals("typed-by-hand", password.text())
    }

    @Test
    fun aNewLockedNoteMovesItsContentIntoTheSecretAndSendsNoContentField() {
        val model = editor(ItemKind.SecureNote)
        model.set("title", "Private note")
        model.set("content", "fictional body")
        model.setFlag("locked", true)
        assertEquals("", model.texts.getValue("content").text.toString())
        val input = model.secrets.getValue("content")
        val text = TypedText("fictional body")
        input.attach(text)
        model.saveNow()
        val sent = draft()
        assertEquals(listOf("locked"), sent.fields.map { it.key })
        assertEquals("true", sent.field("locked"))
        assertArrayEquals("fictional body".toByteArray(), sent.secrets["content"])
        assertTrue(model.finished is EditorFinish.Saved)
    }

    @Test
    fun anUnlockedNoteSendsItsContentAsAField() {
        val model = editor(ItemKind.SecureNote)
        model.set("title", "Plain note")
        model.set("content", "fictional body")
        model.saveNow()
        assertEquals("fictional body", draft().field("content"))
        assertTrue(draft().secrets.isEmpty())
    }

    @Test
    fun anExistingLockedNoteKeepsItsContentAndCannotBeUnlockedHere() {
        val saved = detail(ItemKind.SecureNote, secrets = listOf(slot("content")))
        val model = editor(ItemKind.SecureNote, saved)
        assertTrue(model.wasLocked)
        assertEquals(true, model.flags["locked"])
        model.setFlag("locked", false)
        assertEquals(true, model.flags["locked"])
        model.set("title", "Renamed")
        model.saveNow()
        assertEquals(mapOf<String, ByteArray?>("content" to null), draft().secrets)
        assertNull(draft().field("content"))
    }

    @Test
    fun turningTheNoteLockOffAgainBringsTheTextBack() {
        val model = editor(ItemKind.SecureNote)
        model.set("content", "fictional body")
        model.setFlag("locked", true)
        val input = model.secrets.getValue("content")
        input.attach(TypedText("fictional body"))
        model.setFlag("locked", false)
        assertEquals("fictional body", model.texts.getValue("content").text.toString())
        assertTrue(model.secrets.getValue("content").isEmpty)
    }

    @Test
    fun aNewCustomRecordSendsIndexedFieldsAndSecretsByIndex() {
        val model = editor(ItemKind.CustomRecord)
        model.set("title", "Locker")
        model.addRow()
        model.addRow()
        model.addRow()
        model.rows[0].label.setTextAndPlaceCursorAtEnd("Row")
        model.rows[0].value.setTextAndPlaceCursorAtEnd("4")
        model.rows[1].label.setTextAndPlaceCursorAtEnd("Spare code")
        model.setRowKind(model.rows[1], CustomKind.Secret)
        model.rows[1].secret.attach(TypedText("fictional-code"))
        model.rows[2].label.setTextAndPlaceCursorAtEnd("Opened")
        model.setRowKind(model.rows[2], CustomKind.Date)
        model.rows[2].value.setTextAndPlaceCursorAtEnd("2026-10-28")
        model.set("notes", "Fictional notes")
        model.saveNow()
        val sent = draft()
        assertEquals(
            listOf(
                "field:0:label", "field:0:kind", "field:0:value",
                "field:1:label", "field:1:kind",
                "field:2:label", "field:2:kind", "field:2:value",
                "notes",
            ),
            sent.fields.map { it.key },
        )
        assertEquals("secret", sent.field("field:1:kind"))
        assertEquals("date", sent.field("field:2:kind"))
        assertEquals(setOf("field:1"), sent.secrets.keys)
        assertArrayEquals("fictional-code".toByteArray(), sent.secrets["field:1"])
        assertTrue(model.finished is EditorFinish.Saved)
    }

    @Test
    fun anEditedCustomRecordKeepsASavedSecretEvenWhenRowsAboveItMove() {
        val saved = detail(
            ItemKind.CustomRecord,
            fields = listOf(field("field:0", "4", "Row"), field("field:2", "Top shelf", "Where")),
            secrets = listOf(slot("field:1", label = "Spare code")),
        )
        val model = editor(ItemKind.CustomRecord, saved)
        assertEquals(3, model.rows.size)
        assertEquals(CustomKind.Secret, model.rows[1].kind)
        assertTrue(model.rows[1].keepsStoredSecret)
        model.removeRow(model.rows[0])
        model.saveNow()
        val sent = draft()
        assertEquals(mapOf<String, ByteArray?>("field:0<-1" to null), sent.secrets)
        assertEquals("Spare code", sent.field("field:0:label"))
        assertNull(sent.field("field:0:value"))
        assertEquals("Where", sent.field("field:1:label"))
        assertEquals("Top shelf", sent.field("field:1:value"))
    }

    @Test
    fun aSavedCustomSecretCanBeRemovedOrChangedToText() {
        val saved = detail(
            ItemKind.CustomRecord,
            fields = listOf(field("field:0", "4", "Row")),
            secrets = listOf(slot("field:1", label = "Spare code"), slot("field:2", label = "Other")),
        )
        val model = editor(ItemKind.CustomRecord, saved)
        model.setRowSecretRemoved(model.rows[1], true)
        model.setRowKind(model.rows[2], CustomKind.Text)
        model.saveNow()
        val sent = draft()
        assertTrue(sent.secrets.isEmpty())
        assertEquals("text", sent.field("field:2:kind"))
    }

    @Test
    fun aCustomFieldWithoutALabelIsRefusedBeforeAnythingIsConsumed() {
        val model = editor(ItemKind.CustomRecord)
        model.set("title", "Locker")
        model.addRow()
        model.setRowKind(model.rows[0], CustomKind.Secret)
        val typed = TypedText("fictional-code")
        model.rows[0].secret.attach(typed)
        model.saveNow()
        assertEquals(mapOf("field:0:label" to ValidationReason.Required), model.errors)
        assertEquals("fictional-code", typed.text())
        assertTrue(session().savedDrafts.isEmpty())
    }

    @Test
    fun everyKindSavesWithItsSpecFieldsAndTheVaultRulesAcceptThem() {
        ItemKind.entries.filter { it != ItemKind.CustomRecord }.forEach { kind ->
            val model = editor(kind)
            model.set("title", "Fictional ${kind.name}")
            EditorSpecs.textParts(kind).filter { it.key != "title" }.forEach {
                model.set(it.key, if (it.entry == TextEntry.Url) "https://x.example.test" else "x")
            }
            EditorSpecs.secretParts(kind).forEach { model.type(it.key, "y") }
            model.saveNow()
            assertTrue("$kind ${model.errors}", model.finished is EditorFinish.Saved)
            engine.sessions.forEach { it.close() }
            engine.sessions.clear()
            sessions.lock()
        }
    }

    @Test
    fun aNewItemTakesTheChosenFolderAndAnExistingOneKeepsItsOwn() {
        val created = editor(ItemKind.Identity)
        session().createFolder("Travel")
        created.set("title", "Personal")
        created.setFolder("folder-1")
        created.saveNow()
        assertEquals("folder-1", draft().folderId)
    }

    @Test
    fun anItemOfAnotherKindOrAMissingOneCannotBeEdited() {
        val wrong = editor(ItemKind.Card, detail(ItemKind.Login))
        assertEquals(VaultErrorKind.WrongKind, (wrong.phase as EditorPhase.Failed).kind)
        engine.sessions.forEach { it.close() }
        engine.sessions.clear()
        sessions.lock()
        engine.details = emptyMap()
        sessions.unlock("/vault/vault.sesame", engine.correctPassword.copyOf())
        val missing = ItemEditorViewModel(sessions, scheduler, generator, { PasswordOptions() }, ItemKind.Card, "gone")
        missing.open()
        scheduler.settle()
        assertEquals(VaultErrorKind.ItemNotFound, (missing.phase as EditorPhase.Failed).kind)
    }

    @Test
    fun theDetailsLayoutOffersEditForEveryKind() {
        assertEquals(ItemKind.entries.toSet(), editableKinds)
    }

    private fun ItemEditorViewModel.formLeaves(key: String, text: TypedText) =
        secrets.getValue(key).detach(text)

    private fun ItemEditorViewModel.formReturns(key: String): TypedText {
        val text = TypedText("")
        secrets.getValue(key).attach(text)
        return text
    }

    @Test
    fun keepEditingAfterTheDiscardPromptBringsTheTypedSecretsBack() {
        val model = editor(ItemKind.Login)
        model.set("title", "Example mail")
        val typed = model.type("password", "fictional-otter-pass")
        model.requestClose()
        assertTrue(model.confirmingDiscard)
        model.formLeaves("password", typed)
        assertEquals(0, typed.length)
        assertFalse(model.secrets.getValue("password").isEmpty)
        model.keepEditing()
        assertEquals("fictional-otter-pass", model.formReturns("password").text())
    }

    @Test
    fun savingFromTheDiscardPromptAfterTheFormLeftKeepsTheTypedSecrets() {
        val model = editor(ItemKind.Login)
        model.set("title", "Example mail")
        val typed = model.type("password", "fictional-otter-pass")
        model.requestClose()
        model.formLeaves("password", typed)
        model.save()
        scheduler.settle()
        assertTrue(model.finished is EditorFinish.Saved)
        assertArrayEquals("fictional-otter-pass".toByteArray(), draft().secrets["password"])
    }

    @Test
    fun theFolderPickerKeepsTheTypedSecrets() {
        val model = editor(ItemKind.WifiNetwork)
        val typed = model.type("password", "fictional-wifi-pass")
        model.openFolderPicker()
        assertTrue(model.pickingFolder)
        model.formLeaves("password", typed)
        model.setFolder(null)
        assertEquals("fictional-wifi-pass", model.formReturns("password").text())
    }

    @Test
    fun discardingAfterTheFormLeftWipesTheParkedSecrets() {
        val model = editor(ItemKind.WifiNetwork)
        val typed = model.type("password", "fictional-wifi-pass")
        model.requestClose()
        model.formLeaves("password", typed)
        val input = model.secrets.getValue("password")
        model.discard()
        assertTrue(input.isEmpty)
        assertEquals(0, input.consume().size)
    }

    @Test
    fun aFailedSaveFromTheDiscardPromptGivesTheSecretsBackWhenTheFormReturns() {
        val model = editor(ItemKind.Login)
        model.set("title", "Example mail")
        val typed = model.type("password", "fictional-otter-pass")
        model.requestClose()
        model.formLeaves("password", typed)
        session().writeFailure = VaultException(VaultErrorKind.StorageFailed)
        model.save()
        scheduler.settle()
        assertFalse(model.confirmingDiscard)
        assertEquals("fictional-otter-pass", model.formReturns("password").text())
    }

    private fun savedLogin(vararg fields: ItemField) = detail(ItemKind.Login, fields = fields.toList())

    @Test
    fun editingALoginKeepsTheBrowserFillingChosenOnTheDesktop() {
        val model = editor(ItemKind.Login, savedLogin(field("matchRule", "never")))
        assertEquals(BrowserFilling.Never, model.browserFilling)
        model.set("username", "otter.river")
        model.saveNow()
        assertEquals("never", draft().field("matchRule"))
    }

    @Test
    fun aChangedBrowserFillingIsSavedAndCountsAsAnEdit() {
        val model = editor(ItemKind.Login, savedLogin(field("matchRule", "site")))
        assertFalse(model.isDirty())
        model.browserFilling = BrowserFilling.Exact
        assertTrue(model.isDirty())
        model.saveNow()
        assertEquals("exact", draft().field("matchRule"))
    }
}

package app.usesesame.android.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import app.usesesame.android.generator.GeneratorEngine
import app.usesesame.android.generator.PasswordOptions
import app.usesesame.android.session.SearchScheduler
import app.usesesame.android.session.SessionHolder
import app.usesesame.android.vault.DraftField
import app.usesesame.android.vault.DraftSecret
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemDraft
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary
import app.usesesame.android.vault.ValidationReason
import app.usesesame.android.vault.VaultErrorKind
import app.usesesame.android.vault.VaultException

const val LOCKED_KEY = "locked"

sealed interface EditorPhase {
    data object Loading : EditorPhase

    data object Ready : EditorPhase

    class Failed(val kind: VaultErrorKind) : EditorPhase
}

sealed interface EditorFinish {
    class Saved(val summary: ItemSummary) : EditorFinish

    data object Discarded : EditorFinish
}

enum class CustomKind(val key: String) {
    Text("text"),
    Secret("secret"),
    Date("date"),
}

class CustomRow internal constructor(
    val sourceIndex: Int?,
    internal val sourceWasSecret: Boolean,
    internal val sourceHadValue: Boolean,
    label: String,
    kind: CustomKind,
    value: String,
) {
    val label = TextFieldState(label)
    val value = TextFieldState(value)
    val secret = PasswordInput()
    var kind by mutableStateOf(kind)
        internal set
    var secretRemoved by mutableStateOf(false)
        internal set

    val keepsStoredSecret: Boolean
        get() = kind == CustomKind.Secret && sourceWasSecret && sourceHadValue

    internal fun wipe() {
        secret.clear()
        label.clearText()
        value.clearText()
    }
}

private data class RowShape(
    val sourceIndex: Int?,
    val label: String,
    val kind: CustomKind,
    val value: String,
    val typed: Boolean,
    val secretRemoved: Boolean,
)

private data class FormShape(
    val texts: Map<String, String>,
    val tags: String,
    val folderId: String?,
    val flags: Map<String, Boolean>,
    val typed: Set<String>,
    val removed: Set<String>,
    val rows: List<RowShape>,
    val browserFilling: BrowserFilling,
)

private class Loaded(val detail: ItemDetail?, val folders: List<Folder>)

private class Built(
    val draft: ItemDraft,
    val copies: List<Pair<PasswordInput, ByteArray>>,
) {
    fun restore() {
        copies.forEach { (input, bytes) -> input.refill(bytes.copyOf()) }
    }

    fun wipeCopies() {
        copies.forEach { it.second.fill(0) }
    }
}

class ItemEditorViewModel(
    private val sessions: SessionHolder,
    private val scheduler: SearchScheduler,
    private val generator: GeneratorEngine,
    private val passwordOptions: () -> PasswordOptions,
    val kind: ItemKind,
    private val itemId: String?,
) : ViewModel() {
    val parts: List<EditorPart> = EditorSpecs.parts(kind)
    val texts: Map<String, TextFieldState> = buildMap {
        EditorSpecs.textParts(kind).forEach { put(it.key, TextFieldState()) }
        if (kind == ItemKind.SecureNote) put(CONTENT_KEY, TextFieldState())
    }
    val tags = TextFieldState()
    val flags = mutableStateMapOf<String, Boolean>()
    val secrets = mutableStateMapOf<String, PasswordInput>()
    val removed = mutableStateSetOf<String>()
    val rows = mutableStateListOf<CustomRow>()

    var phase by mutableStateOf<EditorPhase>(EditorPhase.Loading)
        private set
    var saving by mutableStateOf(false)
        private set
    var storedSecrets by mutableStateOf<Set<String>>(emptySet())
        private set
    var folders by mutableStateOf<List<Folder>>(emptyList())
        private set
    var folderId by mutableStateOf<String?>(null)
        private set
    var pickingFolder by mutableStateOf(false)
    var browserFilling by mutableStateOf(BrowserFilling.Exact)
    var errors by mutableStateOf<Map<String, ValidationReason>>(emptyMap())
        private set
    var notice by mutableStateOf<String?>(null)
        private set
    var failure by mutableStateOf<VaultErrorKind?>(null)
        private set
    var generatorFailed by mutableStateOf(false)
        private set
    var confirmingDiscard by mutableStateOf(false)
        private set
    var finished by mutableStateOf<EditorFinish?>(null)
        private set
    var wasLocked by mutableStateOf(false)
        private set
    var storedTotp by mutableStateOf(false)
        private set

    val isNew: Boolean get() = itemId == null

    private var generation = 0
    private var closed = false
    private var revision: UInt? = null
    private var baseDetail: ItemDetail? = null
    private var initial: FormShape? = null
    private var pending: Built? = null
    private val removeLockListener = sessions.addLockListener { scheduler.runOnMain { lockWipe() } }

    init {
        EditorSpecs.secretParts(kind).forEach { secrets[it.key] = PasswordInput() }
        if (kind == ItemKind.Login) secrets[TOTP_KEY] = PasswordInput()
        if (kind == ItemKind.SecureNote) secrets[CONTENT_KEY] = PasswordInput()
    }

    fun detectKeyType() {
        if (kind != ItemKind.SshKey) return
        val type = texts.getValue("keyType")
        if (type.text.isNotBlank()) return
        val publicKey = texts.getValue("publicKey").text
        val detected = secrets.getValue("privateKey").inspect { detectSshKeyType(publicKey, it) }
            ?: detectSshKeyType(publicKey, "")
        if (detected != null) type.setTextAndPlaceCursorAtEnd(detected)
    }

    fun open() {
        if (closed || phase !is EditorPhase.Loading) return
        load(null)
    }

    private fun load(thenNotice: String?) {
        val expected = ++generation
        phase = EditorPhase.Loading
        scheduler.runInBackground {
            val outcome = try {
                Result.success(
                    sessions.withSession { session ->
                        Loaded(itemId?.let(session::itemDetail), session.folders())
                    },
                )
            } catch (error: VaultException) {
                Result.failure(error)
            }
            scheduler.runOnMain {
                if (expected != generation || closed) return@runOnMain
                outcome.fold(
                    onSuccess = { applyLoaded(it, thenNotice) },
                    onFailure = {
                        val failed = (it as? VaultException)?.kind ?: VaultErrorKind.Internal
                        if (failed != VaultErrorKind.Locked) phase = EditorPhase.Failed(failed)
                    },
                )
            }
        }
    }

    private fun applyLoaded(loaded: Loaded, thenNotice: String?) {
        val detail = loaded.detail
        if (detail != null && detail.kind != kind) {
            phase = EditorPhase.Failed(VaultErrorKind.WrongKind)
            return
        }
        wipeInputs()
        folders = loaded.folders
        baseDetail = detail
        revision = detail?.revision
        wasLocked = false
        storedTotp = detail?.hasTotp == true
        if (kind == ItemKind.SecureNote) secrets[CONTENT_KEY] = PasswordInput()
        if (detail != null) fill(detail)
        notice = thenNotice
        initial = shape()
        phase = EditorPhase.Ready
    }

    private fun fill(detail: ItemDetail) {
        val byKey = detail.fields.associateBy { it.key }
        texts.forEach { (key, state) ->
            val text = when (key) {
                TITLE_KEY -> detail.title
                else -> byKey[key]?.value.orEmpty()
            }
            state.setTextAndPlaceCursorAtEnd(text)
        }
        tags.setTextAndPlaceCursorAtEnd(detail.tags.joinToString(", "))
        folderId = detail.folderId
        browserFilling = BrowserFilling.entries.firstOrNull { it.key == byKey[MATCH_RULE_KEY]?.value }
            ?: BrowserFilling.Exact
        flags[RECOVERY_SWITCH_KEY] = byKey[RECOVERY_SWITCH_KEY]?.value == "true"
        storedSecrets = detail.secrets.filter { it.filled }.map { it.key }.toSet()
        if (kind == ItemKind.SecureNote) {
            wasLocked = detail.secrets.any { it.key == CONTENT_KEY }
            flags[LOCKED_KEY] = wasLocked
        }
        if (kind == ItemKind.CustomRecord) {
            customRowsOf(detail).forEach { rows.add(it) }
        }
    }

    private fun customRowsOf(detail: ItemDetail): List<CustomRow> {
        val indexOf = { key: String -> key.removePrefix("field:").toIntOrNull() }
        val fields = detail.fields.filter { it.key.startsWith("field:") }
        val slots = detail.secrets.filter { it.key.startsWith("field:") }
        val indexes = (fields.mapNotNull { indexOf(it.key) } + slots.mapNotNull { indexOf(it.key) }).distinct().sorted()
        return indexes.map { index ->
            val key = "field:$index"
            val slot = slots.firstOrNull { it.key == key }
            val field = fields.firstOrNull { it.key == key }
            if (slot != null) {
                CustomRow(index, true, slot.filled, slot.label, CustomKind.Secret, "")
            } else {
                CustomRow(index, false, false, field?.label.orEmpty(), CustomKind.Text, field?.value.orEmpty())
            }
        }
    }

    fun setFolder(id: String?) {
        folderId = id
        pickingFolder = false
    }

    fun setFlag(key: String, value: Boolean) {
        if (key == LOCKED_KEY) {
            setLocked(value)
            return
        }
        flags[key] = value
    }

    private fun setLocked(value: Boolean) {
        if (wasLocked || kind != ItemKind.SecureNote || (flags[LOCKED_KEY] ?: false) == value) return
        val text = texts.getValue(CONTENT_KEY)
        if (value) {
            secrets[CONTENT_KEY] = PasswordInput(text.text)
            text.clearText()
        } else {
            val bytes = secrets.getValue(CONTENT_KEY).consume()
            text.setTextAndPlaceCursorAtEnd(String(bytes, Charsets.UTF_8))
            bytes.fill(0)
            secrets[CONTENT_KEY] = PasswordInput()
        }
        flags[LOCKED_KEY] = value
    }

    fun setRemoved(key: String, value: Boolean) {
        if (value) removed.add(key) else removed.remove(key)
    }

    fun generatePassword() {
        val input = secrets[PASSWORD_SLOT] ?: return
        try {
            val generated = generator.generatePassword(passwordOptions())
            if (input.fill(generated)) {
                removed.remove(PASSWORD_SLOT)
                generatorFailed = false
                notice = Copy.GENERATED_NOTICE
            }
        } catch (_: VaultException) {
            notice = null
            generatorFailed = true
        }
    }

    fun addRow() {
        if (rows.size >= MAX_CUSTOM_FIELDS) return
        rows.add(CustomRow(null, false, false, "", CustomKind.Text, ""))
    }

    fun removeRow(row: CustomRow) {
        if (rows.remove(row)) row.wipe()
    }

    fun setRowKind(row: CustomRow, kind: CustomKind) {
        if (row.kind == kind) return
        if (row.kind == CustomKind.Secret) row.secret.clear()
        row.kind = kind
        row.secretRemoved = false
    }

    fun setRowSecretRemoved(row: CustomRow, value: Boolean) {
        row.secretRemoved = value
    }

    fun isDirty(): Boolean = phase is EditorPhase.Ready && initial != shape()

    fun openFolderPicker() {
        if (saving || finished != null) return
        parkSecrets()
        pickingFolder = true
    }

    private fun parkSecrets() {
        secrets.values.forEach { it.park() }
        rows.forEach { it.secret.park() }
    }

    fun requestClose() {
        if (saving || finished != null) return
        if (isDirty()) {
            parkSecrets()
            confirmingDiscard = true
        } else {
            discard()
        }
    }

    fun keepEditing() {
        confirmingDiscard = false
    }

    fun discard() {
        if (saving) return
        confirmingDiscard = false
        wipeInputs()
        finished = EditorFinish.Discarded
    }

    fun save() {
        if (closed || saving || finished != null || phase !is EditorPhase.Ready) return
        confirmingDiscard = false
        failure = null
        notice = null
        val local = localErrors()
        if (local.isNotEmpty()) {
            errors = local
            return
        }
        errors = emptyMap()
        val built = build()
        pending = built
        saving = true
        val expected = generation
        scheduler.runInBackground {
            val outcome = try {
                Result.success(sessions.withSession { it.saveItem(built.draft) })
            } catch (error: VaultException) {
                Result.failure(error)
            }
            scheduler.runOnMain { finishSave(expected, built, outcome) }
        }
    }

    private fun finishSave(expected: Int, built: Built, outcome: Result<ItemSummary>) {
        try {
            if (expected != generation || closed) return
            pending = null
            saving = false
            outcome.fold(
                onSuccess = {
                    wipeInputs()
                    finished = EditorFinish.Saved(it)
                },
                onFailure = { refused(built, (it as? VaultException) ?: VaultException(VaultErrorKind.Internal, it)) },
            )
        } finally {
            built.draft.wipe()
            built.wipeCopies()
        }
    }

    private fun refused(built: Built, error: VaultException) {
        when (error.kind) {
            VaultErrorKind.RevisionConflict -> load(Copy.EDITOR_CONFLICT)
            VaultErrorKind.Locked -> Unit
            VaultErrorKind.ItemNotFound -> {
                wipeInputs()
                phase = EditorPhase.Failed(error.kind)
            }
            VaultErrorKind.Validation -> {
                built.restore()
                val reason = error.reason ?: ValidationReason.Invalid
                errors = mapOf(normalisedKey(error.fieldKey.orEmpty()) to reason)
            }
            else -> {
                built.restore()
                failure = error.kind
            }
        }
    }

    private fun normalisedKey(key: String): String = if (key == "tag") "tags" else key

    private fun localErrors(): Map<String, ValidationReason> {
        val found = linkedMapOf<String, ValidationReason>()
        if (texts.getValue(TITLE_KEY).text.isBlank()) found[TITLE_KEY] = ValidationReason.Required
        rows.forEachIndexed { index, row ->
            if (row.label.text.isBlank()) found["field:$index:label"] = ValidationReason.Required
        }
        return found
    }

    fun placed(key: String): Boolean =
        key in texts || key in secrets || key == "tags" || key == "folderId" ||
            Regex("field:\\d+(:label|:value)?").matches(key)

    private fun build(): Built {
        val copies = mutableListOf<Pair<PasswordInput, ByteArray>>()
        fun take(input: PasswordInput): ByteArray {
            val bytes = input.consume()
            if (bytes.isNotEmpty()) copies.add(input to bytes.copyOf())
            return bytes
        }
        val locked = kind == ItemKind.SecureNote && flags[LOCKED_KEY] == true
        val slots = mutableListOf<DraftSecret>()
        fun slot(key: String, input: PasswordInput) {
            val bytes = take(input)
            when {
                bytes.isNotEmpty() -> slots.add(DraftSecret(key, bytes))
                key in storedSecrets && key !in removed -> slots.add(DraftSecret(key, null))
            }
        }
        EditorSpecs.secretParts(kind).forEach { part -> slot(part.key, secrets.getValue(part.key)) }
        if (locked) slot(CONTENT_KEY, secrets.getValue(CONTENT_KEY))
        rows.forEachIndexed { index, row -> rowSecret(index, row, ::take)?.let(slots::add) }
        var totp: ByteArray? = null
        if (kind == ItemKind.Login) {
            val typed = take(secrets.getValue(TOTP_KEY))
            totp = when {
                typed.isNotEmpty() -> typed
                TOTP_KEY in removed -> ByteArray(0)
                else -> null
            }
        }
        val detail = baseDetail
        val draft = ItemDraft(
            id = itemId,
            kind = kind,
            expectedRevision = revision,
            title = texts.getValue(TITLE_KEY).text.toString(),
            folderId = if (detail == null) folderId else detail.folderId,
            tags = parseTags(tags.text.toString()),
            fields = draftFields(locked),
            secrets = slots,
            totp = totp,
        )
        return Built(draft, copies)
    }

    private fun rowSecret(index: Int, row: CustomRow, take: (PasswordInput) -> ByteArray): DraftSecret? {
        if (row.kind != CustomKind.Secret) return null
        val bytes = take(row.secret)
        return when {
            bytes.isNotEmpty() -> DraftSecret("field:$index", bytes)
            row.keepsStoredSecret && !row.secretRemoved -> DraftSecret("field:$index<-${row.sourceIndex}", null)
            else -> null
        }
    }

    private fun draftFields(locked: Boolean): List<DraftField> = when (kind) {
        ItemKind.Login -> loginFields()
        ItemKind.SecureNote -> if (locked) {
            listOf(DraftField(LOCKED_KEY, "true"))
        } else {
            listOf(DraftField(CONTENT_KEY, text(CONTENT_KEY)))
        }
        ItemKind.CustomRecord -> customFields()
        else -> EditorSpecs.textParts(kind)
            .filter { it.key != TITLE_KEY }
            .map { DraftField(it.key, text(it.key)) }
    }

    private fun loginFields(): List<DraftField> = buildList {
        add(DraftField("url", text("url")))
        text(URLS_KEY).lines().map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { add(DraftField(URLS_KEY, it)) }
        listOf("username", "email", NOTES_FIELD_KEY, "recoveryEmail", "recoveryPhone")
            .forEach { add(DraftField(it, text(it))) }
        add(DraftField(RECOVERY_SWITCH_KEY, (flags[RECOVERY_SWITCH_KEY] == true).toString()))
        add(DraftField(MATCH_RULE_KEY, browserFilling.key))
    }

    private fun customFields(): List<DraftField> = buildList {
        rows.forEachIndexed { index, row ->
            add(DraftField("field:$index:label", row.label.text.toString()))
            add(DraftField("field:$index:kind", row.kind.key))
            if (row.kind != CustomKind.Secret) add(DraftField("field:$index:value", row.value.text.toString()))
        }
        add(DraftField(NOTES_FIELD_KEY, text(NOTES_FIELD_KEY)))
    }

    private fun text(key: String): String = texts[key]?.text?.toString().orEmpty()

    private fun shape() = FormShape(
        texts = texts.mapValues { it.value.text.toString() },
        tags = tags.text.toString(),
        folderId = folderId,
        flags = flags.toMap(),
        typed = secrets.filterValues { !it.isEmpty }.keys,
        removed = removed.toSet(),
        rows = rows.map {
            RowShape(
                it.sourceIndex,
                it.label.text.toString(),
                it.kind,
                it.value.text.toString(),
                !it.secret.isEmpty,
                it.secretRemoved,
            )
        },
        browserFilling = browserFilling,
    )

    private fun wipeInputs() {
        texts.values.forEach { it.clearText() }
        tags.clearText()
        secrets.values.forEach { it.clear() }
        rows.forEach { it.wipe() }
        rows.clear()
        removed.clear()
        flags.clear()
        browserFilling = BrowserFilling.Exact
        errors = emptyMap()
        notice = null
        failure = null
        generatorFailed = false
        pending?.wipeCopies()
        pending = null
        initial = null
    }

    private fun lockWipe() {
        if (closed) return
        generation += 1
        wipeInputs()
        saving = false
        confirmingDiscard = false
        pickingFolder = false
        storedSecrets = emptySet()
        storedTotp = false
        folders = emptyList()
        folderId = null
        baseDetail = null
        revision = null
        wasLocked = false
        phase = EditorPhase.Loading
    }

    override fun onCleared() = release()

    fun release() {
        if (closed) return
        closed = true
        removeLockListener()
        generation += 1
        wipeInputs()
        scheduler.shutdown()
    }
}

fun parseTags(text: String): List<String> =
    text.split(',').map { it.trim() }.filter { it.isNotEmpty() }

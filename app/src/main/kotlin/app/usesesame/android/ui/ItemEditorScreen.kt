package app.usesesame.android.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.VaultErrorKind

private val recoveryGroup = setOf(BACKUP_CODES_SLOT, "recoveryEmail", "recoveryPhone")

@Composable
fun ItemEditorScreen(model: ItemEditorViewModel) {
    val phase = model.phase
    BackHandler {
        when {
            model.pickingFolder -> model.pickingFolder = false
            else -> model.requestClose()
        }
    }
    when {
        phase is EditorPhase.Loading -> EditorMessage(model, Copy.LOADING, null)
        phase is EditorPhase.Failed -> EditorMessage(
            model,
            null,
            if (phase.kind == VaultErrorKind.ItemNotFound) Copy.ITEM_GONE else Copy.errorMessage(phase.kind),
        )
        model.confirmingDiscard -> DiscardScreen(model)
        model.pickingFolder -> FolderChoiceScreen(
            title = Copy.FIELD_FOLDER,
            folders = model.folders,
            currentId = model.folderId,
            onPick = model::setFolder,
            onClose = { model.pickingFolder = false },
        )
        else -> EditorForm(model)
    }
}

@Composable
private fun EditorMessage(model: ItemEditorViewModel, loading: String?, failure: String?) {
    ScrollingScreenFrame {
        TextAction(Copy.CANCEL, model::requestClose)
        Spacer(Modifier.height(Spacing.s3))
        ScreenTitle(editorTitle(model))
        Spacer(Modifier.height(Spacing.s3))
        loading?.let { MetaText(it) }
        ErrorText(failure)
    }
}

private fun editorTitle(model: ItemEditorViewModel): String =
    if (model.isNew) Copy.newItemTitle(model.kind) else Copy.editItemTitle(model.kind)

@Composable
private fun DiscardScreen(model: ItemEditorViewModel) {
    AnchoredScreenFrame(
        bottom = {
            ButtonStack {
                PrimaryButton(Copy.SAVE, model::save, enabled = !model.saving)
                SecondaryButton(Copy.DISCARD, model::discard, enabled = !model.saving)
                TextAction(Copy.KEEP_EDITING, model::keepEditing, Modifier.fillMaxWidth())
            }
        },
    ) {
        ScreenTitle(Copy.DISCARD_TITLE)
        Spacer(Modifier.height(Spacing.s3))
        BodyText(Copy.DISCARD_BODY)
    }
}

@Composable
private fun EditorForm(model: ItemEditorViewModel) {
    if (model.kind == ItemKind.SshKey) {
        LaunchedEffect(model) {
            snapshotFlow { model.texts.getValue("publicKey").text.toString() }.collect { model.detectKeyType() }
        }
    }
    AnchoredScreenFrame(
        bottom = {
            PrimaryButton(if (model.saving) Copy.SAVING else Copy.SAVE, model::save, enabled = !model.saving)
        },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScreenTitle(editorTitle(model), Modifier.weight(1f))
            TextAction(Copy.CANCEL, model::requestClose, enabled = !model.saving)
        }
        Spacer(Modifier.height(Spacing.s3))
        EditorNotices(model)
        FormColumn {
            val hideRecovery = model.flags[RECOVERY_SWITCH_KEY] == true
            model.parts.forEach { part ->
                if (hideRecovery && part.key() in recoveryGroup) return@forEach
                PartView(model, part)
            }
        }
        Spacer(Modifier.height(Spacing.s5))
    }
}

private fun EditorPart.key(): String? = when (this) {
    is EditorPart.Text -> key
    is EditorPart.Secret -> key
    else -> null
}

@Composable
private fun EditorNotices(model: ItemEditorViewModel) {
    model.notice?.let { MetaText(it, Modifier.padding(bottom = Spacing.s3)) }
    ErrorText(model.failure?.let(Copy::errorMessage), Modifier.padding(bottom = Spacing.s3))
    if (model.generatorFailed) ErrorText(Copy.GENERATOR_FAILED, Modifier.padding(bottom = Spacing.s3))
    model.errors.filterKeys { !model.placed(it) }.forEach { (key, reason) ->
        ErrorText(Copy.validationMessage(reason, key, Copy.errorLabel(key)), Modifier.padding(bottom = Spacing.s3))
    }
}

@Composable
private fun PartView(model: ItemEditorViewModel, part: EditorPart) {
    when (part) {
        is EditorPart.Text -> Column {
            TextInputField(
                state = model.texts.getValue(part.key),
                label = part.label,
                hint = part.hint,
                error = model.errors[part.key]?.let { Copy.validationMessage(it, part.key, part.label) },
                maxLength = part.maxLength,
                multiline = part.multiline,
                monospace = part.monospace,
                entry = part.entry,
            )
            if (model.kind == ItemKind.WifiNetwork && part.key == "securityType") {
                wifiSecuritySuggestions.forEach { suggestion ->
                    TextAction(suggestion, { model.texts.getValue(part.key).setTextAndPlaceCursorAtEnd(suggestion) })
                }
            }
        }
        is EditorPart.Secret -> SecretEntry(
            model = model,
            key = part.key,
            label = part.label,
            hint = part.hint,
            multiline = part.multiline,
            generates = part.generates,
            removable = !(model.kind == ItemKind.Login && part.key == PASSWORD_SLOT),
        )
        is EditorPart.Switch -> ToggleRow(
            label = part.label,
            hint = part.hint,
            checked = model.flags[part.key] == true,
            enabled = true,
            onChange = { model.setFlag(part.key, it) },
        )
        is EditorPart.Section -> Column {
            SectionLabel(part.label, Modifier.padding(top = Spacing.s3))
            part.hint?.let { MetaText(it, Modifier.padding(top = Spacing.s1)) }
        }
        EditorPart.Tags -> TextInputField(
            state = model.tags,
            label = Copy.FIELD_TAGS,
            hint = Copy.FIELD_TAGS_HINT,
            error = model.errors["tags"]?.let { Copy.validationMessage(it, "tags", Copy.FIELD_TAGS) },
            maxLength = MAX_TAGS_LENGTH,
        )
        EditorPart.Folder -> if (model.isNew) {
            val name = model.folders.firstOrNull { it.id == model.folderId }?.name ?: Copy.NO_FOLDER
            ValueRow(Copy.FIELD_FOLDER, name, onClick = model::openFolderPicker)
        }
        EditorPart.Totp -> SecretEntry(
            model = model,
            key = TOTP_KEY,
            label = Copy.FIELD_TOTP,
            hint = Copy.FIELD_TOTP_HINT,
            multiline = false,
            generates = false,
            removable = true,
            stored = model.storedTotp,
        )
        EditorPart.NoteContent -> NoteContentView(model)
        EditorPart.CustomFields -> CustomFieldsView(model)
    }
}

@Composable
private fun SecretEntry(
    model: ItemEditorViewModel,
    key: String,
    label: String,
    hint: String?,
    multiline: Boolean,
    generates: Boolean,
    removable: Boolean,
    stored: Boolean = key in model.storedSecrets,
) {
    val input = model.secrets.getValue(key)
    val reason = model.errors[key]
    val isRemoved = key in model.removed
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s1)) {
        key(input) {
            PasswordField(
                input = input,
                label = label,
                multiline = multiline,
                autoFocus = false,
                invalid = reason != null,
                onChanged = if (model.kind == ItemKind.SshKey && key == "privateKey") model::detectKeyType else null,
            )
        }
        ErrorText(reason?.let { Copy.validationMessage(it, key, label) })
        if (hint != null) MetaText(hint)
        if (generates) TextAction(Copy.GENERATE, model::generatePassword)
        if (stored) StoredSecretNotice(isRemoved, removable) { model.setRemoved(key, it) }
    }
}

@Composable
private fun StoredSecretNotice(removed: Boolean, removable: Boolean, onRemoved: (Boolean) -> Unit) {
    MetaText(Copy.secretStoredHint(removed && removable))
    if (removable) {
        if (removed) {
            TextAction(Copy.SECRET_KEEP, { onRemoved(false) })
        } else {
            TextAction(Copy.SECRET_REMOVE, { onRemoved(true) })
        }
    }
}

@Composable
private fun NoteContentView(model: ItemEditorViewModel) {
    val locked = model.flags[LOCKED_KEY] == true
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s4)) {
        if (locked) {
            SecretEntry(
                model = model,
                key = CONTENT_KEY,
                label = Copy.FIELD_NOTE_CONTENT,
                hint = null,
                multiline = true,
                generates = false,
                removable = false,
                stored = CONTENT_KEY in model.storedSecrets,
            )
        } else {
            TextInputField(
                state = model.texts.getValue(CONTENT_KEY),
                label = Copy.FIELD_NOTE_CONTENT,
                error = model.errors[CONTENT_KEY]?.let { Copy.validationMessage(it, CONTENT_KEY, Copy.FIELD_NOTE_CONTENT) },
                maxLength = 20_000,
                multiline = true,
            )
        }
        ToggleRow(
            label = Copy.FIELD_NOTE_LOCK,
            hint = if (model.wasLocked) Copy.FIELD_NOTE_LOCKED_HINT else null,
            checked = locked,
            enabled = !model.wasLocked,
            onChange = { model.setFlag(LOCKED_KEY, it) },
        )
    }
}

@Composable
private fun CustomFieldsView(model: ItemEditorViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s4)) {
        Column {
            SectionLabel(Copy.SECTION_FIELDS, Modifier.padding(top = Spacing.s3))
            MetaText(Copy.SECTION_FIELDS_HINT, Modifier.padding(top = Spacing.s1))
        }
        model.rows.forEachIndexed { index, row ->
            key(row) { CustomRowView(model, index, row) }
        }
        if (model.rows.size < MAX_CUSTOM_FIELDS) SecondaryButton(Copy.ADD_FIELD, model::addRow)
    }
}

@Composable
private fun CustomRowView(model: ItemEditorViewModel, index: Int, row: CustomRow) {
    val position = index + 1
    val labelText = Copy.customFieldRowLabel(position, Copy.FIELD_CUSTOM_LABEL.lowercase())
    val valueText = Copy.customFieldRowLabel(position, Copy.FIELD_CUSTOM_VALUE.lowercase())
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s2)) {
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        TextInputField(
            state = row.label,
            label = labelText,
            error = model.errors["field:$index:label"]?.let { Copy.validationMessage(it, "field:$index:label", labelText) },
            maxLength = MAX_CUSTOM_LABEL_LENGTH,
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s2),
            modifier = Modifier
                .fillMaxWidth()
                .selectableGroup()
                .semantics { contentDescription = Copy.customFieldRowLabel(position, Copy.FIELD_CUSTOM_KIND.lowercase()) },
        ) {
            CustomKind.entries.forEach { kind ->
                ChoiceChip(Copy.customKindLabel(kind.key), row.kind == kind) { model.setRowKind(row, kind) }
            }
        }
        val valueReason = model.errors["field:$index:value"] ?: model.errors["field:$index"]
        if (row.kind == CustomKind.Secret) {
            key(row.secret) {
                PasswordField(
                    input = row.secret,
                    label = valueText,
                    autoFocus = false,
                    invalid = valueReason != null,
                )
            }
            ErrorText(valueReason?.let { Copy.validationMessage(it, "field:$index", valueText) })
            if (row.keepsStoredSecret) StoredSecretNotice(row.secretRemoved, true) { model.setRowSecretRemoved(row, it) }
        } else {
            TextInputField(
                state = row.value,
                label = valueText,
                hint = if (row.kind == CustomKind.Date) Copy.CUSTOM_DATE_HINT else null,
                error = valueReason?.let { Copy.validationMessage(it, "field:$index:value", valueText) },
                maxLength = MAX_CUSTOM_VALUE_LENGTH,
            )
        }
        TextAction(
            Copy.REMOVE_FIELD,
            { model.removeRow(row) },
            Modifier.semantics { contentDescription = Copy.customFieldRowLabel(position, Copy.REMOVE.lowercase()) },
            destructive = true,
        )
    }
}

@Composable
fun FolderChoiceScreen(
    title: String,
    folders: List<Folder>,
    currentId: String?,
    onPick: (String?) -> Unit,
    onClose: () -> Unit,
    error: String? = null,
) {
    ScrollingScreenFrame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScreenTitle(title, Modifier.weight(1f))
            TextAction(Copy.CANCEL, onClose)
        }
        ErrorText(error)
        Spacer(Modifier.height(Spacing.s3))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        ChoiceListRow(Copy.NO_FOLDER, currentId == null) { onPick(null) }
        folders.forEach { folder ->
            ChoiceListRow(folder.name, currentId == folder.id) { onPick(folder.id) }
        }
        if (folders.isEmpty()) MetaText(Copy.NO_FOLDERS, Modifier.padding(vertical = Spacing.s4))
    }
}

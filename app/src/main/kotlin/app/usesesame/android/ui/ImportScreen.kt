package app.usesesame.android.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.ImportAccounting
import app.usesesame.android.vault.ImportFormat

class ImportUi(
    val stage: ImportStage,
    val formats: List<ImportFormat>,
    val selectedId: String,
    val skipExactDuplicates: Boolean,
    val error: String?,
)

class ImportActions(
    val onBack: () -> Unit,
    val onSelectFormat: (String) -> Unit,
    val onChooseFile: () -> Unit,
    val onOpenDatabase: () -> Unit,
    val onSkipDuplicates: (Boolean) -> Unit,
    val onConfirm: () -> Unit,
    val onChooseAnother: () -> Unit,
    val onDone: () -> Unit,
)

@Composable
fun ImportScreen(ui: ImportUi, password: PasswordInput, actions: ImportActions) {
    when (val stage = ui.stage) {
        ImportStage.Choose, ImportStage.Reading -> ChooseStage(ui, stage == ImportStage.Reading, actions)
        is ImportStage.Password -> DatabaseStage(ui.error, stage, password, actions)
        is ImportStage.Review -> ReviewStage(ui, stage, actions)
        is ImportStage.Done -> DoneStage(ui, stage, actions)
    }
}

@Composable
private fun ChooseStage(ui: ImportUi, reading: Boolean, actions: ImportActions) {
    PageScreen(
        header = { PageHeader(ImportCopy.TITLE, onBack = if (reading) null else actions.onBack) },
        bottom = {
            ErrorText(ui.error)
            Spacer(Modifier.height(Spacing.s2))
            PrimaryButton(
                text = when {
                    reading -> ImportCopy.READING
                    ui.selectedId == ImportCopy.KEEPASS_DATABASE_ID -> ImportCopy.CHOOSE_DATABASE
                    else -> ImportCopy.CHOOSE_FILE
                },
                onClick = actions.onChooseFile,
                enabled = !reading && ui.formats.isNotEmpty(),
            )
            MetaText(ImportCopy.CHOOSE_FILE_HINT, Modifier.padding(top = Spacing.s2))
        },
    ) {
        BodyText(ImportCopy.INTRO)
        Spacer(Modifier.height(Spacing.s4))
        SectionLabel(ImportCopy.FORMAT_LABEL)
        CardList(
            rows = ui.formats,
            modifier = Modifier
                .padding(top = Spacing.s3)
                .selectableGroup()
                .semantics { contentDescription = ImportCopy.FORMAT_LABEL },
        ) { format ->
            FormatRow(
                name = format.name,
                selected = format.id == ui.selectedId,
                enabled = !reading,
                onClick = { actions.onSelectFormat(format.id) },
            )
        }
        when (ui.selectedId) {
            ImportCopy.BITWARDEN_CSV_ID -> BetterFormat(
                ImportCopy.BITWARDEN_CSV_NOTE,
                ImportCopy.USE_BITWARDEN_JSON,
            ) { actions.onSelectFormat(ImportCopy.BITWARDEN_JSON_ID) }
            ImportCopy.KEEPASS_CSV_ID -> BetterFormat(
                ImportCopy.KEEPASS_CSV_NOTE,
                ImportCopy.USE_KEEPASS_DATABASE,
            ) { actions.onSelectFormat(ImportCopy.KEEPASS_DATABASE_ID) }
        }
        Spacer(Modifier.height(Spacing.s3))
    }
}

@Composable
private fun BetterFormat(note: String, action: String, onUse: () -> Unit) {
    Spacer(Modifier.height(Spacing.s3))
    MetaText(note)
    TextAction(action, onUse, Modifier.offset(x = -Spacing.s3))
}

@Composable
private fun DatabaseStage(
    error: String?,
    stage: ImportStage.Password,
    password: PasswordInput,
    actions: ImportActions,
) {
    PasswordScreen(
        title = ImportCopy.OPEN_DATABASE_TITLE,
        body = null,
        actionLabel = if (stage.checking) ImportCopy.OPENING_DATABASE else ImportCopy.OPEN_DATABASE,
        password = password,
        error = error,
        busy = stage.checking,
        onAction = actions.onOpenDatabase,
        secondaryLabel = ImportCopy.CHOOSE_ANOTHER,
        onSecondary = actions.onChooseAnother,
        fieldLabel = ImportCopy.DATABASE_PASSWORD,
        onBack = actions.onBack,
        subtitle = stage.fileName.takeIf { it.isNotBlank() },
    )
}

@Composable
private fun FormatRow(name: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val colors = SesameTheme.colors
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 56.dp)
            .padding(vertical = Spacing.s2),
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleSmall,
            color = if (enabled) colors.text else colors.textMuted,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(Spacing.s3))
        CheckMark(checked = selected, round = true)
    }
}

@Composable
private fun ReviewStage(ui: ImportUi, review: ImportStage.Review, actions: ImportActions) {
    val preview = review.preview
    val adding = review.adding
    val authenticator = ui.formats.firstOrNull { it.id == ui.selectedId }?.authenticator == true
    PageScreen(
        header = { PageHeader(ImportCopy.CHECK_TITLE, onBack = if (adding) null else actions.onBack) },
        bottom = {
            ErrorText(ui.error)
            Spacer(Modifier.height(Spacing.s2))
            ButtonStack {
                PrimaryButton(if (adding) ImportCopy.ADDING else ImportCopy.ADD, actions.onConfirm, enabled = !adding)
                SecondaryButton(ImportCopy.CHOOSE_ANOTHER, actions.onChooseAnother, enabled = !adding)
            }
        },
    ) {
        if (review.fileName.isNotBlank()) {
            MetaText(review.fileName)
            Spacer(Modifier.height(Spacing.s4))
        }
        SectionLabel(
            ImportCopy.heading(preview, authenticator),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        MetaText(ImportCopy.CHECK_HINT, Modifier.padding(top = 2.dp))
        if (ImportCopy.showAccounting(preview.accounting, authenticator)) {
            Spacer(Modifier.height(Spacing.s4))
            AccountingSection(preview.accounting, authenticator)
        }
        Spacer(Modifier.height(Spacing.s4))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        ImportCopy.previewRows(preview).forEach { row -> CountRow(row.label, row.count) }
        ImportCopy.notes(preview, ui.selectedId, authenticator).forEach { note ->
            Spacer(Modifier.height(Spacing.s4))
            Text(
                text = note.title,
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
            )
            MetaText(note.body, Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.height(Spacing.s4))
        ToggleRow(
            label = ImportCopy.SKIP_DUPLICATES,
            hint = ImportCopy.SKIP_DUPLICATES_HINT,
            checked = ui.skipExactDuplicates,
            enabled = !adding,
            onChange = actions.onSkipDuplicates,
        )
        if (ui.selectedId != ImportCopy.KEEPASS_DATABASE_ID) {
            MetaText(ImportCopy.DELETE_EXPORT, Modifier.padding(top = Spacing.s3))
        }
        Spacer(Modifier.height(Spacing.s3))
    }
}

@Composable
private fun AccountingSection(accounting: ImportAccounting, authenticator: Boolean) {
    val colors = SesameTheme.colors
    SectionLabel(ImportCopy.ACCOUNTING_HEADING)
    Spacer(Modifier.height(Spacing.s2))
    HorizontalDivider(color = colors.borderSoft)
    ImportCopy.accountingGroups(accounting).forEach { group ->
        CountRow(group.label, group.count)
        group.reasons.forEach { reason ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = Spacing.s4, bottom = Spacing.s2),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                MetaText(reason.label, Modifier.weight(1f))
                Spacer(Modifier.width(Spacing.s3))
                MetaText(reason.count.toString())
            }
        }
    }
    CountRow(ImportCopy.accountingTotalLabel(), accounting.supplied)
    val note = ImportCopy.keepSourceNote(accounting, authenticator)
    if (note.isNotEmpty()) {
        MetaText(note, Modifier.padding(top = Spacing.s3))
    }
}

@Composable
private fun CountRow(label: String, count: Int) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = Spacing.s3),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                color = SesameTheme.colors.text,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(Spacing.s3))
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
            )
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
private fun DoneStage(ui: ImportUi, done: ImportStage.Done, actions: ImportActions) {
    PageScreen(
        header = { PageHeader(ImportCopy.DONE_TITLE) },
        bottom = { PrimaryButton(ImportCopy.DONE, actions.onDone) },
    ) {
        BodyText(
            ImportCopy.resultMessage(done.result),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (done.result.safetyCopy.isNotEmpty()) {
            Spacer(Modifier.height(Spacing.s4))
            BodyText(ImportCopy.SAFETY_COPY_KEPT)
        }
        if (ui.selectedId != ImportCopy.KEEPASS_DATABASE_ID) {
            Spacer(Modifier.height(Spacing.s4))
            BodyText(ImportCopy.DELETE_EXPORT)
        }
    }
}

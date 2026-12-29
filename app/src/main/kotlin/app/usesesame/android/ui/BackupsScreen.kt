package app.usesesame.android.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.SafetyCopy

class BackupsUi(
    val stage: BackupsStage,
    val status: BackupStatus?,
    val safetyCopies: List<SafetyCopy>?,
    val error: String?,
    val notice: String?,
    val passwordError: String?,
    val saving: Boolean,
    val deleteCandidate: SafetyCopy?,
    val deleting: Boolean,
)

class BackupsActions(
    val onBack: () -> Unit,
    val onCreate: () -> Unit,
    val onChooseBackup: () -> Unit,
    val onCheck: () -> Unit,
    val onReplace: () -> Unit,
    val onCancel: () -> Unit,
    val onRestore: (SafetyCopy) -> Unit,
    val onRequestDelete: (SafetyCopy) -> Unit,
    val onConfirmDelete: () -> Unit,
    val onKeep: () -> Unit,
)

@Composable
fun BackupsScreen(
    ui: BackupsUi,
    password: PasswordInput,
    actions: BackupsActions,
    onSelect: (Destination) -> Unit,
) {
    when (val stage = ui.stage) {
        BackupsStage.Overview, BackupsStage.Opening -> MainFrame(Destination.Backups, onSelect) {
            OverviewStage(ui, stage == BackupsStage.Opening, actions)
        }
        is BackupsStage.Password -> PasswordStage(ui, stage, password, actions)
        is BackupsStage.Review -> ReviewStage(ui.error, stage, actions)
    }
}

@Composable
private fun OverviewStage(ui: BackupsUi, opening: Boolean, actions: BackupsActions) {
    val busy = opening || ui.saving || ui.deleting
    val status = ui.status
    TabScreen(
        header = { PageHeader(BackupCopy.TITLE, display = true) },
        toast = { NoticeToast(ui.notice, rememberToasts()) },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = Spacing.s5),
        ) {
            ErrorText(ui.error, Modifier.padding(bottom = Spacing.s3))
            Verdict(
                title = BackupCopy.CREATE_HEADING,
                detail = BackupCopy.CREATE_BODY,
                marked = 0,
                icon = R.drawable.ic_backups,
            ) {
                Key(
                    onClick = actions.onCreate,
                    colors = goldKey(),
                    modifier = Modifier.padding(top = Spacing.s4),
                    enabled = !busy,
                ) { ink -> KeyLabel(if (ui.saving) BackupCopy.CREATING else BackupCopy.CREATE_ACTION, ink) }
            }
            CardHeading(BackupCopy.STORED_HEADING)
            Card {
                if (status == null) {
                    MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                } else {
                    BackupFact(BackupCopy.stored(status), BackupCopy.storedSince(status))
                    HorizontalDivider(color = SesameTheme.colors.borderSoft)
                    BackupFact(BackupCopy.CHANGES_HEADING, BackupCopy.changes(status))
                }
            }
            CardHeading(BackupCopy.REPLACE_HEADING)
            Card {
                MetaText(BackupCopy.REPLACE_BODY, Modifier.padding(vertical = Spacing.s4))
                SecondaryButton(
                    text = if (opening) BackupCopy.OPENING else BackupCopy.CHOOSE_ACTION,
                    onClick = actions.onChooseBackup,
                    modifier = Modifier.padding(bottom = Spacing.s4),
                    enabled = !busy,
                )
            }
            CardHeading(BackupCopy.SAFETY_HEADING)
            SafetyCopies(ui, busy, actions)
        }
    }
}

@Composable
private fun CardHeading(text: String) {
    SectionLabel(text, Modifier.padding(top = Spacing.s5, bottom = Spacing.s3))
}

@Composable
private fun BackupFact(title: String, detail: String) {
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s3)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = SesameTheme.colors.text)
        MetaText(detail, Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun SafetyCopies(ui: BackupsUi, busy: Boolean, actions: BackupsActions) {
    val copies = ui.safetyCopies
    Card {
        MetaText(
            text = when {
                copies == null -> Copy.LOADING
                copies.isEmpty() -> BackupCopy.NO_SAFETY_COPIES
                else -> BackupCopy.SAFETY_BODY
            },
            modifier = Modifier.padding(vertical = Spacing.s4),
        )
        copies.orEmpty().forEach { copy ->
            HorizontalDivider(color = SesameTheme.colors.borderSoft)
            SafetyCopyRow(copy, ui.deleteCandidate?.name == copy.name, busy, ui.deleting, actions)
        }
    }
}

@Composable
private fun SafetyCopyRow(
    copy: SafetyCopy,
    confirming: Boolean,
    busy: Boolean,
    deleting: Boolean,
    actions: BackupsActions,
) {
    val title = BackupCopy.safetyCopyTitle(copy)
    val whenText = BackupCopy.safetyCopyWhen(copy)
    Column(Modifier.fillMaxWidth().padding(top = Spacing.s3, bottom = Spacing.s1)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = SesameTheme.colors.text)
        MetaText(if (confirming) BackupCopy.DELETE_QUESTION else whenText, Modifier.padding(top = 2.dp))
        Row(Modifier.offset(x = -Spacing.s3)) {
            if (confirming) {
                TextAction(
                    BackupCopy.DELETE,
                    actions.onConfirmDelete,
                    Modifier.semantics { contentDescription = "${BackupCopy.DELETE} $title, $whenText" },
                    enabled = !deleting,
                    destructive = true,
                )
                TextAction(BackupCopy.KEEP, actions.onKeep, enabled = !deleting)
            } else {
                TextAction(
                    BackupCopy.RESTORE,
                    { actions.onRestore(copy) },
                    Modifier.semantics { contentDescription = "${BackupCopy.RESTORE} $title, $whenText" },
                    enabled = !busy,
                )
                TextAction(
                    BackupCopy.DELETE,
                    { actions.onRequestDelete(copy) },
                    Modifier.semantics { contentDescription = "${BackupCopy.DELETE} $title, $whenText" },
                    enabled = !busy,
                )
            }
        }
    }
}

@Composable
private fun PasswordStage(
    ui: BackupsUi,
    stage: BackupsStage.Password,
    password: PasswordInput,
    actions: BackupsActions,
) {
    val source = stage.source
    val subtitle = when (source) {
        is BackupSource.File -> source.name.takeIf { it.isNotBlank() }
        is BackupSource.Safety ->
            "${BackupCopy.safetyCopyTitle(source.copy)}, ${BackupCopy.safetyCopyWhen(source.copy)}"
    }
    PasswordScreen(
        title = BackupCopy.PASSWORD_TITLE,
        body = BackupCopy.passwordBody(source is BackupSource.Safety),
        actionLabel = BackupCopy.CHECK_ACTION,
        password = password,
        error = ui.passwordError,
        busy = stage.checking,
        onAction = actions.onCheck,
        secondaryLabel = null,
        onSecondary = actions.onBack,
        onBack = if (stage.checking) null else actions.onBack,
        subtitle = subtitle,
    )
}

@Composable
private fun ReviewStage(error: String?, stage: BackupsStage.Review, actions: BackupsActions) {
    val inspection: BackupInspection = stage.inspection
    val replacing = stage.replacing
    PageScreen(
        header = { PageHeader(BackupCopy.REVIEW_TITLE, onBack = if (replacing) null else actions.onCancel) },
        bottom = {
            ErrorText(error)
            Spacer(Modifier.height(Spacing.s2))
            ButtonStack {
                PrimaryButton(
                    if (replacing) BackupCopy.REPLACING else BackupCopy.REPLACE_CONFIRM,
                    actions.onReplace,
                    enabled = !replacing,
                )
            }
        },
    ) {
        SectionLabel(BackupCopy.reviewHeading(inspection))
        MetaText(BackupCopy.reviewSummary(inspection), Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(Spacing.s3))
        BodyText(
            BackupCopy.caseMessage(inspection),
            Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (!inspection.setupComplete) {
            Spacer(Modifier.height(Spacing.s3))
            BodyText(BackupCopy.SETUP_UNFINISHED)
        }
        Spacer(Modifier.height(Spacing.s3))
        MetaText(BackupCopy.AFTER_REPLACE)
    }
}

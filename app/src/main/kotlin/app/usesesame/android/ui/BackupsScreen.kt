package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.BackupInspection
import app.usesesame.android.vault.BackupStatus
import app.usesesame.android.vault.SafetyCopy

private val SectionIconSize = 24.dp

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
fun BackupsScreen(ui: BackupsUi, password: PasswordInput, actions: BackupsActions) {
    when (val stage = ui.stage) {
        BackupsStage.Overview, BackupsStage.Opening -> OverviewStage(ui, stage == BackupsStage.Opening, actions)
        is BackupsStage.Password -> PasswordStage(ui, stage, password, actions)
        is BackupsStage.Review -> ReviewStage(ui.error, stage, actions)
    }
}

@Composable
private fun OverviewStage(ui: BackupsUi, opening: Boolean, actions: BackupsActions) {
    val busy = opening || ui.saving || ui.deleting
    PageScreen(header = { PageHeader(BackupCopy.TITLE, onBack = if (busy) null else actions.onBack) }) {
        ErrorText(ui.error, Modifier.padding(top = Spacing.s2))
        ui.notice?.let {
            BodyText(it, Modifier.padding(top = Spacing.s2).semantics { liveRegion = LiveRegionMode.Polite })
        }
        Spacer(Modifier.height(Spacing.s4))
        BackupSectionHeader(R.drawable.ic_device_phone, BackupCopy.STORED_HEADING)
        val status = ui.status
        if (status == null) {
            MetaText(Copy.LOADING, Modifier.padding(top = Spacing.s1))
        } else {
            BodyText(BackupCopy.stored(status), Modifier.padding(top = Spacing.s1))
            MetaText(BackupCopy.storedSince(status), Modifier.padding(top = 2.dp))
            Text(
                text = BackupCopy.CHANGES_HEADING,
                style = MaterialTheme.typography.labelMedium,
                color = SesameTheme.colors.textMuted,
                modifier = Modifier
                    .padding(top = Spacing.s3)
                    .semantics { heading() },
            )
            BodyText(BackupCopy.changes(status), Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.height(Spacing.s5))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        Spacer(Modifier.height(Spacing.s4))
        BackupSectionHeader(R.drawable.ic_backup_create, BackupCopy.CREATE_HEADING)
        MetaText(BackupCopy.CREATE_BODY, Modifier.padding(top = Spacing.s1, bottom = Spacing.s3))
        PrimaryButton(
            text = if (ui.saving) BackupCopy.CREATING else BackupCopy.CREATE_ACTION,
            onClick = actions.onCreate,
            enabled = !busy,
        )
        Spacer(Modifier.height(Spacing.s5))
        BackupSectionHeader(R.drawable.ic_backup_replace, BackupCopy.REPLACE_HEADING)
        MetaText(BackupCopy.REPLACE_BODY, Modifier.padding(top = Spacing.s1, bottom = Spacing.s3))
        SecondaryButton(
            text = if (opening) BackupCopy.OPENING else BackupCopy.REPLACE_ACTION,
            onClick = actions.onChooseBackup,
            enabled = !busy,
        )
        Spacer(Modifier.height(Spacing.s5))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        Spacer(Modifier.height(Spacing.s4))
        BackupSectionHeader(R.drawable.ic_backup_safety, BackupCopy.SAFETY_HEADING)
        MetaText(BackupCopy.SAFETY_BODY, Modifier.padding(top = Spacing.s1))
        SafetyCopies(ui, busy, actions)
        Spacer(Modifier.height(Spacing.s4))
    }
}

@Composable
private fun BackupSectionHeader(@DrawableRes icon: Int, title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = null,
            tint = SesameTheme.colors.textMuted,
            modifier = Modifier.size(SectionIconSize),
        )
        Spacer(Modifier.width(Spacing.s2))
        SectionLabel(title, Modifier.weight(1f))
    }
}

@Composable
private fun SafetyCopies(ui: BackupsUi, busy: Boolean, actions: BackupsActions) {
    val copies = ui.safetyCopies
    Spacer(Modifier.height(Spacing.s2))
    if (copies == null) {
        MetaText(Copy.LOADING)
        return
    }
    if (copies.isEmpty()) {
        MetaText(BackupCopy.NO_SAFETY_COPIES)
        return
    }
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    copies.forEach { copy ->
        SafetyCopyRow(copy, ui.deleteCandidate?.name == copy.name, busy, ui.deleting, actions)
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
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            color = SesameTheme.colors.textHeading,
            modifier = Modifier.padding(top = Spacing.s3),
        )
        MetaText(whenText, Modifier.padding(top = 2.dp))
        if (confirming) {
            MetaText(BackupCopy.DELETE_QUESTION, Modifier.padding(top = Spacing.s2))
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s2)) {
                TextAction(
                    BackupCopy.DELETE,
                    actions.onConfirmDelete,
                    Modifier.semantics { contentDescription = "${BackupCopy.DELETE} $title, $whenText" },
                    enabled = !deleting,
                )
                TextAction(BackupCopy.KEEP, actions.onKeep, enabled = !deleting)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s2)) {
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
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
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

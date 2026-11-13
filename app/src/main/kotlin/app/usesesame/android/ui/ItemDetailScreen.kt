package app.usesesame.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.VaultErrorKind

private const val MASK = "••••••••"
private const val LOW_SECONDS = 5

class DetailActions(
    val onBack: () -> Unit,
    val onReveal: (DetailRow.Secret) -> Unit,
    val onHide: (DetailRow.Secret) -> Unit,
    val onCopySecret: (DetailRow.Secret) -> Unit,
    val onCopyText: (label: String, value: String) -> Unit,
    val onCopyCode: () -> Unit,
    val onEdit: () -> Unit = {},
    val onToggleFavourite: () -> Unit = {},
    val onMove: () -> Unit = {},
    val onHistory: () -> Unit = {},
    val onAttachments: () -> Unit = {},
    val onAddTag: () -> Unit = {},
    val onRemoveTag: (String) -> Unit = {},
    val onDelete: () -> Unit = {},
)

class DetailUi(
    val content: DetailContent,
    val revealed: Map<String, String>,
    val code: CurrentCode?,
    val codeUnavailable: Boolean,
    val notice: String?,
    val failure: VaultErrorKind?,
    val tagInput: TextFieldState = TextFieldState(),
    val tagError: String? = null,
    val working: Boolean = false,
)

@Composable
fun ItemDetailScreen(ui: DetailUi, actions: DetailActions) {
    val loaded = ui.content as? DetailContent.Loaded
    var manageOpen by rememberSaveable { mutableStateOf(false) }
    var tagsOpen by rememberSaveable { mutableStateOf(false) }
    val headerActions: (@Composable RowScope.() -> Unit)? = if (loaded == null) {
        null
    } else {
        {
            if (loaded.detail.kind in editableKinds) {
                HeaderButton(Copy.EDIT, actions.onEdit, primary = true, enabled = !ui.working)
            }
            TextAction(
                if (manageOpen) Copy.DONE else Copy.MANAGE,
                { manageOpen = !manageOpen },
                enabled = !ui.working,
            )
        }
    }
    TabScreen(
        header = {
            PageHeader(
                title = loaded?.detail?.title ?: Copy.DETAILS,
                display = true,
                onBack = actions.onBack,
                actions = headerActions,
            )
        },
        maxWidth = ContentWidth.form,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            when (val content = ui.content) {
                DetailContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                is DetailContent.Failed -> ErrorText(
                    if (content.kind == VaultErrorKind.ItemNotFound) {
                        Copy.ITEM_GONE
                    } else {
                        Copy.errorMessage(content.kind)
                    },
                    Modifier.padding(vertical = Spacing.s4),
                )
                is DetailContent.Loaded -> LoadedDetail(
                    content = content,
                    ui = ui,
                    actions = actions,
                    manageOpen = manageOpen,
                    tagsOpen = tagsOpen,
                    onToggleTags = { tagsOpen = !tagsOpen },
                )
            }
            Spacer(Modifier.height(Spacing.s5))
        }
    }
}

private val credentialKeys = setOf("username", "email", "password")
private val websiteKeys = setOf("url", "urls")
private val recoveryKeys = setOf("recoveryEmail", "recoveryPhone", "recoveryNotApplicable", "backupCodes")
private val addressKeys = setOf("addressLine1", "addressLine2", "city", "region", "postalCode", "country")

private fun detailGroup(kind: ItemKind, key: String): String? = when {
    key in recoveryKeys -> Copy.SECTION_RECOVERY
    kind == ItemKind.Login && key in credentialKeys -> Copy.CREDENTIALS
    kind == ItemKind.Login && key in websiteKeys -> Copy.WEBSITES
    kind == ItemKind.Identity && key in addressKeys -> Copy.SECTION_ADDRESS
    kind == ItemKind.Identity -> Copy.IDENTITY
    kind == ItemKind.Card -> Copy.CARD_DETAILS
    kind == ItemKind.WifiNetwork -> Copy.NETWORK
    kind == ItemKind.SshKey -> Copy.KEY_DETAILS
    kind == ItemKind.SoftwareLicense -> Copy.LICENCE_DETAILS
    kind == ItemKind.Document -> Copy.DOCUMENT_DETAILS
    else -> null
}

@Composable
private fun LoadedDetail(
    content: DetailContent.Loaded,
    ui: DetailUi,
    actions: DetailActions,
    manageOpen: Boolean,
    tagsOpen: Boolean,
    onToggleTags: () -> Unit,
) {
    val detail = content.detail
    val layout = content.layout
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.s1),
    ) {
        MetaText(Copy.kindLabel(detail.kind), Modifier.weight(1f))
        if (detail.favourite) {
            Icon(
                painter = painterResource(R.drawable.ic_star_filled),
                contentDescription = Copy.FAVOURITE,
                tint = SesameTheme.colors.textMuted,
                modifier = Modifier.size(16.dp),
            )
        }
    }
    ErrorText(ui.failure?.let(Copy::errorMessage), Modifier.padding(top = Spacing.s2))
    ui.notice?.let {
        Text(
            text = it,
            style = MaterialTheme.typography.bodySmall,
            color = SesameTheme.colors.textMuted,
            modifier = Modifier
                .padding(top = Spacing.s2)
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
    if (manageOpen) {
        ManagePanel(detail, ui, actions)
    }
    if (detail.hasTotp) {
        VerificationCodeSection(ui.code, ui.codeUnavailable, actions.onCopyCode)
    }
    var previousGroup: String? = null
    layout.rows.forEach { row ->
        val group = detailGroup(detail.kind, row.key)
        if (group != null && group != previousGroup) {
            SectionLabel(group, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
            previousGroup = group
        }
        FieldRow(row, ui.revealed[row.key], actions)
    }
    layout.blocks.forEach { BlockView(it, ui.revealed[it.key], actions) }
    layout.notes?.let { notes ->
        SectionLabel(Copy.NOTES, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        BodyText(notes, Modifier.padding(vertical = Spacing.s3))
    }
    if (layout.legacy.isNotEmpty()) {
        SectionLabel(Copy.LEGACY_DATA, Modifier.padding(top = Spacing.s5))
        layout.legacy.forEach { FieldRow(it, ui.revealed[it.key], actions) }
    }
    OrganizationSection(detail, ui, actions, tagsOpen, onToggleTags)
}

@Composable
private fun ManagePanel(
    detail: app.usesesame.android.vault.ItemDetail,
    ui: DetailUi,
    actions: DetailActions,
) {
    SectionLabel(Copy.MANAGE, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    detailCommands(detail.kind).forEach { command ->
        when (command) {
            DetailCommand.Favourite -> ManageRow(
                label = if (detail.favourite) Copy.FAVOURITE_REMOVE else Copy.FAVOURITE_ADD,
                onClick = actions.onToggleFavourite,
                enabled = !ui.working,
            )
            DetailCommand.Move -> ManageRow(
                label = Copy.MOVE_TO_FOLDER,
                onClick = actions.onMove,
                enabled = !ui.working,
            )
            DetailCommand.History -> ManageRow(
                label = Copy.HISTORY,
                onClick = actions.onHistory,
                enabled = !ui.working,
            )
            DetailCommand.Attachments -> ManageRow(
                label = AttachmentCopy.TITLE,
                onClick = actions.onAttachments,
                enabled = !ui.working,
            )
            DetailCommand.Delete -> ManageRow(
                label = Copy.DELETE,
                onClick = actions.onDelete,
                enabled = !ui.working,
                destructive = true,
            )
        }
    }
}

@Composable
private fun ManageRow(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean,
    destructive: Boolean = false,
) {
    val colors = SesameTheme.colors
    Column(Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = ControlSize.lg)
                .clickable(enabled = enabled, onClick = onClick)
                .padding(vertical = Spacing.s3),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = when {
                    !enabled -> colors.textMuted
                    destructive -> colors.danger
                    else -> colors.text
                },
                modifier = Modifier.weight(1f),
            )
            if (!destructive) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = colors.textMuted,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        HorizontalDivider(color = colors.borderSoft)
    }
}

@Composable
private fun OrganizationSection(
    detail: app.usesesame.android.vault.ItemDetail,
    ui: DetailUi,
    actions: DetailActions,
    tagsOpen: Boolean,
    onToggleTags: () -> Unit,
) {
    SectionLabel(Copy.ORGANIZATION, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    Column(Modifier.fillMaxWidth().padding(vertical = Spacing.s3)) {
        MetaText(Copy.COLLECTION)
        BodyText(detail.folderName ?: Copy.NO_FOLDER, Modifier.padding(top = 2.dp))
    }
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    SectionLabel(Copy.TAGS, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    if (!tagsOpen) {
        if (detail.tags.isEmpty()) {
            MetaText(Copy.NO_TAGS, Modifier.padding(vertical = Spacing.s3))
        } else {
            detail.tags.forEach { tag ->
                BodyText(tag, Modifier.padding(vertical = Spacing.s2))
                HorizontalDivider(color = SesameTheme.colors.borderSoft)
            }
        }
        TextAction(Copy.MANAGE_TAGS, onToggleTags, enabled = !ui.working)
        return
    }
    detail.tags.forEach { tag ->
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = ControlSize.lg),
        ) {
            BodyText(tag, Modifier.weight(1f))
            TextAction(
                Copy.REMOVE,
                { actions.onRemoveTag(tag) },
                Modifier.semantics { contentDescription = Copy.removeTagAction(tag) },
                enabled = !ui.working,
            )
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
    Spacer(Modifier.height(Spacing.s3))
    TextInputField(ui.tagInput, Copy.ADD_TAG, error = ui.tagError, maxLength = MAX_TAG_LENGTH)
    Spacer(Modifier.height(Spacing.s2))
    SecondaryButton(Copy.ADD, actions.onAddTag, enabled = !ui.working)
    TextAction(Copy.DONE, onToggleTags, Modifier.fillMaxWidth())
}

const val MAX_TAG_LENGTH = 50

@Composable
private fun monoStyle(): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(fontFamily = SesameFonts.code)

@Composable
private fun FieldRow(row: DetailRow, revealed: String?, actions: DetailActions) {
    Column(modifier = Modifier.fillMaxWidth()) {
        when (row) {
            is DetailRow.Plain -> Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = Copy.copyAction(row.label)) {
                        actions.onCopyText(row.label, row.value)
                    }
                    .padding(vertical = Spacing.s3),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    MetaText(row.label)
                    BodyText(row.value, Modifier.padding(top = 2.dp))
                }
                TextAction(
                    Copy.COPY,
                    { actions.onCopyText(row.label, row.value) },
                    Modifier.semantics { contentDescription = Copy.copyAction(row.label) },
                )
            }
            is DetailRow.Secret -> Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s3)) {
                MetaText(row.label)
                SecretValue(revealed, monoStyle(), Modifier.padding(top = 2.dp))
                SecretActions(row, revealed != null, actions)
            }
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
private fun BlockView(row: DetailRow, revealed: String?, actions: DetailActions) {
    val style = if (row.key == "content") {
        MaterialTheme.typography.bodyMedium
    } else {
        monoStyle()
    }
    SectionLabel(row.label, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    when (row) {
        is DetailRow.Plain -> Row(
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s3),
        ) {
            Text(
                text = row.value,
                style = style,
                color = SesameTheme.colors.text,
                modifier = Modifier.weight(1f),
            )
            TextAction(
                Copy.COPY,
                { actions.onCopyText(row.label, row.value) },
                Modifier.semantics { contentDescription = Copy.copyAction(row.label) },
            )
        }
        is DetailRow.Secret -> Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s3)) {
            SecretValue(revealed, style, Modifier)
            SecretActions(row, revealed != null, actions)
        }
    }
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
}

@Composable
private fun SecretValue(revealed: String?, style: TextStyle, modifier: Modifier) {
    if (revealed == null) {
        Text(
            text = MASK,
            style = style,
            color = SesameTheme.colors.textMuted,
            modifier = modifier.semantics { contentDescription = Copy.SECRET_HIDDEN },
        )
    } else {
        Text(text = revealed, style = style, color = SesameTheme.colors.text, modifier = modifier)
    }
}

@Composable
private fun SecretActions(row: DetailRow.Secret, isRevealed: Boolean, actions: DetailActions) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s2, Alignment.End),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (isRevealed) {
            TextAction(
                Copy.HIDE,
                { actions.onHide(row) },
                Modifier.semantics { contentDescription = Copy.hideAction(row.label) },
            )
        } else {
            TextAction(
                Copy.REVEAL,
                { actions.onReveal(row) },
                Modifier.semantics { contentDescription = Copy.revealAction(row.label) },
            )
        }
        TextAction(
            Copy.COPY,
            { actions.onCopySecret(row) },
            Modifier.semantics { contentDescription = Copy.copyAction(row.label) },
        )
    }
}

@Composable
private fun VerificationCodeSection(code: CurrentCode?, unavailable: Boolean, onCopy: () -> Unit) {
    SectionLabel(Copy.VERIFICATION_CODE, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s3)) {
        when {
            unavailable -> MetaText(Copy.CODE_UNAVAILABLE)
            code == null -> Spacer(Modifier.height(Spacing.s3))
            else -> {
                CodeValue(code)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s2, Alignment.End),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextAction(
                        Copy.COPY,
                        onCopy,
                        Modifier.semantics { contentDescription = Copy.copyAction(Copy.VERIFICATION_CODE) },
                    )
                }
            }
        }
    }
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
}

@Composable
fun CodeValue(code: CurrentCode, modifier: Modifier = Modifier) {
    val colors = SesameTheme.colors
    val low = code.secondsLeft <= LOW_SECONDS
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatCode(code.code),
                style = MaterialTheme.typography.titleLarge.copy(fontFamily = SesameFonts.code),
                color = colors.textHeading,
                modifier = Modifier.weight(1f),
            )
            Text(
                text = Copy.secondsLeft(code.secondsLeft),
                style = MaterialTheme.typography.labelMedium,
                color = if (low) colors.danger else colors.textMuted,
            )
        }
        val fraction = (code.secondsLeft.toFloat() / code.period.coerceAtLeast(1)).coerceIn(0f, 1f)
        Box(
            modifier = Modifier
                .padding(top = Spacing.s2)
                .fillMaxWidth()
                .height(3.dp)
                .background(colors.borderSoft),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(if (low) colors.danger else colors.accentLink),
            )
        }
    }
}

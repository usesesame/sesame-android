package app.usesesame.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.CurrentCode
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
    TabFrame(scrolls = true) {
        val loaded = ui.content as? DetailContent.Loaded
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextAction(Copy.BACK, actions.onBack)
            Spacer(Modifier.weight(1f))
            if (loaded != null && loaded.detail.kind in editableKinds) {
                TextAction(Copy.EDIT, actions.onEdit, enabled = !ui.working)
            }
        }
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
            is DetailContent.Loaded -> LoadedDetail(content, ui, actions)
        }
        Spacer(Modifier.height(Spacing.s5))
    }
}

@Composable
private fun LoadedDetail(content: DetailContent.Loaded, ui: DetailUi, actions: DetailActions) {
    val detail = content.detail
    val layout = content.layout
    ScreenTitle(detail.title)
    MetaText(Copy.kindLabel(detail.kind), Modifier.padding(top = Spacing.s1))
    TextAction(
        if (detail.favourite) Copy.FAVOURITE_REMOVE else Copy.FAVOURITE_ADD,
        actions.onToggleFavourite,
        enabled = !ui.working,
    )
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
    Spacer(Modifier.height(Spacing.s3))
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    if (detail.hasTotp) CodeRowView(ui.code, ui.codeUnavailable, actions.onCopyCode)
    layout.rows.forEach { RowView(it, ui.revealed[it.key], actions) }
    ValueRow(Copy.COLLECTION, detail.folderName ?: Copy.NO_FOLDER, actions.onMove)
    layout.blocks.forEach { BlockView(it, ui.revealed[it.key], actions) }
    layout.notes?.let { notes ->
        SectionLabel(Copy.NOTES, Modifier.padding(top = Spacing.s5, bottom = Spacing.s2))
        BodyText(notes)
    }
    if (layout.legacy.isNotEmpty()) {
        SectionLabel(Copy.LEGACY_DATA, Modifier.padding(top = Spacing.s5))
        layout.legacy.forEach { RowView(it, ui.revealed[it.key], actions) }
    }
    TagsSection(detail.tags, ui, actions)
    if (detail.kind == ItemKind.Document) NavigationRow("Attachments", actions.onAttachments, Modifier.padding(top = Spacing.s4))
    NavigationRow(Copy.HISTORY, actions.onHistory, Modifier.padding(top = Spacing.s4))
    TextAction(Copy.DELETE, actions.onDelete, enabled = !ui.working, destructive = true)
}

@Composable
private fun TagsSection(tags: List<String>, ui: DetailUi, actions: DetailActions) {
    SectionLabel(Copy.TAGS, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
    tags.forEach { tag ->
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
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
    }
    Spacer(Modifier.height(Spacing.s3))
    TextInputField(ui.tagInput, Copy.ADD_TAG, error = ui.tagError, maxLength = MAX_TAG_LENGTH)
    Spacer(Modifier.height(Spacing.s2))
    SecondaryButton(Copy.ADD, actions.onAddTag, enabled = !ui.working)
}

const val MAX_TAG_LENGTH = 50

@Composable
private fun monoStyle(): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(fontFamily = SesameFonts.code)

@Composable
private fun RowView(row: DetailRow, revealed: String?, actions: DetailActions) {
    Column(modifier = Modifier.fillMaxWidth()) {
        when (row) {
            is DetailRow.Plain -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClickLabel = Copy.copyAction(row.label)) {
                        actions.onCopyText(row.label, row.value)
                    }
                    .padding(vertical = Spacing.s3),
            ) {
                MetaText(row.label)
                BodyText(row.value, Modifier.padding(top = 2.dp))
            }
            is DetailRow.Secret -> Column(modifier = Modifier.padding(top = Spacing.s3)) {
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
    when (row) {
        is DetailRow.Plain -> Text(
            text = row.value,
            style = style,
            color = SesameTheme.colors.text,
            modifier = Modifier.clickable(onClickLabel = Copy.copyAction(row.label)) {
                actions.onCopyText(row.label, row.value)
            },
        )
        is DetailRow.Secret -> {
            SecretValue(revealed, style, Modifier)
            SecretActions(row, revealed != null, actions)
        }
    }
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
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s2)) {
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
private fun CodeRowView(code: CurrentCode?, unavailable: Boolean, onCopy: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(top = Spacing.s3)) {
            MetaText(Copy.VERIFICATION_CODE)
            when {
                unavailable -> MetaText(Copy.CODE_UNAVAILABLE, Modifier.padding(vertical = Spacing.s2))
                code == null -> Spacer(Modifier.height(Spacing.s5))
                else -> {
                    CodeValue(code, Modifier.padding(top = 2.dp))
                    TextAction(
                        Copy.COPY,
                        onCopy,
                        Modifier.semantics { contentDescription = Copy.copyAction(Copy.VERIFICATION_CODE) },
                    )
                }
            }
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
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

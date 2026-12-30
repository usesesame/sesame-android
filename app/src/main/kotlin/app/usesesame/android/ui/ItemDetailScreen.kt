package app.usesesame.android.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.usesesame.android.R
import app.usesesame.android.theme.AvatarInk
import app.usesesame.android.theme.AvatarTones
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.PressFeel
import app.usesesame.android.theme.SesameFonts
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.StageColors
import app.usesesame.android.vault.CurrentCode
import app.usesesame.android.vault.ItemDetail
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.LoginPasskey
import app.usesesame.android.vault.VaultErrorKind
import kotlinx.coroutines.flow.drop

private const val MASK = "••••••••"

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
    val onOpenWebsite: (String) -> Unit = {},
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
    val websiteError: String? = null,
)

private val CoverOverlap = 42.dp
@Composable
fun ItemDetailScreen(ui: DetailUi, actions: DetailActions) {
    val toasts = rememberToasts()
    Box(Modifier.fillMaxSize()) {
        when (val content = ui.content) {
            DetailContent.Loading -> PlainDetail(actions.onBack) { MetaText(Copy.LOADING) }
            is DetailContent.Failed -> PlainDetail(actions.onBack) {
                ErrorText(
                    if (content.kind == VaultErrorKind.ItemNotFound) {
                        Copy.ITEM_GONE
                    } else {
                        Copy.errorMessage(content.kind)
                    },
                )
            }
            is DetailContent.Loaded -> LoadedDetail(content, ui, actions.replaying(toasts))
        }
        Box(Modifier.align(Alignment.BottomCenter)) { NoticeToast(ui.notice, toasts) }
    }
}

private fun DetailActions.replaying(toasts: Toasts) = DetailActions(
    onBack = onBack,
    onReveal = onReveal,
    onHide = onHide,
    onCopySecret = { toasts.again(); onCopySecret(it) },
    onCopyText = { label, value -> toasts.again(); onCopyText(label, value) },
    onCopyCode = { toasts.again(); onCopyCode() },
    onEdit = onEdit,
    onToggleFavourite = onToggleFavourite,
    onMove = onMove,
    onHistory = onHistory,
    onAttachments = onAttachments,
    onAddTag = onAddTag,
    onRemoveTag = onRemoveTag,
    onOpenWebsite = onOpenWebsite,
    onDelete = onDelete,
)

@Composable
private fun PlainDetail(onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = Spacing.s4, vertical = Spacing.s2)) {
        BackToItems(onBack, SesameTheme.colors.text)
        Box(Modifier.padding(vertical = Spacing.s4)) { content() }
    }
}

@Composable
private fun BackToItems(onBack: () -> Unit, ink: Color, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s1),
        modifier = modifier
            .clickable(
                interactionSource = null,
                indication = PressFeel(0.97f, ink, ink.copy(alpha = 0.13f)),
                role = Role.Button,
                onClick = onBack,
            )
            .semantics { contentDescription = Copy.BACK }
            .heightIn(min = ControlSize.lg)
            .padding(end = Spacing.s3),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = ink,
            modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = 180f },
        )
        Text(Copy.ITEMS, style = MaterialTheme.typography.labelMedium, color = ink)
    }
}

@Composable
private fun Cover(detail: ItemDetail, ui: DetailUi, actions: DetailActions, modifier: Modifier) {
    Column(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BackToItems(actions.onBack, AvatarInk)
            Spacer(Modifier.weight(1f))
            FavouriteKey(detail.favourite, !ui.working, actions.onToggleFavourite)
            if (detail.kind in editableKinds) {
                IconKey(R.drawable.ic_edit, Copy.EDIT, actions.onEdit, enabled = !ui.working, tint = AvatarInk)
            }
            DetailMenu(detail, ui, actions)
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.padding(top = Spacing.s2, bottom = Spacing.s5),
        ) {
            ItemAvatar(detail.title, detail.kind, size = 48.dp, back = Color.Black.copy(alpha = 0.2f))
            Column(Modifier.weight(1f)) {
                Text(
                    text = detail.title,
                    style = MaterialTheme.typography.titleLarge,
                    color = AvatarInk,
                    modifier = Modifier.semantics { heading() },
                )
                Text(
                    text = Copy.kindLabel(detail.kind),
                    style = MaterialTheme.typography.bodySmall,
                    color = AvatarInk.copy(alpha = 0.86f),
                )
            }
        }
    }
}

@Composable
private fun FavouriteKey(favourite: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(ControlSize.lg)
            .toggleable(
                value = favourite,
                interactionSource = null,
                indication = PressFeel(0.94f, AvatarInk, AvatarInk.copy(alpha = 0.13f)),
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = { onToggle() },
            )
            .semantics { contentDescription = Copy.FAVOURITE },
    ) {
        key(favourite) {
            Icon(
                painter = painterResource(if (favourite) R.drawable.ic_star_filled else R.drawable.ic_star),
                contentDescription = null,
                tint = if (favourite) StageColors.gold else AvatarInk,
                modifier = Modifier.size(20.dp).then(if (favourite) Modifier.starIn() else Modifier),
            )
        }
    }
}

private val websiteKeys = setOf("url", "urls")
private val recoveryKeys = setOf("recoveryEmail", "recoveryPhone", "recoveryNotApplicable", "backupCodes")
private val addressKeys = setOf("addressLine1", "addressLine2", "city", "region", "postalCode", "country")
private val credentialKeys = setOf("username", "email", "password")

@Composable
private fun LoadedDetail(content: DetailContent.Loaded, ui: DetailUi, actions: DetailActions) {
    val detail = content.detail
    val layout = content.layout
    val cover = SesameTheme.colors.coverShade.compositeOver(AvatarTones[avatarTone(detail.title)])
    var coverHeight by remember { mutableIntStateOf(0) }
    var tagsOpen by rememberSaveable { mutableStateOf(false) }
    val rows = expandWebsiteRows(layout.rows)
    val recovery = rows.filter { it.key in recoveryKeys }
    val address = if (detail.kind == ItemKind.Identity) rows.filter { it.key in addressKeys } else emptyList()
    val main = rows - recovery.toSet() - address.toSet()
    val beforeCode = if (detail.kind == ItemKind.Login) main.count { it.key in credentialKeys } else main.size
    Box(
        contentAlignment = Alignment.TopCenter,
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .drawBehind { drawRect(cover, size = Size(size.width, coverHeight + CoverOverlap.toPx())) },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(14.dp),
            modifier = Modifier.widthIn(max = ContentWidth.form).fillMaxWidth().padding(bottom = Spacing.s5),
        ) {
            Cover(
                detail = detail,
                ui = ui,
                actions = actions,
                modifier = Modifier
                    .onSizeChanged { coverHeight = it.height }
                    .padding(start = Spacing.s4, end = Spacing.s2, top = Spacing.s2)
                    .glideIn(1),
            )
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(horizontal = Spacing.s3).glideIn(3),
            ) {
                if (main.isNotEmpty() || detail.hasTotp || detail.passkeys.isNotEmpty()) {
                    Card {
                        main.take(beforeCode).forEachIndexed { index, row ->
                            if (index > 0) RowLine()
                            FieldRow(row, ui.revealed[row.key], actions)
                        }
                        if (detail.hasTotp) {
                            if (beforeCode > 0) RowLine()
                            CodeField(ui.code, ui.codeUnavailable, actions.onCopyCode)
                        }
                        detail.passkeys.forEachIndexed { index, passkey ->
                            if (index > 0 || beforeCode > 0 || detail.hasTotp) RowLine()
                            PasskeyRow(passkey)
                        }
                        main.drop(beforeCode).forEach { row ->
                            RowLine()
                            FieldRow(row, ui.revealed[row.key], actions)
                        }
                    }
                }
                Problems(ui)
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.padding(horizontal = Spacing.s3).glideIn(4),
            ) {
                FieldCard(Copy.SECTION_RECOVERY, recovery, ui, actions)
                FieldCard(Copy.SECTION_ADDRESS, address, ui, actions)
                layout.blocks.forEach { BlockCard(it, ui.revealed[it.key], actions) }
                FieldCard(Copy.CUSTOM_FIELDS, layout.custom, ui, actions)
                layout.notes?.let { notes ->
                    TitledCard(Copy.NOTES) { BodyText(notes, Modifier.padding(bottom = Spacing.s4)) }
                }
                FieldCard(Copy.LEGACY_DATA, layout.legacy, ui, actions)
                DetailsCard(detail, ui, actions, tagsOpen) { tagsOpen = !tagsOpen }
            }
        }
    }
}

@Composable
private fun Problems(ui: DetailUi) {
    ErrorText(ui.failure?.let(Copy::errorMessage), Modifier.padding(horizontal = Spacing.s1))
    ErrorText(ui.websiteError, Modifier.padding(horizontal = Spacing.s1))
}

@Composable
private fun RowLine() {
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
}

@Composable
private fun TitledCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card {
        SectionLabel(title, Modifier.padding(top = Spacing.s4, bottom = Spacing.s2))
        content()
    }
}

@Composable
private fun FieldCard(title: String, rows: List<DetailRow>, ui: DetailUi, actions: DetailActions) {
    if (rows.isEmpty()) return
    TitledCard(title) {
        rows.forEachIndexed { index, row ->
            if (index > 0) RowLine()
            FieldRow(row, ui.revealed[row.key], actions)
        }
    }
}

@DrawableRes
private fun DetailCommand.icon(): Int = when (this) {
    DetailCommand.Favourite -> R.drawable.ic_star
    DetailCommand.Move -> R.drawable.ic_folder
    DetailCommand.History -> R.drawable.ic_history
    DetailCommand.Attachments -> R.drawable.ic_kind_document
    DetailCommand.Delete -> R.drawable.ic_trash
}

@Composable
private fun DetailMenu(detail: ItemDetail, ui: DetailUi, actions: DetailActions) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconKey(R.drawable.ic_dots, Copy.MORE, { open = true }, enabled = !ui.working, tint = AvatarInk)
        Menu(open, MenuPlace.BelowEnd, onDismiss = { open = false }) {
            DetailRows(detail, actions, !ui.working) { open = false }
        }
    }
}

@Composable
internal fun DetailRows(detail: ItemDetail, actions: DetailActions, enabled: Boolean, onDone: () -> Unit) {
    detailCommands(detail.kind).forEach { command ->
        val label = when (command) {
            DetailCommand.Favourite ->
                if (detail.favourite) Copy.FAVOURITE_REMOVE else Copy.FAVOURITE_ADD
            DetailCommand.Move -> Copy.MOVE_TO_FOLDER
            DetailCommand.History -> Copy.HISTORY
            DetailCommand.Attachments -> AttachmentCopy.TITLE
            DetailCommand.Delete -> Copy.DELETE
        }
        val run = when (command) {
            DetailCommand.Favourite -> actions.onToggleFavourite
            DetailCommand.Move -> actions.onMove
            DetailCommand.History -> actions.onHistory
            DetailCommand.Attachments -> actions.onAttachments
            DetailCommand.Delete -> actions.onDelete
        }
        if (command == DetailCommand.Delete) MenuDivider()
        MenuRow(
            label = label,
            onClick = { onDone(); run() },
            icon = command.icon(),
            enabled = enabled,
            destructive = command == DetailCommand.Delete,
        )
    }
}

@Composable
private fun DetailsCard(
    detail: ItemDetail,
    ui: DetailUi,
    actions: DetailActions,
    tagsOpen: Boolean,
    onToggleTags: () -> Unit,
) {
    TitledCard(Copy.DETAILS) {
        FactRow(Copy.COLLECTION, detail.folderName ?: Copy.NO_FOLDER)
        RowLine()
        if (!tagsOpen) {
            FactRow(Copy.TAGS, detail.tags.joinToString(", ").ifEmpty { Copy.NO_TAGS })
            RowLine()
            TextAction(Copy.MANAGE_TAGS, onToggleTags, Modifier.offset(x = -Spacing.s3), enabled = !ui.working)
            return@TitledCard
        }
        detail.tags.forEach { tag ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().heightIn(min = ControlSize.lg),
            ) {
                BodyText(tag, Modifier.weight(1f))
                IconKey(R.drawable.ic_trash, Copy.removeTagAction(tag), { actions.onRemoveTag(tag) }, enabled = !ui.working)
            }
            RowLine()
        }
        TextInputField(
            state = ui.tagInput,
            label = Copy.ADD_TAG,
            modifier = Modifier.padding(top = Spacing.s3),
            error = ui.tagError,
            maxLength = MAX_TAG_LENGTH,
        )
        SecondaryButton(Copy.ADD, actions.onAddTag, Modifier.padding(top = Spacing.s3), enabled = !ui.working)
        TextAction(Copy.DONE, onToggleTags, Modifier.fillMaxWidth().padding(vertical = Spacing.s1))
    }
}

@Composable
private fun FactRow(label: String, value: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s4),
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = ControlSize.lg).padding(vertical = Spacing.s2),
    ) {
        MetaText(label)
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = SesameTheme.colors.text,
            textAlign = TextAlign.End,
            modifier = Modifier.weight(1f),
        )
    }
}

const val MAX_TAG_LENGTH = 50

@Composable
private fun monoStyle(): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(fontFamily = SesameFonts.code)

@Composable
private fun FieldRow(row: DetailRow, revealed: String?, actions: DetailActions) {
    when (row) {
        is DetailRow.Plain -> Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = Spacing.s2),
        ) {
            Column(Modifier.weight(1f)) {
                MetaText(row.label)
                BodyText(row.value)
            }
            if (row.key in websiteKeys && isHttpWebsite(row.value)) {
                IconKey(R.drawable.ic_external, Copy.openAction(row.label), { actions.onOpenWebsite(row.value) })
            }
            CopyKey(Copy.copyAction(row.label)) { actions.onCopyText(row.label, row.value) }
        }
        is DetailRow.Secret -> Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = Spacing.s2),
        ) {
            Column(Modifier.weight(1f)) {
                MetaText(row.label)
                SecretValue(revealed, monoStyle())
            }
            SecretKeys(row, revealed != null, actions, gold = row.key == PASSWORD_KEY)
        }
    }
}

@Composable
private fun PasskeyRow(passkey: LoginPasskey) {
    Column(
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = Spacing.s2),
    ) {
        MetaText(Copy.PASSKEY)
        if (passkey.username.isNotBlank()) BodyText(passkey.username)
        MetaText(Copy.passkeyAbout(passkey.otherSite, formatDay(passkey.createdAt)))
    }
}

private const val PASSWORD_KEY = "password"

@Composable
private fun BlockCard(row: DetailRow, revealed: String?, actions: DetailActions) {
    val style = if (row.key == "content") {
        MaterialTheme.typography.bodyMedium
    } else {
        monoStyle()
    }
    Card {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.s2),
        ) {
            SectionLabel(row.label, Modifier.weight(1f))
            when (row) {
                is DetailRow.Plain ->
                    CopyKey(Copy.copyAction(row.label)) { actions.onCopyText(row.label, row.value) }
                is DetailRow.Secret -> SecretKeys(row, revealed != null, actions, gold = false)
            }
        }
        Box(Modifier.padding(bottom = Spacing.s4)) {
            when (row) {
                is DetailRow.Plain -> Text(row.value, style = style, color = SesameTheme.colors.text)
                is DetailRow.Secret -> SecretValue(revealed, style)
            }
        }
    }
}

@Composable
private fun SecretValue(revealed: String?, style: TextStyle) {
    if (revealed == null) {
        Text(
            text = MASK,
            style = MaterialTheme.typography.titleMedium.copy(letterSpacing = 2.sp),
            color = SesameTheme.colors.text,
            modifier = Modifier.semantics { contentDescription = Copy.SECRET_HIDDEN },
        )
    } else {
        Text(text = revealed, style = style, color = SesameTheme.colors.text)
    }
}

@Composable
private fun SecretKeys(row: DetailRow.Secret, isRevealed: Boolean, actions: DetailActions, gold: Boolean) {
    if (isRevealed) {
        IconKey(R.drawable.ic_eye_off, Copy.hideAction(row.label), { actions.onHide(row) })
    } else {
        IconKey(R.drawable.ic_eye, Copy.revealAction(row.label), { actions.onReveal(row) })
    }
    if (gold) {
        Key(
            onClick = { actions.onCopySecret(row) },
            colors = goldKey(),
            modifier = Modifier
                .padding(start = Spacing.s1)
                .semantics { contentDescription = Copy.copyAction(row.label) },
        ) { ink -> KeyLabel(Copy.COPY, ink) }
    } else {
        CopyKey(Copy.copyAction(row.label)) { actions.onCopySecret(row) }
    }
}

@Composable
private fun CodeField(code: CurrentCode?, unavailable: Boolean, onCopy: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(vertical = Spacing.s2),
    ) {
        Column(Modifier.weight(1f)) {
            MetaText(Copy.VERIFICATION_CODE)
            when {
                unavailable -> MetaText(Copy.CODE_UNAVAILABLE)
                code != null -> CodeDigits(code)
            }
        }
        if (code != null && !unavailable) {
            Countdown(code.secondsLeft, code.period)
            CopyKey(Copy.copyAction(Copy.VERIFICATION_CODE), onCopy)
        }
    }
}

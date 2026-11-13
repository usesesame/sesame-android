package app.usesesame.android.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.Folder
import app.usesesame.android.vault.HistoryEntry
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.TrashEntry
import app.usesesame.android.vault.VaultErrorKind

@Composable
fun ConfirmFrame(
    title: String,
    body: String,
    error: String?,
    buttons: @Composable () -> Unit,
) {
    PageScreen(
        header = { PageHeader(title) },
        bottom = { ButtonStack { buttons() } },
    ) {
        BodyText(body)
        Spacer(Modifier.height(Spacing.s2))
        ErrorText(error)
    }
}

@Composable
fun ChoiceListRow(label: String, current: Boolean, onClick: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.s3),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
                modifier = Modifier.weight(1f),
            )
            if (current) MetaText(Copy.CURRENT)
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
fun KindChooserScreen(onPick: (ItemKind) -> Unit, onClose: () -> Unit) {
    TabScreen(header = { PageHeader(Copy.ADD_ITEM_TITLE, onBack = onClose) }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            HorizontalDivider(color = SesameTheme.colors.borderSoft)
            kindFilterOrder.forEach { kind -> KindRow(kind) { onPick(kind) } }
            Spacer(Modifier.height(Spacing.s5))
        }
    }
}

@Composable
private fun KindRow(kind: ItemKind, onClick: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .clickable(onClick = onClick)
                .padding(vertical = Spacing.s3),
        ) {
            Icon(
                painter = painterResource(kindIcon(kind)),
                contentDescription = null,
                tint = SesameTheme.colors.textMuted,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(Spacing.s3))
            Text(
                text = Copy.kindLabel(kind),
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
            )
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
fun TrashScreen(
    content: ListContent<TrashEntry>,
    notice: String?,
    failure: VaultErrorKind?,
    restoringId: String?,
    onRestore: (TrashEntry) -> Unit,
    onBack: () -> Unit,
) {
    TabScreen(header = { PageHeader(Copy.TRASH, onBack = onBack) }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            MetaText(Copy.TRASH_BODY)
            ErrorText(failure?.let(Copy::errorMessage), Modifier.padding(top = Spacing.s2))
            notice?.let { MetaText(it, Modifier.padding(top = Spacing.s2)) }
            Spacer(Modifier.height(Spacing.s3))
            HorizontalDivider(color = SesameTheme.colors.borderSoft)
            when (content) {
                ListContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                is ListContent.Failed -> ErrorText(Copy.errorMessage(content.kind), Modifier.padding(vertical = Spacing.s4))
                is ListContent.Loaded -> {
                    if (content.items.isEmpty()) MetaText(Copy.TRASH_EMPTY, Modifier.padding(vertical = Spacing.s4))
                    content.items.forEach { entry -> TrashRow(entry, restoringId == null, onRestore) }
                }
            }
            Spacer(Modifier.height(Spacing.s5))
        }
    }
}

@Composable
private fun TrashRow(entry: TrashEntry, enabled: Boolean, onRestore: (TrashEntry) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(vertical = Spacing.s2),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.item.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = SesameTheme.colors.text,
                )
                MetaText(
                    "${Copy.kindLabel(entry.item.kind)}, ${Copy.deletedAt(formatTimestamp(entry.deletedAt))}",
                    Modifier.padding(top = 2.dp),
                )
            }
            TextAction(
                Copy.RESTORE,
                { onRestore(entry) },
                Modifier.semantics { contentDescription = "${Copy.RESTORE} ${entry.item.title}" },
                enabled = enabled,
            )
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
fun HistoryScreen(
    itemTitle: String,
    content: ListContent<HistoryEntry>,
    failure: VaultErrorKind?,
    onRestore: (HistoryEntry) -> Unit,
    onBack: () -> Unit,
) {
    TabScreen(header = { PageHeader(Copy.HISTORY, onBack = onBack) }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            MetaText(itemTitle)
            ErrorText(failure?.let(Copy::errorMessage), Modifier.padding(top = Spacing.s2))
            Spacer(Modifier.height(Spacing.s3))
            HorizontalDivider(color = SesameTheme.colors.borderSoft)
            when (content) {
                ListContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                is ListContent.Failed -> ErrorText(Copy.errorMessage(content.kind), Modifier.padding(vertical = Spacing.s4))
                is ListContent.Loaded -> {
                    if (content.items.isEmpty()) MetaText(Copy.HISTORY_EMPTY, Modifier.padding(vertical = Spacing.s4))
                    content.items.forEach { entry -> HistoryRow(entry, onRestore) }
                }
            }
            Spacer(Modifier.height(Spacing.s5))
        }
    }
}

@Composable
private fun HistoryRow(entry: HistoryEntry, onRestore: (HistoryEntry) -> Unit) {
    val when_ = formatTimestamp(entry.capturedAt)
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(vertical = Spacing.s2),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Copy.historyChange(entry.changed),
                    style = MaterialTheme.typography.titleSmall,
                    color = SesameTheme.colors.text,
                )
                MetaText(when_, Modifier.padding(top = 2.dp))
            }
            TextAction(
                Copy.RESTORE,
                { onRestore(entry) },
                Modifier.semantics { contentDescription = "${Copy.RESTORE} $when_" },
            )
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
fun FoldersScreen(
    content: ListContent<Folder>,
    newName: TextFieldState,
    renameName: TextFieldState,
    renaming: Folder?,
    failure: WriteFailure?,
    working: Boolean,
    onCreate: () -> Unit,
    onStartRename: (Folder) -> Unit,
    onSaveRename: () -> Unit,
    onCancelRename: () -> Unit,
    onDelete: (Folder) -> Unit,
    onBack: () -> Unit,
) {
    TabScreen(header = { PageHeader(Copy.FOLDERS, onBack = onBack) }) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            TextInputField(newName, Copy.FOLDER_NAME, maxLength = FOLDER_NAME_MAX, error = failure?.takeIf { renaming == null }?.message)
            Spacer(Modifier.height(Spacing.s3))
            PrimaryButton(Copy.FOLDER_CREATE, onCreate, enabled = !working)
            Spacer(Modifier.height(Spacing.s4))
            HorizontalDivider(color = SesameTheme.colors.borderSoft)
            when (content) {
                ListContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                is ListContent.Failed -> ErrorText(Copy.errorMessage(content.kind), Modifier.padding(vertical = Spacing.s4))
                is ListContent.Loaded -> {
                    if (content.items.isEmpty()) MetaText(Copy.FOLDERS_EMPTY, Modifier.padding(vertical = Spacing.s4))
                    content.items.forEach { folder ->
                        if (renaming?.id == folder.id) {
                            RenameRow(renameName, failure, working, onSaveRename, onCancelRename)
                        } else {
                            FolderRow(folder, !working, onStartRename, onDelete)
                        }
                    }
                }
            }
            Spacer(Modifier.height(Spacing.s5))
        }
    }
}

const val FOLDER_NAME_MAX = 100

@Composable
private fun FolderRow(
    folder: Folder,
    enabled: Boolean,
    onRename: (Folder) -> Unit,
    onDelete: (Folder) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.s1),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .padding(vertical = Spacing.s2),
        ) {
            Text(
                text = folder.name,
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
                modifier = Modifier.weight(1f),
            )
            TextAction(
                Copy.FOLDER_RENAME,
                { onRename(folder) },
                Modifier.semantics { contentDescription = Copy.renameFolderAction(folder.name) },
                enabled = enabled,
            )
            TextAction(
                Copy.DELETE,
                { onDelete(folder) },
                Modifier.semantics { contentDescription = Copy.deleteFolderAction(folder.name) },
                enabled = enabled,
                destructive = true,
            )
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
private fun RenameRow(
    state: TextFieldState,
    failure: WriteFailure?,
    working: Boolean,
    onSave: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s3)) {
        TextInputField(state, Copy.FOLDER_NAME, maxLength = FOLDER_NAME_MAX, error = failure?.message)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s2), modifier = Modifier.padding(top = Spacing.s2)) {
            TextAction(Copy.SAVE, onSave, enabled = !working)
            TextAction(Copy.CANCEL, onCancel, enabled = !working)
        }
    }
    HorizontalDivider(color = SesameTheme.colors.borderSoft)
}

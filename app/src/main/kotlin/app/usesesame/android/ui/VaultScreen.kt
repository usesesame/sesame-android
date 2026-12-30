package app.usesesame.android.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.Motion
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary

enum class EmptyVaultRow {
    AddLogin,
    Import,
    Autofill,
    Sync,
}

fun emptyVaultRows(autofillSelected: Boolean): List<EmptyVaultRow> = buildList {
    add(EmptyVaultRow.AddLogin)
    add(EmptyVaultRow.Import)
    if (!autofillSelected) add(EmptyVaultRow.Autofill)
    add(EmptyVaultRow.Sync)
}

@Composable
fun VaultScreen(
    query: TextFieldState,
    kind: ItemKind?,
    shelf: VaultShelf?,
    content: VaultContent,
    onSelectKind: (ItemKind?) -> Unit,
    onSelectShelf: (VaultShelf) -> Unit,
    onOpenItem: (ItemSummary) -> Unit = {},
    onAdd: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    onOpenAutofillSettings: () -> Unit = {},
    onOpenSync: () -> Unit = {},
    autofillSelected: Boolean = false,
    notice: String? = null,
    copyError: String? = null,
    copyMenu: CopyMenu? = null,
    onHoldItem: (ItemSummary) -> Unit = {},
    onCopy: (CopyChoice) -> Unit = {},
    onCloseCopyMenu: () -> Unit = {},
) {
    val toasts = rememberToasts()
    val holding = ItemHolding(
        menu = copyMenu,
        onHold = onHoldItem,
        onCopy = {
            toasts.again()
            onCopy(it)
        },
        onClose = onCloseCopyMenu,
    )
    Box(Modifier.background(SesameTheme.colors.pane)) {
        TabScreen(
            header = { VaultHeader(kind, shelf, onSelectKind, onSelectShelf, onAdd) },
            toast = { NoticeToast(notice, toasts) },
        ) {
            Column(Modifier.fillMaxSize()) {
                SearchField(query, Copy.SEARCH, MAX_QUERY_LENGTH, onPane = true)
                ErrorText(copyError, Modifier.padding(top = Spacing.s2))
                when (content) {
                    VaultContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                    is VaultContent.Failed -> ErrorText(
                        Copy.errorMessage(content.kind),
                        Modifier.padding(vertical = Spacing.s4),
                    )
                    is VaultContent.Home -> if (content.allItems.isEmpty()) {
                        EmptyVault(autofillSelected, onAdd, onOpenImport, onOpenAutofillSettings, onOpenSync)
                    } else {
                        ItemList(content.allItems, content.favourites, onOpenItem, holding, Modifier.weight(1f))
                    }
                    is VaultContent.Items -> if (content.items.isEmpty()) {
                        MetaText(
                            text = if (content.fromSearch) Copy.NO_RESULTS else Copy.NOTHING_HERE,
                            modifier = Modifier.padding(vertical = Spacing.s4),
                        )
                    } else {
                        ItemList(content.items, emptyList(), onOpenItem, holding, Modifier.weight(1f))
                    }
                }
            }
        }
    }
}

@Composable
private fun VaultHeader(
    kind: ItemKind?,
    shelf: VaultShelf?,
    onSelectKind: (ItemKind?) -> Unit,
    onSelectShelf: (VaultShelf) -> Unit,
    onAdd: () -> Unit,
) {
    val colors = SesameTheme.colors
    var open by remember { mutableStateOf(false) }
    val turn by animateFloatAsState(
        targetValue = if (open) 180f else 0f,
        animationSpec = tween(Motion.MARKER, easing = Motion.Glide),
        label = "chevron",
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val menuWidth = maxWidth
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s2)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .weight(1f)
                    .clickable(onClickLabel = Copy.SHOW, role = Role.DropdownList) { open = true }
                    .heightIn(min = ControlSize.lg),
            ) {
                Text(
                    text = Copy.shelfLabel(kind, shelf),
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.text,
                    modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                )
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_down),
                    contentDescription = null,
                    tint = colors.textSoft,
                    modifier = Modifier.size(16.dp).graphicsLayer { rotationZ = turn },
                )
            }
            Key(onAdd, goldKey(), contentPadding = PaddingValues(0.dp)) { ink ->
                Icon(painterResource(R.drawable.ic_plus), Copy.ADD, Modifier.size(20.dp), ink)
            }
        }
        Menu(open, MenuPlace.BelowStart, onDismiss = { open = false }, width = menuWidth) {
            ShelfRows(kind, shelf, onSelectKind, onSelectShelf) { open = false }
        }
    }
}

@Composable
internal fun ShelfRows(
    kind: ItemKind?,
    shelf: VaultShelf?,
    onSelectKind: (ItemKind?) -> Unit,
    onSelectShelf: (VaultShelf) -> Unit,
    onDone: () -> Unit,
) {
    MenuRow(
        label = Copy.ALL_ITEMS,
        onClick = { onDone(); onSelectKind(null) },
        icon = R.drawable.ic_vault,
        chosen = kind == null && shelf == null,
    )
    VaultShelf.entries.forEach { entry ->
        MenuRow(
            label = Copy.shelfLabel(null, entry),
            onClick = { onDone(); onSelectShelf(entry) },
            icon = if (entry == VaultShelf.Favourites) R.drawable.ic_star else R.drawable.ic_history,
            chosen = shelf == entry,
        )
    }
    MenuDivider()
    kindFilterOrder.forEach { entry ->
        MenuRow(
            label = Copy.kindFilterLabel(entry),
            onClick = { onDone(); onSelectKind(entry) },
            icon = kindIcon(entry),
            chosen = kind == entry,
        )
    }
}

@Composable
private fun EmptyVault(
    autofillSelected: Boolean,
    onAdd: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    onOpenSync: () -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = Spacing.s4)) {
        SectionLabel(Copy.EMPTY_VAULT_TITLE, Modifier.padding(top = Spacing.s5, bottom = Spacing.s3))
        CardList(emptyVaultRows(autofillSelected)) { row ->
            when (row) {
                EmptyVaultRow.AddLogin ->
                    NavigationRow(Copy.EMPTY_VAULT_ADD, onAdd, icon = R.drawable.ic_onboard_add)
                EmptyVaultRow.Import ->
                    NavigationRow(ImportCopy.EMPTY_VAULT_ACTION, onOpenImport, icon = R.drawable.ic_onboard_import)
                EmptyVaultRow.Autofill ->
                    NavigationRow(Copy.EMPTY_VAULT_AUTOFILL, onOpenAutofillSettings, icon = R.drawable.ic_onboard_autofill)
                EmptyVaultRow.Sync ->
                    NavigationRow(Copy.EMPTY_VAULT_SYNC, onOpenSync, icon = R.drawable.ic_onboard_sync)
            }
        }
    }
}

private class ItemHolding(
    val menu: CopyMenu?,
    val onHold: (ItemSummary) -> Unit,
    val onCopy: (CopyChoice) -> Unit,
    val onClose: () -> Unit,
)

@Composable
private fun ItemList(
    items: List<ItemSummary>,
    favourites: List<ItemSummary>,
    onOpenItem: (ItemSummary) -> Unit,
    holding: ItemHolding,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Spacing.s4)) {
        if (favourites.isNotEmpty()) {
            item(key = "favourites") { FavouriteStrip(favourites, onOpenItem) }
        }
        item(key = "count") {
            MetaText(Copy.itemCount(items.size), Modifier.padding(top = Spacing.s4, bottom = Spacing.s2))
        }
        items(items = items, key = { it.id }) { item ->
            Box {
                ItemRow(
                    item = item,
                    showFavourite = true,
                    onClick = { onOpenItem(item) },
                    onHold = if (item.kind == ItemKind.Login) ({ holding.onHold(item) }) else null,
                )
                val menu = holding.menu?.takeIf { it.itemId == item.id }
                Menu(menu != null, MenuPlace.BelowEnd, onDismiss = holding.onClose) {
                    menu?.choices?.forEach { choice ->
                        MenuRow(Copy.copyMenuRow(Copy.copyChoice(choice)), onClick = { holding.onCopy(choice) })
                    }
                }
            }
        }
    }
}

@Composable
private fun FavouriteStrip(favourites: List<ItemSummary>, onOpenItem: (ItemSummary) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(Spacing.s1),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = Spacing.s3)
            .horizontalScroll(rememberScrollState())
            .semantics { contentDescription = Copy.FAVOURITES },
    ) {
        favourites.forEach { item ->
            Column(
                modifier = Modifier
                    .width(96.dp)
                    .clickable { onOpenItem(item) }
                    .padding(vertical = Spacing.s1),
            ) {
                ItemAvatar(item.title, item.kind, size = 52.dp)
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.labelMedium,
                    color = SesameTheme.colors.text,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Spacing.s2),
                )
                if (item.subtitle.isNotEmpty()) {
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = SesameTheme.colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

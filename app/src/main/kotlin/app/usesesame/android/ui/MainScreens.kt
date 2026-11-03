package app.usesesame.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary

enum class Destination(val label: String, val icon: Int) {
    Vault(Copy.VAULT, R.drawable.ic_vault),
    Codes(Copy.CODES, R.drawable.ic_codes),
    Settings(Copy.SETTINGS, R.drawable.ic_settings),
}

@Composable
fun MainFrame(
    destination: Destination,
    onSelect: (Destination) -> Unit,
    content: @Composable () -> Unit,
) {
    val colors = SesameTheme.colors
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            .imePadding(),
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(
                    WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                ),
        ) { content() }
        if (!keyboardOpen) {
            HorizontalDivider(color = colors.borderSoft)
            NavigationBar(containerColor = colors.bg, tonalElevation = 0.dp) {
                Destination.entries.forEach { entry ->
                    NavigationBarItem(
                        selected = entry == destination,
                        onClick = { onSelect(entry) },
                        icon = {
                            Icon(painter = painterResource(entry.icon), contentDescription = null)
                        },
                        label = { Text(entry.label, style = MaterialTheme.typography.labelMedium) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = colors.textHeading,
                            selectedTextColor = colors.textHeading,
                            unselectedIconColor = colors.textMuted,
                            unselectedTextColor = colors.textMuted,
                            indicatorColor = colors.chipBg,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
internal fun TabFrame(scrolls: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .then(if (scrolls) Modifier.verticalScroll(scroll) else Modifier)
            .padding(start = Spacing.s4, end = Spacing.s4, top = Spacing.s5),
        content = content,
    )
}

@Composable
fun VaultScreen(
    vaultName: String,
    query: TextFieldState,
    kind: ItemKind?,
    content: VaultContent,
    onSelectKind: (ItemKind?) -> Unit,
    onOpenAllItems: () -> Unit,
    onOpenItem: (ItemSummary) -> Unit = {},
    onOpenGenerator: () -> Unit = {},
    onAdd: () -> Unit = {},
    onOpenImport: () -> Unit = {},
) {
    TabFrame {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScreenTitle(vaultName, Modifier.weight(1f))
            TextAction(Copy.GENERATOR, onOpenGenerator)
            TextAction(Copy.ADD, onAdd)
        }
        Spacer(Modifier.height(Spacing.s4))
        SearchField(query, Copy.SEARCH, MAX_QUERY_LENGTH)
        Spacer(Modifier.height(Spacing.s1))
        KindFilterRow(kind, onSelectKind)
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
        when (content) {
            VaultContent.Loading -> Unit
            is VaultContent.Failed -> ErrorText(
                Copy.errorMessage(content.kind),
                Modifier.padding(vertical = Spacing.s4),
            )
            is VaultContent.Home -> HomeList(content, onOpenAllItems, onOpenItem, onOpenImport)
            is VaultContent.Items -> ItemList(content, kind, query.text.isBlank(), onOpenItem)
        }
    }
}

@Composable
private fun HomeList(
    home: VaultContent.Home,
    onOpenAllItems: () -> Unit,
    onOpenItem: (ItemSummary) -> Unit,
    onOpenImport: () -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        if (home.favourites.isNotEmpty()) {
            item(key = "favourites-heading") { ListHeading(Copy.FAVOURITES) }
            items(items = home.favourites, key = { "favourite-${it.id}" }) { item ->
                ItemRow(item, showKind = true, showFavourite = false, onClick = { onOpenItem(item) })
            }
        }
        if (home.recent.isNotEmpty()) {
            item(key = "recent-heading") { ListHeading(Copy.RECENT) }
            items(items = home.recent, key = { "recent-${it.id}" }) { item ->
                ItemRow(item, showKind = true, showFavourite = true, onClick = { onOpenItem(item) })
            }
        }
        item(key = "all-items") {
            NavigationRow(
                label = Copy.ALL_ITEMS,
                onClick = onOpenAllItems,
                modifier = Modifier.padding(top = Spacing.s4),
            )
        }
        if (home.favourites.isEmpty() && home.recent.isEmpty()) {
            item(key = "import") { NavigationRow(label = ImportCopy.EMPTY_VAULT_ACTION, onClick = onOpenImport) }
        }
    }
}

@Composable
private fun ItemList(
    list: VaultContent.Items,
    kind: ItemKind?,
    browsing: Boolean,
    onOpenItem: (ItemSummary) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxWidth()) {
        if (browsing && kind == null) {
            item(key = "all-items-heading") { ListHeading(Copy.ALL_ITEMS) }
        }
        if (list.items.isEmpty()) {
            item(key = "empty") {
                MetaText(
                    text = when {
                        list.fromSearch -> Copy.NO_RESULTS
                        kind != null -> Copy.NO_ITEMS_OF_KIND
                        else -> Copy.NO_ITEMS
                    },
                    modifier = Modifier.padding(vertical = Spacing.s4),
                )
            }
        }
        items(items = list.items, key = { it.id }) { item ->
            ItemRow(item, showKind = kind == null, showFavourite = true, onClick = { onOpenItem(item) })
        }
    }
}

@Composable
private fun ListHeading(text: String) {
    SectionLabel(text, Modifier.padding(top = Spacing.s4, bottom = Spacing.s1))
}

@Composable
fun CodesScreen(
    content: CodesContent,
    notice: String?,
    onCopy: (CodeRow) -> Unit,
) {
    TabFrame(scrolls = true) {
        ScreenTitle(Copy.CODES)
        Spacer(Modifier.height(Spacing.s3))
        when (content) {
            CodesContent.Loading -> Unit
            is CodesContent.Failed -> ErrorText(Copy.errorMessage(content.kind))
            is CodesContent.Loaded -> {
                notice?.let {
                    MetaText(
                        it,
                        Modifier
                            .padding(bottom = Spacing.s2)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
                if (content.rows.isEmpty()) BodyText(Copy.NO_CODES)
                content.rows.forEach { row -> CodeListRow(row, onCopy) }
            }
        }
        Spacer(Modifier.height(Spacing.s5))
    }
}

@Composable
private fun CodeListRow(row: CodeRow, onCopy: (CodeRow) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(top = Spacing.s3)) {
            Text(
                text = row.title,
                style = MaterialTheme.typography.titleSmall,
                color = SesameTheme.colors.text,
            )
            if (row.subtitle.isNotEmpty()) MetaText(row.subtitle, Modifier.padding(top = 2.dp))
            val current = row.current
            if (current == null) {
                MetaText(Copy.CODE_UNAVAILABLE, Modifier.padding(vertical = Spacing.s2))
            } else {
                CodeValue(current, Modifier.padding(top = Spacing.s2))
                TextAction(
                    Copy.COPY,
                    { onCopy(row) },
                    Modifier.semantics { contentDescription = Copy.copyAction(row.title) },
                )
            }
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
fun SettingsScreen(
    autofillSelected: Boolean,
    onLock: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    onOpenFolders: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenHealth: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    onOpenPasswordChange: () -> Unit = {},
    onOpenRecovery: () -> Unit = {},
    onOpenBackups: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
) {
    TabFrame(scrolls = true) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ScreenTitle(Copy.SETTINGS, Modifier.weight(1f))
            TextAction(Copy.LOCK, onLock)
        }
        Spacer(Modifier.height(Spacing.s2))
        NavigationRow(HealthCopy.TITLE, onOpenHealth)
        NavigationRow(ImportCopy.OPEN_ACTION, onOpenImport)
        NavigationRow(BackupCopy.OPEN_ACTION, onOpenBackups)
        NavigationRow(Copy.FOLDERS, onOpenFolders)
        NavigationRow(Copy.TRASH, onOpenTrash)
        NavigationRow(PasswordChangeCopy.TITLE, onOpenPasswordChange)
        NavigationRow("App settings", onOpenAppSettings)
        NavigationRow("Recovery kit", onOpenRecovery)
        Spacer(Modifier.height(Spacing.s4))
        SectionLabel(Copy.AUTOFILL)
        Spacer(Modifier.height(Spacing.s1))
        BodyText(if (autofillSelected) Copy.AUTOFILL_SELECTED else Copy.AUTOFILL_NOT_SELECTED)
        Spacer(Modifier.height(Spacing.s3))
        SecondaryButton(Copy.AUTOFILL_SETTINGS, onOpenAutofillSettings)
        Spacer(Modifier.height(Spacing.s5))
    }
}

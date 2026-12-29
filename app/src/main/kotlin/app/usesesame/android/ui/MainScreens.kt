package app.usesesame.android.ui

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.usesesame.android.R
import app.usesesame.android.theme.ControlSize
import app.usesesame.android.theme.Radii
import app.usesesame.android.theme.SesameTheme
import app.usesesame.android.theme.Spacing
import app.usesesame.android.theme.Weights
import app.usesesame.android.vault.ItemKind
import app.usesesame.android.vault.ItemSummary

enum class Destination(val label: String, val icon: Int) {
    Vault(Copy.VAULT, R.drawable.ic_vault),
    Codes(Copy.CODES, R.drawable.ic_codes),
    Settings(Copy.SETTINGS, R.drawable.ic_settings),
}

private val RAIL_WIDE_WIDTH = 840.dp
private val RAIL_MIN_WIDTH = 600.dp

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
fun MainFrame(
    destination: Destination,
    onSelect: (Destination) -> Unit,
    content: @Composable () -> Unit,
) {
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    BoxWithConstraints(Modifier.fillMaxSize().background(SesameTheme.colors.frame)) {
        val rail = maxWidth >= RAIL_WIDE_WIDTH || (maxWidth >= RAIL_MIN_WIDTH && maxWidth > maxHeight)
        if (rail) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
                    .padding(end = SheetMargin, bottom = SheetMargin),
            ) {
                RootRail(destination, onSelect)
                Box(Modifier.weight(1f).fillMaxHeight().sheet()) { content() }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.ime.only(WindowInsetsSides.Bottom))
                        .padding(horizontal = SheetMargin)
                        .padding(bottom = if (keyboardOpen) SheetMargin else 0.dp)
                        .sheet(),
                ) {
                    content()
                }
                if (!keyboardOpen) RootBar(destination, onSelect)
            }
        }
    }
}

@Composable
private fun RootBar(destination: Destination, onSelect: (Destination) -> Unit) {
    val key = SesameTheme.colors.frameKey
    val place by animateFloatAsState(
        targetValue = destination.ordinal.toFloat(),
        animationSpec = tween(durationMillis = 340, easing = Glide),
        label = "place",
    )
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))
            .padding(SheetMargin)
            .drawBehind {
                val width = size.width / Destination.entries.size
                val start = width * place
                val left = if (layoutDirection == LayoutDirection.Ltr) start else size.width - start - width
                drawRoundRect(key, Offset(left, 0f), Size(width, size.height), CornerRadius(Radii.key.toPx()))
            }
            .selectableGroup(),
    ) {
        Destination.entries.forEach { entry ->
            val selected = entry == destination
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.s1, Alignment.CenterVertically),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(Radii.key))
                    .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(entry) })
                    .padding(vertical = Spacing.s1),
            ) {
                RootIcon(entry, selected)
                RootLabel(entry, selected, MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private val Glide = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

@Composable
private fun RootIcon(entry: Destination, selected: Boolean) {
    val colors = SesameTheme.colors
    Icon(
        painter = painterResource(entry.icon),
        contentDescription = null,
        tint = if (selected) colors.frameMark else colors.frameInkMuted,
        modifier = Modifier.size(20.dp),
    )
}

@Composable
private fun RootLabel(entry: Destination, selected: Boolean, style: TextStyle) {
    val colors = SesameTheme.colors
    Text(
        text = entry.label,
        style = style.copy(fontWeight = FontWeight(if (selected) Weights.BOLD else Weights.MEDIUM)),
        color = if (selected) colors.frameInk else colors.frameInkMuted,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RootRail(destination: Destination, onSelect: (Destination) -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    val width = when {
        fontScale >= 2f -> 208.dp
        fontScale >= 1.5f -> 176.dp
        else -> 136.dp
    }
    Column(
        verticalArrangement = Arrangement.spacedBy(Spacing.s1),
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .padding(horizontal = Spacing.s2, vertical = Spacing.s2)
            .selectableGroup(),
    ) {
        Destination.entries.forEach { entry ->
            RootRailItem(entry, entry == destination, onSelect)
        }
    }
}

@Composable
private fun RootRailItem(entry: Destination, selected: Boolean, onSelect: (Destination) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.s3),
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = ControlSize.lg)
            .clip(RoundedCornerShape(Radii.key))
            .then(if (selected) Modifier.background(SesameTheme.colors.frameKey) else Modifier)
            .selectable(selected = selected, role = Role.Tab, onClick = { onSelect(entry) })
            .padding(horizontal = Spacing.s3, vertical = Spacing.s2),
    ) {
        RootIcon(entry, selected)
        RootLabel(entry, selected, MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun VaultScreen(
    vaultName: String,
    query: TextFieldState,
    kind: ItemKind?,
    content: VaultContent,
    onSelectKind: (ItemKind?) -> Unit,
    onOpenItem: (ItemSummary) -> Unit = {},
    onOpenGenerator: () -> Unit = {},
    onAdd: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    onOpenAutofillSettings: () -> Unit = {},
    onOpenSync: () -> Unit = {},
    autofillSelected: Boolean = false,
) {
    TabScreen(
        header = {
            PageHeader(
                title = vaultName,
                display = true,
                actions = {
                    TextAction(Copy.GENERATOR, onOpenGenerator)
                    HeaderButton(Copy.ADD, onAdd, primary = true)
                },
            )
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            SearchField(query, Copy.SEARCH, MAX_QUERY_LENGTH)
            Spacer(Modifier.height(Spacing.s1))
            KindFilterRow(kind, onSelectKind)
            when (content) {
                VaultContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
                is VaultContent.Failed -> ErrorText(
                    Copy.errorMessage(content.kind),
                    Modifier.padding(vertical = Spacing.s4),
                )
                is VaultContent.Home -> HomeList(
                    home = content,
                    autofillSelected = autofillSelected,
                    onOpenItem = onOpenItem,
                    onAdd = onAdd,
                    onOpenImport = onOpenImport,
                    onOpenAutofillSettings = onOpenAutofillSettings,
                    onOpenSync = onOpenSync,
                    modifier = Modifier.weight(1f),
                )
                is VaultContent.Items -> ItemList(content, kind, query.text.isBlank(), onOpenItem, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun HomeList(
    home: VaultContent.Home,
    autofillSelected: Boolean,
    onOpenItem: (ItemSummary) -> Unit,
    onAdd: () -> Unit,
    onOpenImport: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    onOpenSync: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Spacing.s4)) {
        if (home.favourites.isNotEmpty()) {
            item(key = "favourites-heading") { ListHeading(Copy.FAVOURITES) }
            items(items = home.favourites, key = { "favourite-${it.id}" }) { item ->
                ItemRow(item, showFavourite = false, onClick = { onOpenItem(item) })
            }
        }
        if (home.recent.isNotEmpty()) {
            item(key = "recent-heading") { ListHeading(Copy.RECENT) }
            items(items = home.recent, key = { "recent-${it.id}" }) { item ->
                ItemRow(item, showFavourite = true, onClick = { onOpenItem(item) })
            }
        }
        if (home.allItems.isEmpty()) {
            item(key = "get-started-heading") { ListHeading(Copy.EMPTY_VAULT_TITLE) }
            items(items = emptyVaultRows(autofillSelected), key = { it.name }) { row ->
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
        } else {
            item(key = "all-items-heading") { ListHeading(Copy.ALL_ITEMS) }
            items(items = home.allItems, key = { "all-${it.id}" }) { item ->
                ItemRow(item, showFavourite = true, onClick = { onOpenItem(item) })
            }
        }
    }
}

@Composable
private fun ItemList(
    list: VaultContent.Items,
    kind: ItemKind?,
    browsing: Boolean,
    onOpenItem: (ItemSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(modifier = modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = Spacing.s4)) {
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
            ItemRow(item, showFavourite = true, onClick = { onOpenItem(item) })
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
    val filter = rememberFilterState()
    TabScreen(
        header = { PageHeader(Copy.CODES, display = true) },
    ) {
        Column(Modifier.fillMaxSize()) {
            val rows = (content as? CodesContent.Loaded)?.rows.orEmpty()
            if (rows.isNotEmpty()) {
                SearchField(filter, Copy.SEARCH_CODES, MAX_QUERY_LENGTH)
                Spacer(Modifier.height(Spacing.s2))
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                when (content) {
                    CodesContent.Loading -> MetaText(Copy.LOADING, Modifier.padding(vertical = Spacing.s4))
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
                        if (rows.isEmpty()) {
                            BodyText(Copy.NO_CODES)
                        } else {
                            val shown = filterCodeRows(rows, filter.text.toString())
                            if (shown.isEmpty()) {
                                BodyText(Copy.NO_CODE_MATCHES)
                            } else {
                                shown.forEach { row -> CodeListRow(row, onCopy) }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(Spacing.s5))
            }
        }
    }
}

@Composable
private fun CodeListRow(row: CodeRow, onCopy: (CodeRow) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = Copy.copyAction(row.title)) { onCopy(row) }
                .padding(top = Spacing.s3),
        ) {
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
                    Modifier
                        .align(Alignment.End)
                        .semantics { contentDescription = Copy.copyAction(row.title) },
                )
            }
        }
        HorizontalDivider(color = SesameTheme.colors.borderSoft)
    }
}

@Composable
fun SettingsScreen(
    autofillSelected: Boolean,
    settingsError: String? = null,
    onLock: () -> Unit,
    onOpenAutofillSettings: () -> Unit,
    onOpenFolders: () -> Unit = {},
    onOpenTrash: () -> Unit = {},
    onOpenHealth: () -> Unit = {},
    onOpenImport: () -> Unit = {},
    onOpenPasswordChange: () -> Unit = {},
    onOpenRecovery: () -> Unit = {},
    onOpenBackups: () -> Unit = {},
    onOpenPcLink: () -> Unit = {},
    pcLinkDetail: String? = null,
    onOpenSync: () -> Unit = {},
    syncDetail: String? = null,
    onOpenAppSettings: () -> Unit = {},
    onRemoveVault: () -> Unit = {},
) {
    TabScreen(
        header = {
            PageHeader(
                title = Copy.SETTINGS,
                display = true,
                actions = { TextAction(Copy.LOCK, onLock) },
            )
        },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState()),
        ) {
            ErrorText(settingsError, Modifier.padding(top = Spacing.s2))
            SettingsGroup(Copy.SECTION_VAULT) {
                NavigationRow(HealthCopy.TITLE, onOpenHealth)
                NavigationRow(ImportCopy.OPEN_ACTION, onOpenImport)
                NavigationRow(BackupCopy.OPEN_ACTION, onOpenBackups)
                NavigationRow(PcLinkCopy.SETTINGS_ENTRY, onOpenPcLink, detail = pcLinkDetail)
                NavigationRow(SyncCopy.SETTINGS_ENTRY, onOpenSync, detail = syncDetail)
            }
            SettingsGroup(Copy.SECTION_SECURITY) {
                NavigationRow(Copy.RECOVERY_KIT, onOpenRecovery)
                NavigationRow(PasswordChangeCopy.TITLE, onOpenPasswordChange)
                NavigationRow(
                    label = Copy.AUTOFILL,
                    onClick = onOpenAutofillSettings,
                    detail = if (autofillSelected) Copy.AUTOFILL_SELECTED else Copy.AUTOFILL_NOT_SELECTED,
                )
            }
            SettingsGroup(Copy.SECTION_ORGANIZATION) {
                NavigationRow(Copy.FOLDERS, onOpenFolders)
                NavigationRow(Copy.TRASH, onOpenTrash)
            }
            SettingsGroup(Copy.SECTION_APP) {
                NavigationRow(Copy.APP_SETTINGS, onOpenAppSettings)
            }
            TextAction(
                RemoveVaultCopy.TITLE,
                onRemoveVault,
                Modifier.padding(top = Spacing.s5),
                destructive = true,
            )
            Spacer(Modifier.height(Spacing.s5))
        }
    }
}

@Composable
private fun SettingsGroup(label: String, content: @Composable () -> Unit) {
    SectionLabel(label, Modifier.padding(top = Spacing.s5, bottom = Spacing.s1))
    content()
}

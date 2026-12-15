package app.glassfm.feature.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassMenu
import app.glassfm.core.designsystem.GlassMenuItem
import app.glassfm.core.designsystem.MenuDivider
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.model.DateFilter
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Location
import app.glassfm.core.model.SizeFilter
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.folderPath
import app.glassfm.core.model.formatBytes

private val BarShape = RoundedCornerShape(Radius.xl)

/** Основная панель: места, заголовок, поиск и меню; при выделении и поиске — свои варианты. */
@Composable
fun TopBar(ui: WorkspaceUi, onAction: (WsAction) -> Unit, onPlaces: () -> Unit, showPlacesButton: Boolean) {
    val pane = ui.activePane
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.m, vertical = Spacing.xs)
            .glass(BarShape, fill = 0.12f)
            .heightIn(min = 52.dp)
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            pane.selected.isNotEmpty() -> SelectionBarContent(pane, onAction)
            ui.search != null -> SearchBarContent(ui, onAction)
            else -> {
                if (showPlacesButton) GlassIconButton(GlassIcons.Menu, "Места", onPlaces)
                Column(Modifier.weight(1f).padding(start = if (showPlacesButton) 0.dp else Spacing.m)) {
                    Text(pane.location.title(ui.roots), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    subtitle(ui, pane)?.let { Text(it, fontSize = 11.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                GlassIconButton(GlassIcons.Search, "Поиск", { onAction(WsAction.OpenSearch) })
                OverflowMenu(ui, onAction)
            }
        }
    }
}

private fun subtitle(ui: WorkspaceUi, pane: PaneUi): String? = when (val loc = pane.location) {
    is Location.Search -> loc.filtersLabel() ?: "в «${Location.Folder(loc.root).title(ui.roots)}»"
    is Location.Folder -> loc.path
    is Location.Archive -> loc.archivePath
    Location.Trash -> pane.items?.let { items -> "${items.size} · ${formatBytes(items.sumOf { it.sizeBytes })}" }
    else -> null
}

@Composable
private fun RowScope.SelectionBarContent(pane: PaneUi, onAction: (WsAction) -> Unit) {
    val selected = pane.selectedItems
    GlassIconButton(GlassIcons.Close, "Снять выделение", { onAction(WsAction.ClearSelection) })
    Column(Modifier.weight(1f)) {
        Text("Выбрано: ${pane.selected.size}", fontWeight = FontWeight.SemiBold, maxLines = 1)
        val files = selected.filter { !it.isDirectory }
        val folders = selected.size - files.size
        val info = listOfNotNull(
            files.takeIf { it.isNotEmpty() }?.let { formatBytes(it.sumOf { f -> f.sizeBytes }) },
            folders.takeIf { it > 0 }?.let { "папок: $it" },
        ).joinToString(" · ")
        if (info.isNotEmpty()) Text(info, fontSize = 11.sp, color = GlassColors.TextMid, maxLines = 1)
    }
    GlassIconButton(GlassIcons.SelectAll, "Выделить всё", { onAction(WsAction.SelectAll) })
    var open by remember { mutableStateOf(false) }
    Box {
        GlassIconButton(GlassIcons.More, "Ещё", { open = true })
        GlassMenu(open, { open = false }) {
            GlassMenuItem("Обратить выделение", { open = false; onAction(WsAction.InvertSelection) }, GlassIcons.Invert)
            GlassMenuItem("Выделить диапазон", { open = false; onAction(WsAction.SelectRange) }, GlassIcons.Rows, hint = "между крайними")
            GlassMenuItem("Снять выделение", { open = false; onAction(WsAction.ClearSelection) }, GlassIcons.Close)
        }
    }
}

@Composable
private fun RowScope.SearchBarContent(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val s = ui.search ?: return
    GlassIconButton(GlassIcons.Back, "Закрыть поиск", { onAction(WsAction.CloseSearch) })
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    TextField(
        value = s.query.text,
        onValueChange = { onAction(WsAction.UpdateSearch(s.query.copy(text = it), s.scope)) },
        singleLine = true,
        placeholder = { Text("Имя, слова или маска *.pdf", color = GlassColors.TextLow) },
        colors = TextFieldDefaults.colors(
            focusedContainerColor = Color.Transparent, unfocusedContainerColor = Color.Transparent,
            focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, cursorColor = GlassColors.Aqua,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        modifier = Modifier.weight(1f).focusRequester(focus),
    )
    if (s.query.text.isNotEmpty()) GlassIconButton(GlassIcons.Close, "Очистить", { onAction(WsAction.UpdateSearch(s.query.copy(text = ""), s.scope)) })
    GlassIconButton(GlassIcons.Filter, "Фильтры поиска", { onAction(WsAction.ToggleSearchFilters) }, active = s.showFilters || s.query.hasFilters || s.query.contents)
}

/** Фильтры поиска — как вкладка «Поиск» в Проводнике: тип, размер, дата, где искать. */
@Composable
fun SearchFilters(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val s = ui.search ?: return
    if (!s.showFilters) return
    val q = s.query
    fun update(query: app.glassfm.core.model.SearchQuery = q, scope: SearchScope = s.scope) = onAction(WsAction.UpdateSearch(query, scope))
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs).glass(RoundedCornerShape(Radius.l), fill = 0.08f).padding(Spacing.s),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        ChipRow {
            SearchScope.entries.forEach { scope -> GlassChip(scope.label, s.scope == scope, { update(scope = scope) }) }
            GlassChip("В содержимом", q.contents, { update(q.copy(contents = !q.contents)) }, icon = GlassIcons.Text)
            GlassChip("Скрытые", q.includeHidden, { update(q.copy(includeHidden = !q.includeHidden)) }, icon = GlassIcons.Eye)
        }
        ChipRow {
            GlassChip("Любой тип", q.category == null, { update(q.copy(category = null)) })
            FileCategory.entries.filter { it != FileCategory.OTHER }.forEach { c ->
                GlassChip(c.label, q.category == c, { update(q.copy(category = if (q.category == c) null else c)) })
            }
        }
        ChipRow { SizeFilter.entries.forEach { f -> GlassChip(f.label, q.size == f, { update(q.copy(size = f)) }) } }
        ChipRow { DateFilter.entries.forEach { f -> GlassChip(f.label, q.modified == f, { update(q.copy(modified = f)) }) } }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) { content() }
}

@Composable
private fun OverflowMenu(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val pane = ui.activePane
    val loc = pane.location
    val folder = (loc as? Location.Folder)?.path
    fun act(a: WsAction) {
        open = false
        onAction(a)
    }
    Box {
        GlassIconButton(GlassIcons.More, "Меню", { open = true })
        GlassMenu(open, { open = false }) {
            if (folder != null) {
                GlassMenuItem("Новая папка", { act(WsAction.AskNew(folder = true)) }, GlassIcons.FolderPlus, hint = "F10")
                GlassMenuItem("Новый файл", { act(WsAction.AskNew(folder = false)) }, GlassIcons.FilePlus)
                MenuDivider()
            }
            GlassMenuItem("Новая вкладка", { act(WsAction.NewTab()) }, GlassIcons.Tab, hint = "Ctrl+T")
            GlassMenuItem(if (ui.split) "Закрыть вторую панель" else "Разделить окно", { act(WsAction.ToggleSplit) }, GlassIcons.Split, hint = "F3")
            MenuDivider()
            ViewMode.entries.forEach { m ->
                val icon = when (m) {
                    ViewMode.LIST -> GlassIcons.List
                    ViewMode.COMPACT -> GlassIcons.Rows
                    ViewMode.GRID -> GlassIcons.Grid
                }
                GlassMenuItem(m.label, { act(WsAction.SetViewMode(m)) }, icon, checked = ui.prefs.mode == m)
            }
            GlassMenuItem("Сортировка и вид…", { act(WsAction.ShowDialog(WsDialog.ViewOptions)) }, GlassIcons.Sort)
            GlassMenuItem("Показывать скрытые", { act(WsAction.ToggleHidden) }, GlassIcons.Eye, checked = ui.prefs.showHidden, hint = "Ctrl+H")
            GlassMenuItem("Фильтр", { act(WsAction.SetFilter(pane.filter ?: "")) }, GlassIcons.Filter, hint = "Ctrl+I")
            MenuDivider()
            if (loc == Location.Trash) {
                GlassMenuItem("Очистить корзину", { act(WsAction.EmptyTrash()) }, GlassIcons.Trash, danger = true, enabled = !pane.items.isNullOrEmpty())
            }
            GlassMenuItem("Выделить всё", { act(WsAction.SelectAll) }, GlassIcons.SelectAll, hint = "Ctrl+A")
            ui.undoLabel?.let { GlassMenuItem(it, { act(WsAction.Undo) }, GlassIcons.Undo, hint = "Ctrl+Z") }
            if (folder != null) {
                val bookmarked = ui.settings.bookmarks.any { it.path == folder }
                GlassMenuItem(if (bookmarked) "Убрать из избранного" else "В избранное", { act(WsAction.ToggleBookmark(folder)) }, GlassIcons.Star)
                GlassMenuItem("Свойства папки", { act(WsAction.ShowProperties(listOf(folder))) }, GlassIcons.Info, hint = "Alt+Enter")
                GlassMenuItem("Анализ места", { act(WsAction.Analyze(folder)) }, GlassIcons.Chart)
                GlassMenuItem("Копировать путь", { act(WsAction.CopyPath(listOf(folder))) }, GlassIcons.Link)
                GlassMenuItem("Ярлык на экран", { act(WsAction.PinShortcut(folder)) }, GlassIcons.Pin)
            } else if (loc.folderPath != null) {
                GlassMenuItem("Анализ места", { act(WsAction.Analyze(loc.folderPath)) }, GlassIcons.Chart)
            }
            GlassMenuItem("Обновить", { act(WsAction.Refresh) }, GlassIcons.Refresh, hint = "F5")
            MenuDivider()
            GlassMenuItem("Клавиши", { act(WsAction.ShowDialog(WsDialog.Shortcuts)) }, GlassIcons.Keyboard)
            GlassMenuItem("Настройки", { act(WsAction.OpenSettings) }, GlassIcons.Settings)
        }
    }
}

/** Вкладки — только когда их больше одной, как в Dolphin. */
@Composable
fun TabStrip(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    if (ui.tabs.size < 2) return
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.m, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ui.tabs.forEach { tab ->
            val active = tab.id == ui.activeTabId
            val title = ui.panes[tab.activePane]?.location?.title(ui.roots) ?: "…"
            Row(
                Modifier
                    .focusRing(RoundedCornerShape(Radius.m))
                    .clip(RoundedCornerShape(Radius.m))
                    .background(if (active) GlassColors.Aqua.copy(alpha = 0.18f) else GlassColors.Tint.copy(alpha = 0.06f))
                    .clickable { onAction(WsAction.SelectTab(tab.id)) }
                    .padding(start = Spacing.m, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tab.panes.size > 1) Icon(GlassIcons.Split, null, Modifier.size(14.dp).padding(end = 2.dp), tint = GlassColors.TextMid)
                Text(title, Modifier.padding(vertical = 7.dp).widthIn(max = 150.dp), fontSize = 13.sp, color = if (active) GlassColors.Aqua else GlassColors.TextHigh, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Box(Modifier.size(30.dp).focusRing(RoundedCornerShape(50)).clip(RoundedCornerShape(50)).clickable { onAction(WsAction.CloseTab(tab.id)) }, contentAlignment = Alignment.Center) {
                    Icon(GlassIcons.Close, "Закрыть вкладку", Modifier.size(14.dp), tint = GlassColors.TextMid)
                }
            }
        }
        Box(Modifier.size(34.dp).focusRing(RoundedCornerShape(50)).clip(RoundedCornerShape(50)).clickable { onAction(WsAction.NewTab()) }, contentAlignment = Alignment.Center) {
            Icon(GlassIcons.Plus, "Новая вкладка", Modifier.size(18.dp), tint = GlassColors.TextMid)
        }
    }
}

/** Назад/вперёд/вверх и хлебные крошки; касание пустого места — ввод пути (Ctrl+L). */
@Composable
fun NavRow(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val pane = ui.activePane
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(GlassIcons.Back, "Назад", { onAction(WsAction.Back) }, enabled = pane.canBack || pane.canUp)
        GlassIconButton(GlassIcons.Forward, "Вперёд", { onAction(WsAction.Forward) }, enabled = pane.canForward)
        GlassIconButton(GlassIcons.Up, "Вверх", { onAction(WsAction.Up) }, enabled = pane.canUp)
        if (ui.pathEdit != null) {
            PathField(ui.pathEdit, onAction, Modifier.weight(1f))
        } else {
            Crumbs(ui, pane, onAction, Modifier.weight(1f))
        }
    }
}

@Composable
private fun PathField(text: String, onAction: (WsAction) -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    TextField(
        value = text,
        onValueChange = { onAction(WsAction.EditPath(it)) },
        singleLine = true,
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = GlassColors.TextHigh),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = GlassColors.Tint.copy(alpha = 0.06f), unfocusedContainerColor = GlassColors.Tint.copy(alpha = 0.06f),
            focusedIndicatorColor = GlassColors.Aqua, unfocusedIndicatorColor = Color.Transparent, cursorColor = GlassColors.Aqua,
        ),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onAction(WsAction.SubmitPath) }),
        trailingIcon = { GlassIconButton(GlassIcons.Done, "Перейти", { onAction(WsAction.SubmitPath) }) },
        modifier = modifier.focusRequester(focus),
    )
}

@Composable
private fun Crumbs(ui: WorkspaceUi, pane: PaneUi, onAction: (WsAction) -> Unit, modifier: Modifier) {
    val crumbs = pane.location.crumbs(ui.roots)
    val scroll = rememberScrollState()
    LaunchedEffect(crumbs) { scroll.scrollTo(scroll.maxValue) }
    Row(
        modifier
            .focusRing(RoundedCornerShape(Radius.s))
            .clip(RoundedCornerShape(Radius.s))
            .clickable(enabled = pane.location.folderPath != null) { onAction(WsAction.EditPath(pane.location.folderPath ?: "")) }
            .horizontalScroll(scroll)
            .padding(vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, crumb ->
            val last = i == crumbs.lastIndex
            if (i > 0) Icon(GlassIcons.Chevron, null, Modifier.size(14.dp), tint = GlassColors.TextLow)
            val target = crumbTarget(pane.location, crumb.path)
            Text(
                crumb.label,
                Modifier
                    .focusRing(RoundedCornerShape(Radius.s))
                    .clip(RoundedCornerShape(Radius.s))
                    .clickable(enabled = !last && target != null) { target?.let { onAction(WsAction.Open(it)) } }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                fontSize = 13.sp,
                color = if (last) GlassColors.TextHigh else GlassColors.TextMid,
                fontWeight = if (last) FontWeight.SemiBold else FontWeight.Normal,
                maxLines = 1,
            )
        }
        Spacer(Modifier.width(Spacing.xl))
    }
}

private fun crumbTarget(location: Location, path: String): Location? = when {
    path.isEmpty() -> null
    location is Location.Archive && "!/" in path -> Location.Archive(location.archivePath, path.substringAfter("!/"))
    location is Location.Archive && path == location.archivePath -> Location.Archive(location.archivePath, "")
    else -> Location.Folder(path)
}

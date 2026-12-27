package app.glassfm.feature.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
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
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.MenuDivider
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.ScreenHeading
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ToolbarDivider
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.icon
import app.glassfm.core.model.DateFilter
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Location
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizeFilter
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.folderPath
import app.glassfm.core.model.objectsLabel

private val BarShape = RoundedCornerShape(Radius.xl)

/** Основная панель: места, заголовок, поиск и меню; при выделении и поиске — свои варианты. */
@Composable
fun TopBar(ui: WorkspaceUi, onAction: (WsAction) -> Unit, onPlaces: () -> Unit, showPlacesButton: Boolean) {
    val pane = ui.activePane
    val selecting = pane.selected.isNotEmpty()
    if (!selecting && ui.search == null) {
        BoxWithConstraints {
            val small = maxWidth < 360.dp * LocalDensity.current.fontScale
            ScreenHeading(
                title = pane.location.title(ui.roots),
                subtitle = pane.summary(brief = small),
                leading = if (showPlacesButton) { { GlassIconButton(GlassIcons.Menu, "Места", onPlaces) } } else null,
                actions = {
                    GlassIconButton(GlassIcons.Search, "Поиск", { onAction(WsAction.OpenSearch) })
                    OverflowMenu(ui, onAction)
                },
            )
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.s)
                .glass(BarShape, fill = 0.13f, glow = true)
                .heightIn(min = 52.dp).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) SelectionBarContent(pane, onAction) else SearchBarContent(ui, onAction)
        }
    }
}

internal fun PaneUi.summary(brief: Boolean = false): String? {
    if (error != null) return null
    val visible = items ?: return "Загрузка…"
    return buildList {
        val available = total - hidden
        val narrowed = !filter.isNullOrBlank() && visible.size < available
        add(when {
            truncated && visible.size < total -> "${visible.size} из первых $total"
            truncated -> "Первые $total"
            narrowed -> "${visible.size} из $available"
            else -> objectsLabel(visible.size.toLong())
        })
        if (hidden > 0 && !brief) add("скрыто $hidden")
        if (location == Location.Trash && visible.isNotEmpty()) trashTotals.sizeLabel?.let { add(it) }
    }.joinToString("  ·  ")
}

@Composable
private fun RowScope.SelectionBarContent(pane: PaneUi, onAction: (WsAction) -> Unit) {
    val totals = pane.selectionTotals
    GlassIconButton(GlassIcons.Close, "Снять выделение", { onAction(WsAction.ClearSelection) })
    Column(Modifier.weight(1f)) {
        Text("Выбрано: ${pane.selected.size}", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        val info = listOfNotNull(
            totals.sizeLabel,
            totals.folders.takeIf { it > 0 }?.let { "папок: $it" },
        ).joinToString(" · ")
        if (info.isNotEmpty()) Text(info, fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val keyboard = LocalSoftwareKeyboardController.current
    GlassIconButton(GlassIcons.Back, "Закрыть поиск", { onAction(WsAction.CloseSearch) })
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    GlassTextField(
        value = s.query.text,
        onValueChange = { onAction(WsAction.UpdateSearch(s.query.copy(text = it), s.scope)) },
        modifier = Modifier.weight(1f).focusRequester(focus),
        placeholder = "Имя или маска *.pdf",
        transparent = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
    )
    if (s.query.text.isNotEmpty()) GlassIconButton(GlassIcons.Close, "Очистить", { onAction(WsAction.UpdateSearch(s.query.copy(text = ""), s.scope)) })
    GlassIconButton(GlassIcons.Filter, "Фильтры поиска", {
        keyboard?.hide()
        onAction(WsAction.ToggleSearchFilters)
    }, active = s.showFilters || s.query.hasFilters || s.query.contents || s.query.includeHidden || s.scope == SearchScope.VOLUME)
}

/** Выбранные значения остаются на виду даже при узкой ширине окна. */
@Composable
fun SearchFilters(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val s = ui.search ?: return
    val q = s.query
    fun update(query: SearchQuery = q, scope: SearchScope = s.scope) = onAction(WsAction.UpdateSearch(query, scope))
    AnimatedVisibility(s.showFilters && ui.activePane.selected.isEmpty()) {
        BoxWithConstraints(Modifier.padding(horizontal = Spacing.m).padding(bottom = Spacing.s)) {
            val scale = LocalDensity.current.fontScale
            val singleRow = maxWidth >= 684.dp * scale
            val icons = maxWidth >= (if (singleRow) 780.dp else 386.dp) * scale
            val compact = maxWidth < 342.dp * scale
            val shape = RoundedCornerShape(Radius.l)
            val whereAndType: @Composable RowScope.() -> Unit = {
                FilterOption(
                    if (s.scope == SearchScope.HERE) "В папке" else "В хранилище",
                    SearchScope.entries, { it.label }, s.scope, { update(scope = it) },
                    Modifier.weight(1f), if (icons) GlassIcons.Locate else null,
                    active = s.scope == SearchScope.VOLUME,
                )
                FilterOption(
                    if (compact && q.category == FileCategory.IMAGES) "Фото" else q.category?.label ?: "Любой тип",
                    listOf(null) + FileCategory.entries.filter { it != FileCategory.OTHER },
                    { it?.label ?: "Любой тип" }, q.category, { update(q.copy(category = it)) },
                    Modifier.weight(1f), if (icons) GlassIcons.File else null,
                    active = q.category != null,
                )
            }
            val sizeAndDate: @Composable RowScope.() -> Unit = {
                FilterOption(
                    q.size.label, SizeFilter.entries, { it.label }, q.size, { update(q.copy(size = it)) },
                    Modifier.weight(1f), if (icons) GlassIcons.Drive else null,
                    active = q.size != SizeFilter.ANY,
                )
                FilterOption(
                    q.modified.label, DateFilter.entries, { it.label }, q.modified, { update(q.copy(modified = it)) },
                    Modifier.weight(1f), if (icons) GlassIcons.Clock else null,
                    active = q.modified != DateFilter.ANY,
                )
            }
            Column(
                Modifier.fillMaxWidth().glass(shape, fill = 0.09f, scrim = 0.24f)
                    .heightIn(max = maxHeight * 0.62f).verticalScroll(rememberScrollState()).padding(Spacing.s),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    whereAndType()
                    if (singleRow) sizeAndDate()
                }
                if (!singleRow) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.xs), content = sizeAndDate)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (Paths.isRemote(s.origin)) {
                        Text("Только имена", Modifier.weight(1f, fill = !singleRow), color = GlassColors.TextMid, fontSize = 13.sp)
                    } else {
                        GlassChip(
                            "В тексте", q.contents, { update(q.copy(contents = !q.contents)) },
                            Modifier.weight(1f, fill = !singleRow), if (compact) null else GlassIcons.Text,
                        )
                    }
                    GlassChip(
                        "Скрытые", q.includeHidden, { update(q.copy(includeHidden = !q.includeHidden)) },
                        Modifier.weight(1f, fill = !singleRow), if (compact) null else GlassIcons.Eye,
                    )
                    GlassIconButton(
                        GlassIcons.Undo, "Сбросить фильтры", { update(SearchQuery(q.text), SearchScope.HERE) },
                        enabled = q.hasFilters || q.includeHidden || q.contents || s.scope != SearchScope.HERE,
                    )
                }
            }
        }
    }
}

@Composable
private fun <T> FilterOption(
    title: String,
    options: List<T>,
    label: (T) -> String,
    current: T,
    onChange: (T) -> Unit,
    modifier: Modifier,
    icon: ImageVector?,
    active: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(Radius.m)
    val ink = if (active) GlassColors.Aqua else GlassColors.TextHigh
    Box(modifier) {
        Row(
            Modifier.fillMaxWidth().focusRing(shape).clip(shape)
                .background(if (active) GlassColors.Aqua.copy(alpha = 0.12f) else GlassColors.Tint.copy(alpha = 0.065f))
                .clickable(role = Role.DropdownList) { open = true }.heightIn(min = 48.dp).padding(horizontal = Spacing.s),
            horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(icon, null, Modifier.size(17.dp), tint = ink)
            Text(title, Modifier.weight(1f), fontSize = 13.sp, color = ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(GlassIcons.Expand, null, Modifier.size(16.dp), tint = ink)
        }
        GlassMenu(open, { open = false }) {
            options.forEach { option ->
                GlassMenuItem(label(option), { open = false; onChange(option) }, checked = current == option)
            }
        }
    }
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
                GlassMenuItem(m.label, { act(WsAction.SetViewMode(m)) }, m.icon, checked = ui.prefs.mode == m)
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
    val index = ui.tabs.indexOfFirst { it.id == ui.activeTabId }.coerceAtLeast(0)
    val state = rememberLazyListState(initialFirstVisibleItemIndex = index)
    LaunchedEffect(index, ui.tabs.size) {
        val layout = state.layoutInfo
        val visible = layout.visibleItemsInfo.firstOrNull { it.index == index }
        if (visible == null || visible.offset < 0 || visible.offset + visible.size > layout.viewportEndOffset - layout.afterContentPadding) {
            state.animateScrollToItem(index)
        }
    }
    LazyRow(
        Modifier.fillMaxWidth(),
        state = state,
        contentPadding = PaddingValues(horizontal = Spacing.m, vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(ui.tabs, key = { it.id }) { tab ->
            val active = tab.id == ui.activeTabId
            val title = ui.panes[tab.activePane]?.location?.title(ui.roots) ?: "…"
            Row(
                Modifier.semantics { selected = active }
                    .focusRing(RoundedCornerShape(Radius.m))
                    .clip(RoundedCornerShape(Radius.m))
                    .background(if (active) GlassColors.Aqua.copy(alpha = 0.18f) else GlassColors.Tint.copy(alpha = 0.06f))
                    .clickable(role = Role.Tab) { onAction(WsAction.SelectTab(tab.id)) }
                    .padding(start = Spacing.m, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (tab.panes.size > 1) Icon(GlassIcons.Split, null, Modifier.size(14.dp).padding(end = 2.dp), tint = GlassColors.TextMid)
                Text(title, Modifier.padding(vertical = 7.dp).widthIn(max = 150.dp), fontSize = 13.sp, color = if (active) GlassColors.Aqua else GlassColors.TextHigh, maxLines = 1, overflow = TextOverflow.Ellipsis)
                GlassIconButton(GlassIcons.Close, "Закрыть вкладку «$title»", { onAction(WsAction.CloseTab(tab.id)) }, tint = GlassColors.TextMid)
            }
        }
        item(key = "new") {
            GlassIconButton(GlassIcons.Plus, "Новая вкладка", { onAction(WsAction.NewTab()) })
        }
    }
}

/** Назад/вперёд/вверх и хлебные крошки; касание пустого места — ввод пути (Ctrl+L). */
@Composable
fun NavRow(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val pane = ui.activePane
    BoxWithConstraints {
        val compact = maxWidth < 392.dp * LocalDensity.current.fontScale
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.m).padding(bottom = Spacing.s)
                .glass(BarShape, fill = 0.09f, scrim = 0.16f).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (ui.pathEdit != null) {
                GlassIconButton(GlassIcons.Close, "Отменить ввод пути", { onAction(WsAction.EditPath(null)) })
                PathField(ui.pathEdit, onAction, Modifier.weight(1f))
            } else {
                GlassIconButton(GlassIcons.Back, "Назад", { onAction(WsAction.Back) }, enabled = pane.canBack || pane.canUp)
                if (!compact || pane.canForward) GlassIconButton(GlassIcons.Forward, "Вперёд", { onAction(WsAction.Forward) }, enabled = pane.canForward)
                if (!compact || pane.canUp) GlassIconButton(GlassIcons.Up, "На уровень выше", { onAction(WsAction.Up) }, enabled = pane.canUp)
                ToolbarDivider()
                if (pane.location.folderPath != null) {
                    Crumbs(ui, pane, onAction, Modifier.weight(1f))
                } else {
                    Spacer(Modifier.weight(1f))
                    GlassIconButton(GlassIcons.Filter, "Фильтр по имени", { onAction(WsAction.SetFilter(if (pane.filter == null) "" else null)) }, active = pane.filter != null)
                    GlassIconButton(GlassIcons.Refresh, "Обновить", { onAction(WsAction.Refresh) })
                }
            }
        }
    }
}

@Composable
private fun PathField(text: String, onAction: (WsAction) -> Unit, modifier: Modifier) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    GlassTextField(
        value = text,
        onValueChange = { newText -> onAction(WsAction.EditPath(newText)) },
        modifier = modifier.focusRequester(focus),
        placeholder = "",
        transparent = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
        keyboardActions = KeyboardActions(onGo = { onAction(WsAction.SubmitPath) }),
        trailing = { GlassIconButton(GlassIcons.Done, "Перейти", { onAction(WsAction.SubmitPath) }) },
    )
}

@Composable
private fun Crumbs(ui: WorkspaceUi, pane: PaneUi, onAction: (WsAction) -> Unit, modifier: Modifier) {
    val crumbs = remember(pane.location, ui.roots) { pane.location.crumbs(ui.roots) }
    val scroll = rememberScrollState()
    LaunchedEffect(crumbs) { scroll.scrollTo(scroll.maxValue) }
    Row(
        modifier
            .focusRing(RoundedCornerShape(Radius.s))
            .clip(RoundedCornerShape(Radius.s))
            .clickable(onClickLabel = "Ввести путь", enabled = pane.location.folderPath != null) { onAction(WsAction.EditPath(pane.location.folderPath ?: "")) }
            .horizontalScroll(scroll)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        crumbs.forEachIndexed { i, crumb ->
            val last = i == crumbs.lastIndex
            val home = i == 0 && !last && crumb.path in ui.roots
            if (i > 0) Icon(GlassIcons.Chevron, null, Modifier.size(14.dp), tint = GlassColors.TextLow)
            val target = crumbTarget(pane.location, crumb.path)
            if (home && target != null) {
                GlassIconButton(GlassIcons.Home, crumb.label, { onAction(WsAction.Open(target)) }, Modifier.size(40.dp), tint = GlassColors.TextMid)
            } else Text(
                if (crumbs.size == 1 && pane.location is Location.Folder) pane.location.path else crumb.label,
                Modifier
                    .then(if (last || target == null) Modifier else Modifier.focusRing(RoundedCornerShape(Radius.s))
                        .clip(RoundedCornerShape(Radius.s)).clickable { onAction(WsAction.Open(target)) })
                    .padding(horizontal = Spacing.s, vertical = Spacing.m),
                fontSize = 13.sp,
                color = if (last) GlassColors.TextHigh else GlassColors.TextMid,
                fontWeight = if (last) FontWeight.Medium else FontWeight.Normal,
                maxLines = 1,
            )
        }
        Icon(GlassIcons.Edit, null, Modifier.padding(end = Spacing.s).size(15.dp), tint = GlassColors.TextLow)
    }
}

private fun crumbTarget(location: Location, path: String): Location? = when {
    path.isEmpty() -> null
    location is Location.Archive && "!/" in path -> Location.Archive(location.archivePath, path.substringAfter("!/"))
    location is Location.Archive && path == location.archivePath -> Location.Archive(location.archivePath, "")
    else -> Location.Folder(path)
}

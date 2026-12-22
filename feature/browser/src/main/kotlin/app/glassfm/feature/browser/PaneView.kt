package app.glassfm.feature.browser

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.Appear
import app.glassfm.core.designsystem.AppearWindow
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.FolderArt
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.accentBorder
import app.glassfm.core.designsystem.fadeSlideIn
import app.glassfm.core.designsystem.floating
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.pulse
import app.glassfm.core.designsystem.shimmer
import app.glassfm.core.designsystem.twinkle
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.formatBytes

internal sealed class PaneScroll(val mode: ViewMode) {
    abstract val index: Int
    abstract val offset: Int

    class Rows(mode: ViewMode, first: Int, pixels: Int) : PaneScroll(mode) {
        val state = LazyListState(first, pixels)
        override val index get() = state.firstVisibleItemIndex
        override val offset get() = state.firstVisibleItemScrollOffset
    }

    class Tiles(first: Int, pixels: Int) : PaneScroll(ViewMode.GRID) {
        val state = LazyGridState(first, pixels)
        override val index get() = state.firstVisibleItemIndex
        override val offset get() = state.firstVisibleItemScrollOffset
    }
}

/**
 * История одной панели. Ушли с экрана — храним только числа, без ссылок на разметку.
 * При смене вида старая и новая разметки ненадолго существуют одновременно, поэтому
 * передаём индекс первого видимого файла, а у каждой разметки остаётся свой список.
 */
class ScrollMemory {
    private data class Position(val mode: ViewMode, val index: Int, val offset: Int)

    private val places = object : LinkedHashMap<String, Position>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Position>) = size > 64
    }
    private var currentKey = ""
    private var current: PaneScroll? = null

    internal fun forView(key: String, mode: ViewMode): PaneScroll {
        // При переходе в две панели новое дерево появляется до удаления старого.
        // Даже для того же вида ему нужен собственный объект прокрутки.
        current?.let(::release)
        val previous = places[key]
        val first = previous?.index ?: 0
        val offset = if (previous?.mode == mode) previous.offset else 0
        val next = if (mode == ViewMode.GRID) PaneScroll.Tiles(first, offset) else PaneScroll.Rows(mode, first, offset)
        currentKey = key
        current = next
        return next
    }

    internal fun release(scroll: PaneScroll) {
        if (current !== scroll) return
        places[currentKey] = Snapshot.withoutReadObservation { Position(scroll.mode, scroll.index, scroll.offset) }
        current = null
    }
}

/**
 * Что панели нужно от общего состояния. Отдельно от [WorkspaceUi], чтобы прогресс операций,
 * диалоги и буфер обмена не перерисовывали списки файлов десять раз в секунду.
 */
@Immutable
data class PaneLook(val mode: ViewMode, val thumbnails: Boolean, val folderCounts: Boolean, val roots: Map<String, String>)

fun WorkspaceUi.paneLook() = PaneLook(prefs.mode, prefs.thumbnails, settings.folderCounts, roots)

@Composable
fun PaneView(
    pane: PaneUi,
    look: PaneLook,
    active: Boolean,
    showHeader: Boolean,
    onAction: (WsAction) -> Unit,
    memory: ScrollMemory,
    modifier: Modifier = Modifier,
    bottomPadding: Int = 4,
) {
    val location = pane.location
    val cb = remember(pane.id, location, onAction) {
        val writable = location is Location.Folder || location is Location.Search || location == Location.Recent || location is Location.Category
        ItemCallbacks(
            onTap = { onAction(WsAction.Tap(pane.id, it)) },
            onDoubleTap = { onAction(WsAction.DoubleTap(pane.id, it)) },
            onLongPress = { onAction(WsAction.LongPress(pane.id, it)) },
            onSecondary = { onAction(WsAction.SecondaryClick(pane.id, it)) },
            onSwipeCopy = if (writable) { item -> onAction(WsAction.Copy(listOf(item.path))) } else null,
            onSwipeDelete = if (writable) { item -> onAction(WsAction.Trash(listOf(item.path))) } else null,
        )
    }
    val shape = RoundedCornerShape(Radius.l)
    Column(modifier.then(if (showHeader) Modifier.accentBorder(shape, active) else Modifier)) {
        if (showHeader) PaneHeader(pane, look.roots, active) { onAction(WsAction.FocusPane(pane.id)) }
        val noMatches = pane.error == null && pane.items?.isEmpty() == true && !pane.filter.isNullOrBlank() && pane.total > pane.hidden
        val reset = if (noMatches) remember(pane.id) { FocusRequester() } else null
        if (pane.filter != null) FilterField(pane, active, reset, onAction)
        if (pane.loading && pane.items != null) {
            ThinProgress(null, Modifier.fillMaxWidth().padding(horizontal = Spacing.l).height(2.dp))
        } else {
            Spacer(Modifier.height(2.dp))
        }
        Box(Modifier.weight(1f)) {
            val items = pane.items
            when {
                pane.error != null -> ErrorBox(pane.error, pane.location, onAction)
                items == null -> Skeleton(look.mode)
                reset != null -> CenterMessage(
                    "Нет совпадений",
                    if (pane.truncated) "Фильтр применён к первым ${pane.total} результатам" else "Измените фильтр по имени или сбросьте его",
                    GlassIcons.Filter,
                ) {
                    Box(Modifier.focusRequester(reset)) {
                        DialogButton("Сбросить фильтр", { onAction(WsAction.SetFilter(null, pane.id)) }, accent = true)
                    }
                }
                items.isEmpty() -> EmptyBox(pane)
                else -> Items(pane, items, look.mode, look.thumbnails, look.folderCounts, cb, memory, bottomPadding, active)
            }
        }
        if (showHeader) StatusLine(pane)
    }
}

@Composable
private fun Items(
    pane: PaneUi,
    items: List<FileItem>,
    mode: ViewMode,
    thumbnails: Boolean,
    folderCounts: Boolean,
    cb: ItemCallbacks,
    memory: ScrollMemory,
    bottomPadding: Int,
    active: Boolean,
) {
    val key = pane.location.key
    // Момент появления: по нему элементы въезжают каскадом сразу после входа в место.
    val appear = remember(pane.id, pane.appear) { Appear(pane.appear) }
    AppearWindow(appear)
    // Смена вида — мягкий наплыв: новое проявляется с лёгким приближением.
    val scroll = remember(memory, key, mode) { memory.forView(key, mode) }
    DisposableEffect(scroll) { onDispose { memory.release(scroll) } }
    AnimatedContent(
        scroll,
        contentKey = { it.mode },
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
        transitionSpec = { (fadeIn(tween(180, delayMillis = 45)) + scaleIn(tween(240), initialScale = 0.975f)) togetherWith fadeOut(tween(105)) },
        label = "mode",
    ) { shown ->
        when (shown) {
            is PaneScroll.Tiles -> BoxWithConstraints(Modifier.fillMaxSize()) {
                val columns = gridColumns(maxWidth)
                val state = shown.state
                val entry = entryFocus(pane.location, shown, active && shown === scroll && pane.filter == null)
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = state,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = Spacing.m, end = Spacing.m, top = Spacing.xs, bottom = bottomPadding.dp),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    itemsIndexed(items, key = { _, it -> it.path }) { index, item ->
                        val wave = index / columns + index % columns
                        FileTile(item, item.path in pane.selected, pane.selectionMode, thumbnails, cb, Modifier.animateItem(fadeInSpec = null).then(entry(index)), folderCounts, appear, wave)
                    }
                }
            }
            is PaneScroll.Rows -> {
                val state = shown.state
                val entry = entryFocus(pane.location, shown, active && shown === scroll && pane.filter == null)
                LazyColumn(
                    state = state,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs)
                        .wrapContentHeight(Alignment.Top)
                        .glass(RoundedCornerShape(Radius.xl), fill = 0.072f, scrim = 0.28f),
                    contentPadding = PaddingValues(top = Spacing.xs, bottom = bottomPadding.dp),
                ) {
                    itemsIndexed(items, key = { _, it -> it.path }) { index, item ->
                        val selected = item.path in pane.selected
                        if (shown.mode == ViewMode.LIST) {
                            FileRow(item, pane.location, selected, pane.selectionMode, thumbnails, folderCounts, cb, Modifier.animateItem(fadeInSpec = null).then(entry(index)), appear, index)
                        } else {
                            CompactRow(item, pane.location, selected, pane.selectionMode, thumbnails, folderCounts, cb, Modifier.animateItem(fadeInSpec = null).then(entry(index)), appear, index)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Пульт ТВ: после входа в место фокус встаёт на первый видимый элемент — иначе он теряется
 * вместе с открытой папкой, и до списка приходится «шагать» от кнопок сверху.
 * Поиск не трогаем: его ключ меняется с каждой буквой, а фокус нужен полю ввода.
 */
@Composable
private fun entryFocus(location: Location, scroll: PaneScroll, active: Boolean): (Int) -> Modifier {
    if (!LocalRemoteNav.current || location is Location.Search || !active) return { Modifier }
    val mode = scroll.mode
    val requester = remember(location.key, mode) { FocusRequester() }
    var target by remember(location.key, mode) { mutableIntStateOf(-1) }
    // При смене вида список элементов новый — фокус опять на первый видимый, иначе с пульта он теряется.
    LaunchedEffect(location.key, mode) {
        target = scroll.index
        // Два кадра: перекомпоновка вешает focusRequester на элемент, затем он уже на экране.
        repeat(2) { withFrameNanos { } }
        runCatching { requester.requestFocus() }
    }
    return { index -> if (index == target) Modifier.focusRequester(requester) else Modifier }
}

/** Сетка и её скелет всегда используют одно и то же число колонок. */
@Composable
private fun gridColumns(width: androidx.compose.ui.unit.Dp): Int {
    val fontScale = LocalDensity.current.fontScale.coerceIn(1f, 1.75f)
    val min = 100.dp * fontScale
    return ((width - Spacing.m * 2 + Spacing.s) / (min + Spacing.s)).toInt().coerceAtLeast(1)
}

@Composable
private fun Skeleton(mode: ViewMode) {
    val block = GlassColors.Tint.copy(alpha = 0.095f)
    if (mode == ViewMode.GRID) {
        BoxWithConstraints(Modifier.fillMaxSize().shimmer()) {
            val count = gridColumns(maxWidth)
            LazyVerticalGrid(
                GridCells.Fixed(count), contentPadding = PaddingValues(horizontal = Spacing.m, vertical = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                items(count * 4) {
                    Column(
                        Modifier.fillMaxWidth().glass(RoundedCornerShape(Radius.l), fill = 0.07f).padding(Spacing.s),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1.18f).clip(RoundedCornerShape(Radius.m)).background(block))
                        Spacer(Modifier.height(Spacing.m))
                        Box(Modifier.fillMaxWidth(0.72f).height(12.dp).clip(CircleShape).background(block))
                        Spacer(Modifier.height(Spacing.s))
                        Box(Modifier.fillMaxWidth(0.45f).height(9.dp).clip(CircleShape).background(block))
                        Spacer(Modifier.height(Spacing.m))
                    }
                }
            }
        }
    } else {
        val compact = mode == ViewMode.COMPACT
        LazyColumn(
            Modifier.fillMaxSize().padding(horizontal = Spacing.m, vertical = Spacing.xs)
                .glass(RoundedCornerShape(Radius.xl), fill = 0.072f, scrim = 0.28f).shimmer(),
        ) {
            items(24) { i ->
                Row(
                    Modifier.fillMaxWidth().height(if (compact) 44.dp else 68.dp).padding(horizontal = Spacing.l),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(if (compact) 28.dp else 42.dp).clip(RoundedCornerShape(Radius.s)).background(block))
                    Column(Modifier.padding(start = Spacing.m)) {
                        Box(Modifier.fillMaxWidth(0.55f - (i % 3) * 0.08f).height(12.dp).clip(CircleShape).background(block))
                        if (!compact) {
                            Spacer(Modifier.height(Spacing.s))
                            Box(Modifier.fillMaxWidth(0.3f).height(9.dp).clip(CircleShape).background(block))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PaneHeader(pane: PaneUi, roots: Map<String, String>, active: Boolean, onFocus: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .itemGestures(false, onFocus, onFocus, onFocus, onFocus)
            .heightIn(min = 40.dp).padding(horizontal = Spacing.m, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val icon = when (val loc = pane.location) {
            is Location.Folder -> GlassIcons.Folder
            is Location.Archive -> GlassIcons.Archive
            is Location.Category -> categoryIcon(loc.category) ?: GlassIcons.File
            Location.Recent -> GlassIcons.Clock
            Location.Trash -> GlassIcons.Trash
            is Location.Search -> GlassIcons.Search
        }
        Icon(icon, null, Modifier.size(16.dp), tint = if (active) GlassColors.Aqua else GlassColors.TextLow)
        Text(
            pane.location.title(roots),
            Modifier.padding(start = Spacing.s).weight(1f),
            fontSize = 13.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            color = if (active) GlassColors.TextHigh else GlassColors.TextMid,
            maxLines = 1,
        )
    }
}

@Composable
private fun FilterField(pane: PaneUi, active: Boolean, reset: FocusRequester?, onAction: (WsAction) -> Unit) {
    val focus = remember { FocusRequester() }
    if (active) LaunchedEffect(pane.id, pane.location.key) { focus.requestFocus() }
    val remote = LocalRemoteNav.current
    GlassTextField(
        value = pane.filter.orEmpty(),
        onValueChange = { onAction(WsAction.SetFilter(it, pane.id)) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs)
            .focusRequester(focus)
            .onFocusChanged { if (it.isFocused && !active) onAction(WsAction.FocusPane(pane.id)) }
            .onPreviewKeyEvent { event ->
                if (!remote || reset == null || event.key != Key.DirectionDown) return@onPreviewKeyEvent false
                if (event.type == KeyEventType.KeyDown) reset.requestFocus()
                true
            },
        placeholder = "Фильтр по имени",
        leading = { Icon(GlassIcons.Filter, null, Modifier.size(18.dp), tint = GlassColors.TextMid) },
        trailing = { GlassIconButton(GlassIcons.Close, "Закрыть фильтр", { onAction(WsAction.SetFilter(null, pane.id)) }) },
    )
}

@Composable
private fun StatusLine(pane: PaneUi) {
    val items = pane.items ?: return
    val selected = pane.selectedItems
    val text = if (selected.isNotEmpty()) {
        val files = selected.filter { !it.isDirectory }
        "выбрано ${selected.size} из ${items.size}" + if (files.isNotEmpty()) " · ${formatBytes(files.sumOf { it.sizeBytes })}" else ""
    } else pane.summary() ?: return
    Text(
        text,
        Modifier.fillMaxWidth().padding(horizontal = Spacing.l, vertical = 3.dp),
        fontSize = 11.sp,
        color = GlassColors.TextLow,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun EmptyBox(pane: PaneUi) {
    val icon = when (val loc = pane.location) {
        is Location.Search -> GlassIcons.Search
        Location.Trash -> GlassIcons.Trash
        Location.Recent -> GlassIcons.Clock
        is Location.Category -> categoryIcon(loc.category) ?: GlassIcons.File
        else -> null
    }
    val (title, hint) = when (val loc = pane.location) {
        is Location.Search -> "Ничего не найдено" to "Измените запрос или расширьте область поиска"
        Location.Trash -> "Корзина пуста" to "Здесь можно восстановить удалённые файлы"
        Location.Recent -> "Недавних файлов нет" to null
        is Location.Category -> "Нет файлов: ${loc.category.label.lowercase()}" to null
        else -> when {
            pane.hidden > 0 -> "Здесь только скрытые объекты" to "Откройте меню и выберите «Показывать скрытые»"
            loc is Location.Archive -> "В архиве нет объектов" to null
            else -> "Папка пуста" to "Создайте папку или файл кнопкой «+»"
        }
    }
    CenterMessage(title, hint, icon)
}

@Composable
private fun ErrorBox(error: PaneError, location: Location, onAction: (WsAction) -> Unit) {
    // Пульт ТВ: списка нет — фокус сразу на первом действии, иначе с пульта не видно, где ты.
    val actions = remember { FocusRequester() }
    if (LocalRemoteNav.current) {
        LaunchedEffect(location.key, error) {
            repeat(2) { withFrameNanos { } }
            runCatching { actions.requestFocus() }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.l).fadeSlideIn(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(if (error.kind == ErrorKind.PASSWORD) GlassIcons.Lock else GlassIcons.Warning, null, Modifier.size(40.dp), tint = GlassColors.Amber)
        Spacer(Modifier.height(Spacing.m))
        Text(error.message, textAlign = TextAlign.Center, color = GlassColors.TextHigh)
        Spacer(Modifier.height(Spacing.m))
        Row(Modifier.focusRequester(actions), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            when (error.kind) {
                ErrorKind.NEEDS_SHIZUKU -> TextButton({ onAction(WsAction.RequestShizuku) }, Modifier.focusRing(RoundedCornerShape(50))) { Text("Разрешить Shizuku", color = GlassColors.Aqua) }
                ErrorKind.PASSWORD -> (location as? Location.Archive)?.let { loc ->
                    TextButton({ onAction(WsAction.ShowDialog(WsDialog.ArchivePassword(loc.archivePath, wrong = false))) }, Modifier.focusRing(RoundedCornerShape(50))) {
                        Text("Ввести пароль", color = GlassColors.Aqua)
                    }
                }
                ErrorKind.GENERIC -> Unit
            }
            TextButton({ onAction(WsAction.Refresh) }, Modifier.focusRing(RoundedCornerShape(50))) { Text("Повторить") }
        }
    }
}

/**
 * Пустое место: иллюстрация парит, вокруг мерцают искорки, под ней мягко дышит свечение.
 * [icon] — значок места (поиск, корзина…); без него — пустая папка.
 */
@Composable
private fun CenterMessage(title: String, hint: String? = null, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val scale = LocalDensity.current.fontScale
        val compact = maxHeight < (if (action == null) 248.dp else 320.dp) * scale
        val tight = maxHeight < (if (action == null) 120.dp else 195.dp) * scale
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.l, vertical = if (compact) Spacing.s else Spacing.l)
                .fadeSlideIn(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (!tight) {
                when {
                    !compact -> MessageArt(icon)
                    icon == null -> FolderArt(54.dp, papers = false)
                    else -> Box(Modifier.size(48.dp).glass(CircleShape, fill = 0.12f), contentAlignment = Alignment.Center) {
                        Icon(icon, null, Modifier.size(26.dp), tint = GlassColors.Aqua)
                    }
                }
                Spacer(Modifier.height(Spacing.s))
            }
            Text(title, color = GlassColors.TextHigh, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, textAlign = TextAlign.Center)
            if (hint != null && (!tight || action == null)) {
                Spacer(Modifier.height(Spacing.xs))
                Text(hint, color = GlassColors.TextMid, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
            if (action != null) {
                Spacer(Modifier.height(if (compact) Spacing.s else Spacing.m))
                action()
            }
        }
    }
}

@Composable
private fun MessageArt(icon: ImageVector?) {
    Box(Modifier.size(156.dp), contentAlignment = Alignment.Center) {
        val glow = if (icon == null) GlassColors.palette.folderBottom else GlassColors.Aqua
        Box(Modifier.size(150.dp).pulse(intensity = 0.06f, durationMs = 3800).clip(CircleShape).background(Brush.radialGradient(listOf(glow.copy(alpha = 0.30f), glow.copy(alpha = 0.08f), Color.Transparent))))
        Box(Modifier.floating(), contentAlignment = Alignment.Center) {
            if (icon == null) {
                FolderArt(100.dp, papers = false)
            } else {
                Box(Modifier.size(84.dp).glass(CircleShape, fill = 0.12f), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(42.dp), tint = GlassColors.Aqua)
                }
            }
        }
        Icon(GlassIcons.Sparkles, null, Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 10.dp).size(24.dp).twinkle(0), tint = GlassColors.Amber)
        Icon(GlassIcons.Sparkles, null, Modifier.align(Alignment.BottomStart).padding(bottom = 24.dp, start = 10.dp).size(18.dp).twinkle(650), tint = GlassColors.Aqua)
        Icon(GlassIcons.Sparkles, null, Modifier.align(Alignment.TopStart).padding(top = 30.dp, start = 6.dp).size(13.dp).twinkle(1250), tint = GlassColors.Violet)
    }
}

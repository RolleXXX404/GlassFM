package app.glassfm.feature.browser

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.designsystem.ActionButton
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassMenu
import app.glassfm.core.designsystem.GlassMenuItem
import app.glassfm.core.designsystem.GlassMotion
import app.glassfm.core.designsystem.MenuDivider
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.SheetAction
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ToolbarDivider
import app.glassfm.core.designsystem.accentGlass
import app.glassfm.core.designsystem.fadeSlideIn
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.icon
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OpSnapshot
import app.glassfm.core.fs.foregroundOperation
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.Location
import app.glassfm.core.model.Paths
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.countLabel
import app.glassfm.core.model.folderPath
import app.glassfm.core.model.formatBytes

private val Shape = RoundedCornerShape(Radius.xl)

@Composable
private fun Modifier.floatingBar() = this
    .fadeSlideIn()
    .fillMaxWidth()
    .padding(horizontal = Spacing.m, vertical = Spacing.xs)
    .glass(Shape, fill = 0.12f, scrim = 0.36f, glow = true)
    .padding(horizontal = Spacing.xs, vertical = Spacing.xs)

/** Быстрые действия для текущего места. Нажатие на заполненность открывает анализ этого тома. */
@Composable
internal fun WorkspaceTools(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val pane = ui.activePane
    val path = pane.location.folderPath
    val space = pane.space
    val canCreate = pane.location is Location.Folder && pane.error == null
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).glass(CircleShape, fill = 0.12f, scrim = 0.30f, glow = true)
                .padding(horizontal = Spacing.s, vertical = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (path != null && !Paths.isRemote(path) && space != null && space.second > 0) {
                val root = ui.places.volumes.map { it.path }.filter { it == path || path.startsWith("$it/") }.maxByOrNull { it.length }
                val used = (1f - space.first.toFloat() / space.second).coerceIn(0f, 1f)
                StorageButton(used, space.first, space.second, Modifier.weight(1f)) { onAction(WsAction.Analyze(root ?: path)) }
            } else {
                GlassIconButton(GlassIcons.Tab, "Новая вкладка", { onAction(WsAction.NewTab()) })
                GlassIconButton(GlassIcons.Split, if (ui.split) "Закрыть вторую панель" else "Разделить окно", { onAction(WsAction.ToggleSplit) }, active = ui.split)
                Spacer(Modifier.weight(1f))
            }
            ToolbarDivider()
            GlassIconButton(GlassIcons.Sort, "Сортировка и вид", { onAction(WsAction.ShowDialog(WsDialog.ViewOptions)) })
            val mode = ui.prefs.mode
            val next = when (mode) {
                ViewMode.LIST -> ViewMode.GRID
                ViewMode.GRID -> ViewMode.COMPACT
                ViewMode.COMPACT -> ViewMode.LIST
            }
            GlassIconButton(next.icon, "Переключить вид на «${next.label}»", { onAction(WsAction.SetViewMode(next)) })
        }
        if (canCreate) NewButton(onAction)
    }
}

@Composable
private fun StorageButton(used: Float, free: Long, total: Long, modifier: Modifier, onClick: () -> Unit) {
    val amount = formatBytes(free)
    val detail = "свободно из ${formatBytes(total)}"
    BoxWithConstraints(
        modifier.heightIn(min = 48.dp).focusRing(CircleShape).clip(CircleShape)
            .semantics { contentDescription = "$amount $detail" }
            .clickable(role = Role.Button, onClickLabel = "Анализ хранилища", onClick = onClick)
            .padding(horizontal = Spacing.s),
        contentAlignment = Alignment.CenterStart,
    ) {
        val scale = LocalDensity.current.fontScale
        val showRing = maxWidth >= 120.dp * scale
        val details = maxWidth >= 164.dp * scale
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically) {
            if (showRing) {
                Box(Modifier.size(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(
                        progress = { used }, modifier = Modifier.matchParentSize(),
                        color = if (used > 0.9f) GlassColors.Amber else GlassColors.Aqua,
                        trackColor = GlassColors.Line, strokeWidth = 3.dp,
                    )
                    Icon(GlassIcons.Drive, null, Modifier.size(17.dp), tint = GlassColors.TextHigh)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(amount, fontSize = if (showRing) 15.sp else 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (details) detail else "свободно", fontSize = 11.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** Для коротких подписей на панели диктор произносит действие полностью. */
private fun WsAction.spokenLabel(short: String) = when (this) {
    is WsAction.AskRename -> "Переименовать"
    is WsAction.Delete -> "Удалить навсегда"
    else -> short
}

/** Действия с выделенным — набор зависит от места. */
@Composable
fun SelectionActions(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val pane = ui.activePane
    val selected = pane.selectedItems
    if (selected.isEmpty()) return
    val location = pane.location
    BoxWithConstraints(Modifier.floatingBar()) {
        val labelWidth = when (location) {
            Location.Trash -> 265.dp
            is Location.Archive -> if (ui.split) 300.dp else 248.dp
            else -> 336.dp
        }
        val labels = maxWidth >= labelWidth * LocalDensity.current.fontScale
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            @Composable
            fun action(
                icon: androidx.compose.ui.graphics.vector.ImageVector,
                label: String,
                action: WsAction,
                tint: androidx.compose.ui.graphics.Color = GlassColors.TextHigh,
                weight: Float = 1f,
            ) {
                if (labels) ActionButton(icon, label, { onAction(action) }, Modifier.weight(weight), tint, description = action.spokenLabel(label))
                else GlassIconButton(icon, action.spokenLabel(label), { onAction(action) }, Modifier.weight(1f), tint = tint)
            }
            when (location) {
                Location.Trash -> {
                    action(GlassIcons.Restore, "Восстановить", WsAction.Restore(), GlassColors.Aqua, 1.3f)
                    action(GlassIcons.Trash, "Удалить", WsAction.Delete(), GlassColors.Danger)
                    action(GlassIcons.Info, "Свойства", WsAction.ShowProperties())
                }
                is Location.Archive -> {
                    action(GlassIcons.Extract, "Извлечь", WsAction.AskExtract(location.archivePath), GlassColors.Aqua)
                    action(GlassIcons.Copy, "Копировать", WsAction.Copy(), weight = 1.2f)
                    if (ui.split) action(GlassIcons.ToPane, "В панель", WsAction.ToOtherPane(move = false))
                    action(GlassIcons.Info, "Свойства", WsAction.ShowProperties())
                }
                else -> {
                    action(GlassIcons.Copy, "Копировать", WsAction.Copy(), weight = 1.2f)
                    action(GlassIcons.Cut, "Вырезать", WsAction.Cut())
                    action(GlassIcons.Trash, "Удалить", WsAction.Trash(), GlassColors.Danger)
                    action(GlassIcons.Edit, if (selected.size == 1) "Имя" else "Имена", WsAction.AskRename(), weight = 0.85f)
                    action(GlassIcons.More, "Ещё", WsAction.ShowDialog(WsDialog.ItemMenu(selected)), weight = 0.8f)
                }
            }
        }
    }
}

/** Вставка из буфера: показывается, пока в буфере что-то есть и ничего не выделено. */
@Composable
fun ClipboardBar(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val clip = ui.clipboard ?: return
    if (ui.activePane.selected.isNotEmpty()) return
    val writable = ui.activePane.location is Location.Folder
    Row(Modifier.floatingBar(), verticalAlignment = Alignment.CenterVertically) {
        GlassIconButton(GlassIcons.Close, "Отменить вставку", { onAction(WsAction.ClearClipboard) })
        Column(Modifier.weight(1f).padding(end = Spacing.xs)) {
            val action = when {
                clip.archive != null -> "Извлечь"
                clip.cut -> "Переместить"
                else -> "Копировать"
            }
            Text("$action · ${clip.paths.size}", fontWeight = FontWeight.Medium, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (writable) "В «${ui.activePane.location.title(ui.roots)}»" else "Выберите папку",
                fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        DialogButton("Вставить", { onAction(WsAction.Paste) }, enabled = writable, accent = true)
    }
}

/** Плашка идущих операций; касание — подробности, отмена, ошибки. */
@Composable
fun OperationsPill(ops: List<OpSnapshot>, onAction: (WsAction) -> Unit, modifier: Modifier = Modifier, interrupted: Int = 0) {
    val first = ops.foregroundOperation()
    val failed = if (first != null) 0 else ops.count {
        it.progress.phase == OpPhase.FAILED || it.progress.phase == OpPhase.DONE && !it.summary?.errors.isNullOrEmpty()
    }
    if (first == null && failed == 0 && interrupted == 0) return
    Row(
        modifier
            .padding(Spacing.xs).heightIn(min = 44.dp)
            .glass(RoundedCornerShape(50), fill = 0.14f, scrim = 0.45f)
            .focusRing(RoundedCornerShape(50))
            .clickable(role = Role.Button) { onAction(WsAction.ShowDialog(WsDialog.Operations)) }
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (first != null) {
            val active = ops.count { !it.progress.isFinished }
            val f = first.progress.fraction
            val paused = first.progress.paused
            if (f != null) {
                CircularProgressIndicator(progress = { f }, modifier = Modifier.size(18.dp), color = if (paused) GlassColors.Violet else GlassColors.Aqua, strokeWidth = 2.5.dp, trackColor = GlassColors.Line)
            } else {
                CircularProgressIndicator(Modifier.size(18.dp), color = GlassColors.Aqua, strokeWidth = 2.5.dp)
            }
            Spacer(Modifier.width(Spacing.s))
            val waiting = first.progress.phase == OpPhase.WAITING
            Text(
                buildString {
                    append(first.kind.verb)
                    when {
                        waiting -> append(" · нужен ответ")
                        paused -> append(" · пауза")
                        first.progress.phase == OpPhase.QUEUED -> append(" · в очереди")
                        f == 1f -> append(" · завершение")
                        f != null -> append(" · ${(f * 100).toInt()}%")
                    }
                    if (active > 1) append(" (+${active - 1})")
                },
                fontSize = 13.sp,
                color = if (waiting) GlassColors.Amber else GlassColors.TextHigh,
            )
        } else if (interrupted > 0) {
            Icon(GlassIcons.Restore, null, Modifier.size(18.dp), tint = GlassColors.Amber)
            Spacer(Modifier.width(Spacing.s))
            val label = if (failed > 0) "Прервано · $interrupted   Ошибок · $failed" else "Незавершённые операции · $interrupted"
            Text(label, fontSize = 13.sp, color = GlassColors.TextHigh, maxLines = 2, overflow = TextOverflow.Ellipsis)
        } else {
            Icon(GlassIcons.Warning, null, Modifier.size(18.dp), tint = GlassColors.Amber)
            Spacer(Modifier.width(Spacing.s))
            Text("Ошибки операций: $failed", fontSize = 13.sp, color = GlassColors.Amber)
        }
    }
}

/** «+» — создать папку или файл (как кнопка «Создать» в Проводнике). */
@Composable
fun NewButton(onAction: (WsAction) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val angle = animateFloatAsState(if (open) 45f else 0f, GlassMotion.spring(), label = "create")
    Box(modifier) {
        Box(
            Modifier
                .size(56.dp)
                .accentGlass(CircleShape)
                .focusRing(CircleShape, GlassColors.OnAccent)
                .clickable(role = Role.Button) { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(GlassIcons.Plus, "Создать", Modifier.size(28.dp).graphicsLayer { rotationZ = angle.value }, tint = GlassColors.OnAccent)
        }
        GlassMenu(open, { open = false }) {
            GlassMenuItem("Новая папка", { open = false; onAction(WsAction.AskNew(folder = true)) }, GlassIcons.FolderPlus)
            GlassMenuItem("Новый файл", { open = false; onAction(WsAction.AskNew(folder = false)) }, GlassIcons.FilePlus)
        }
    }
}

/** Баннер режима «выбрать файл для другого приложения». */
@Composable
fun PickBanner(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val pick = ui.pick ?: return
    val count = ui.activePane.selectionTotals.files
    Row(Modifier.floatingBar(), verticalAlignment = Alignment.CenterVertically) {
        GlassIconButton(GlassIcons.Close, "Отменить выбор", { onAction(WsAction.CancelPick) })
        Text(
            if (pick.multiple) "Выберите файлы" else "Выберите файл",
            Modifier.weight(1f),
            fontSize = 14.sp,
        )
        if (pick.multiple) DialogButton("Выбрать ($count)", { onAction(WsAction.Pick()) }, enabled = count > 0, accent = true)
    }
}

/** Баннер «сохранить присланные файлы в эту папку». */
@Composable
fun IncomingBanner(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val incoming = ui.incoming ?: return
    val here = ui.activePane.location
    Row(Modifier.floatingBar(), verticalAlignment = Alignment.CenterVertically) {
        GlassIconButton(GlassIcons.Close, "Отменить сохранение", { onAction(WsAction.CancelIncoming) })
        Column(Modifier.weight(1f)) {
            Text(countLabel(incoming.count.toLong(), "файл", "файла", "файлов"), fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            Text(
                if (here is Location.Folder) "в «${here.title(ui.roots)}»" else "откройте папку",
                fontSize = 11.sp,
                color = GlassColors.TextMid,
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        DialogButton("Сохранить", { onAction(WsAction.SaveIncoming) }, enabled = here is Location.Folder, accent = true)
    }
}

/** Пункты меню «Ещё» для выделенного — всё, что умеет Dolphin в контекстном меню. */
@Composable
fun ItemMenuContent(ui: WorkspaceUi, items: List<app.glassfm.core.model.FileItem>, onAction: (WsAction) -> Unit, close: () -> Unit) {
    val loc = ui.activePane.location
    val inTrash = loc == Location.Trash
    val inArchive = loc is Location.Archive
    // В корзине и в архиве (он только для чтения) объекты не меняются — только восстановить или извлечь.
    val writable = !inTrash && !inArchive
    val single = items.singleOrNull()
    val paths = items.map { it.path }
    fun act(a: WsAction) {
        close()
        onAction(a)
    }
    if (writable) {
        val shape = RoundedCornerShape(Radius.l)
        BoxWithConstraints(Modifier.fillMaxWidth().background(GlassColors.Tint.copy(alpha = 0.05f), shape).padding(Spacing.xs)) {
            val labels = maxWidth >= 306.dp * LocalDensity.current.fontScale
            Row(Modifier.fillMaxWidth()) {
                @Composable
                fun action(icon: ImageVector, title: String, action: WsAction, danger: Boolean = false) {
                    val ink = if (danger) GlassColors.Danger else GlassColors.TextHigh
                    if (labels) ActionButton(icon, title, { act(action) }, Modifier.weight(if (action is WsAction.Copy) 1.18f else 1f), ink, description = action.spokenLabel(title))
                    else GlassIconButton(icon, action.spokenLabel(title), { act(action) }, Modifier.weight(1f), tint = ink)
                }
                action(GlassIcons.Copy, "Копировать", WsAction.Copy(paths))
                action(GlassIcons.Cut, "Вырезать", WsAction.Cut(paths))
                action(GlassIcons.Edit, if (single == null) "Имена" else "Имя", WsAction.AskRename(paths))
                action(GlassIcons.Trash, "Удалить", WsAction.Trash(paths), danger = true)
            }
        }
        Spacer(Modifier.height(Spacing.s))
    }
    if (inTrash) SheetAction("Восстановить", { act(WsAction.Restore(paths)) }, GlassIcons.Restore)
    if (!inTrash && items.any { !it.isDirectory && app.glassfm.core.model.FileTypes.viewKind(it.name) != null }) {
        SheetAction("Просмотр", { act(WsAction.QuickLook(paths)) }, GlassIcons.Eye, hint = "Пробел")
    }
    if (single != null && !single.isDirectory) {
        SheetAction("Открыть с помощью…", { act(WsAction.ShowDialog(WsDialog.OpenAs(single))) }, GlassIcons.OpenWith)
        if (writable && (app.glassfm.core.model.FileTypes.isText(single.name) || single.sizeKnown && single.sizeBytes in 0L until 2_000_000L && single.category == app.glassfm.core.model.FileCategory.OTHER)) {
            SheetAction("Редактировать как текст", { act(WsAction.Edit(single.path)) }, GlassIcons.Code)
        }
    }
    if (loc is Location.Search || loc == Location.Recent || loc is Location.Category || loc is Location.Review) {
        single?.let { SheetAction("Показать в папке", { act(WsAction.ShowInFolder(it.path)) }, GlassIcons.Locate) }
    }
    if (items.any { !it.isDirectory }) SheetAction("Поделиться", { act(WsAction.Share(paths)) }, GlassIcons.Share)
    if (ui.canUseFileFavorites && writable && items.isNotEmpty() && items.all { it.canMarkFavorite }) {
        val marked = paths.all { it in ui.settings.favoriteFiles }
        SheetAction(
            if (marked) "Убрать из избранного" else "В избранное",
            { act(WsAction.MarkFiles(paths, !marked)) }, GlassIcons.Star,
        )
    }
    if (inArchive) {
        SheetAction("Извлечь…", { act(WsAction.AskExtract()) }, GlassIcons.Extract)
        if (ui.split) SheetAction("Извлечь в другую панель", { act(WsAction.ToOtherPane(move = false)) }, GlassIcons.ToPane, hint = "F5")
    }
    if (ui.split && writable) {
        SheetAction("Копировать в другую панель", { act(WsAction.ToOtherPane(move = false)) }, GlassIcons.ToPane, hint = "F5")
        SheetAction("Переместить в другую панель", { act(WsAction.ToOtherPane(move = true)) }, GlassIcons.ToPane, hint = "F6")
    }
    if (writable) {
        SheetAction("Дублировать", { act(WsAction.Duplicate(paths)) }, GlassIcons.Copy, hint = "Ctrl+D")
        SheetAction("Сжать…", { act(WsAction.AskCompress(paths)) }, GlassIcons.Archive)
    }
    if (single != null && !inTrash && !inArchive && ArchiveFormat.detect(single.name) != null) {
        SheetAction("Распаковать…", { act(WsAction.AskExtract(single.path)) }, GlassIcons.Extract)
        if (single.extension in setOf("apk", "apks", "xapk", "apkm", "jar")) {
            SheetAction("Открыть как архив", { act(WsAction.Open(Location.Archive(single.path, ""))) }, GlassIcons.Folder)
        }
    }
    if (single != null && single.isDirectory && !inTrash) {
        val inside = if (inArchive) ArchivePaths.split(single.path)?.let { (archive, inner) -> Location.Archive(archive, inner) } else Location.Folder(single.path)
        inside?.let { SheetAction("Открыть в новой вкладке", { act(WsAction.Open(it, newTab = true)) }, GlassIcons.Tab) }
        if (!inArchive) {
            val bookmarked = ui.settings.bookmarks.any { it.path == single.path }
            SheetAction(if (bookmarked) "Убрать из избранного" else "В избранное", { act(WsAction.ToggleBookmark(single.path)) }, GlassIcons.Star)
            SheetAction("Анализ места", { act(WsAction.Analyze(single.path)) }, GlassIcons.Chart)
            SheetAction("Ярлык на экран", { act(WsAction.PinShortcut(single.path)) }, GlassIcons.Pin)
        }
    }
    if (!inTrash) SheetAction("Копировать путь", { act(WsAction.CopyPath(paths)) }, GlassIcons.Link)
    SheetAction("Свойства", { act(WsAction.ShowProperties(paths)) }, GlassIcons.Info, hint = "Alt+Enter")
    if (!inArchive) {
        MenuDivider()
        SheetAction("Удалить безвозвратно", { act(WsAction.Delete(paths)) }, GlassIcons.Trash, danger = true, hint = "Shift+Del")
    }
}

/** Короткая сводка пути для заголовков диалогов. */
fun shortPath(path: String): String = Paths.name(path)

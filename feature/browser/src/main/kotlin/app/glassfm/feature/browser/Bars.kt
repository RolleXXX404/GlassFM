package app.glassfm.feature.browser

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.designsystem.ActionButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassMenu
import app.glassfm.core.designsystem.GlassMenuItem
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.fs.OpPhase
import app.glassfm.core.fs.OpSnapshot
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.Location
import app.glassfm.core.model.Paths
import app.glassfm.core.model.objectsLabel

private val Shape = RoundedCornerShape(Radius.xl)

private fun Modifier.floatingBar() = this
    .fillMaxWidth()
    .padding(horizontal = Spacing.m, vertical = Spacing.xs)
    .glass(Shape, fill = 0.14f, scrim = 0.6f)
    .padding(horizontal = Spacing.xs, vertical = 2.dp)

/** Действия с выделенным — набор зависит от места. */
@Composable
fun SelectionActions(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val pane = ui.activePane
    val selected = pane.selectedItems
    if (selected.isEmpty()) return
    val single = selected.singleOrNull()
    Row(Modifier.floatingBar(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        when (val loc = pane.location) {
            Location.Trash -> {
                ActionButton(GlassIcons.Restore, "Восстановить", { onAction(WsAction.Restore()) }, tint = GlassColors.Aqua)
                ActionButton(GlassIcons.Trash, "Удалить", { onAction(WsAction.Delete()) }, tint = GlassColors.Danger)
                ActionButton(GlassIcons.Info, "Свойства", { onAction(WsAction.ShowProperties()) })
            }
            is Location.Archive -> {
                ActionButton(GlassIcons.Extract, "Извлечь", { onAction(WsAction.AskExtract(loc.archivePath)) }, tint = GlassColors.Aqua)
                ActionButton(GlassIcons.Copy, "Копировать", { onAction(WsAction.Copy()) })
                if (ui.split) ActionButton(GlassIcons.ToPane, "В панель", { onAction(WsAction.ToOtherPane(move = false)) })
                ActionButton(GlassIcons.Info, "Свойства", { onAction(WsAction.ShowProperties()) })
            }
            else -> {
                ActionButton(GlassIcons.Copy, "Копировать", { onAction(WsAction.Copy()) })
                ActionButton(GlassIcons.Cut, "Вырезать", { onAction(WsAction.Cut()) })
                ActionButton(GlassIcons.Trash, "Удалить", { onAction(WsAction.Trash()) })
                if (single != null) {
                    ActionButton(GlassIcons.Edit, "Имя", { onAction(WsAction.AskRename()) })
                } else {
                    ActionButton(GlassIcons.Edit, "Имена", { onAction(WsAction.AskRename()) })
                }
                ActionButton(GlassIcons.More, "Ещё", { onAction(WsAction.ShowDialog(WsDialog.ItemMenu(selected))) })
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
    Row(Modifier.floatingBar().padding(start = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (clip.cut) GlassIcons.Cut else GlassIcons.Copy, null, Modifier.size(20.dp), tint = GlassColors.Aqua)
        Column(Modifier.weight(1f).padding(horizontal = Spacing.m)) {
            Text(
                (if (clip.archive != null) "Из архива: " else if (clip.cut) "Вырезано: " else "В буфере: ") + objectsLabel(clip.paths.size.toLong()),
                fontSize = 14.sp,
                maxLines = 1,
            )
            Text(
                if (writable) "Вставить в «${ui.activePane.location.title(ui.roots)}»" else "Откройте папку, куда вставить",
                fontSize = 11.sp,
                color = GlassColors.TextMid,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TextButton({ onAction(WsAction.ClearClipboard) }, Modifier.focusRing(RoundedCornerShape(50))) { Text("Отмена", color = GlassColors.TextMid) }
        TextButton({ onAction(WsAction.Paste) }, Modifier.focusRing(RoundedCornerShape(50)), enabled = writable) {
            Text("Вставить", color = if (writable) GlassColors.Aqua else GlassColors.TextLow, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Плашка идущих операций; касание — подробности, отмена, ошибки. */
@Composable
fun OperationsPill(ops: List<OpSnapshot>, onAction: (WsAction) -> Unit, modifier: Modifier = Modifier) {
    val active = ops.filter { !it.progress.isFinished }
    val failed = ops.filter { it.progress.phase == OpPhase.DONE && !it.summary?.errors.isNullOrEmpty() || it.progress.phase == OpPhase.FAILED }
    if (active.isEmpty() && failed.isEmpty()) return
    val first = active.firstOrNull()
    Row(
        modifier
            .padding(Spacing.xs)
            .glass(RoundedCornerShape(50), fill = 0.16f, scrim = 0.65f)
            .focusRing(RoundedCornerShape(50))
            .clickable { onAction(WsAction.ShowDialog(WsDialog.Operations)) }
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (first != null) {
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
                        else -> f?.let { append(" · ${(it * 100).toInt()}%") }
                    }
                    if (active.size > 1) append(" (+${active.size - 1})")
                },
                fontSize = 13.sp,
                color = if (waiting) GlassColors.Amber else GlassColors.TextHigh,
            )
        } else {
            Icon(GlassIcons.Warning, null, Modifier.size(18.dp), tint = GlassColors.Amber)
            Spacer(Modifier.width(Spacing.s))
            Text("Ошибки операций: ${failed.size}", fontSize = 13.sp, color = GlassColors.Amber)
        }
    }
}

/** «+» — создать папку или файл (как кнопка «Создать» в Проводнике). */
@Composable
fun NewButton(onAction: (WsAction) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        Box(
            Modifier
                .size(56.dp)
                .glass(RoundedCornerShape(Radius.l), fill = 0.18f, border = 0.4f, scrim = 0.5f)
                .focusRing(RoundedCornerShape(Radius.l))
                .clickable { open = true },
            contentAlignment = Alignment.Center,
        ) {
            Icon(GlassIcons.Plus, "Создать", Modifier.size(26.dp), tint = GlassColors.Aqua)
        }
        GlassMenu(open, { open = false }) {
            GlassMenuItem("Папку", { open = false; onAction(WsAction.AskNew(folder = true)) }, GlassIcons.FolderPlus)
            GlassMenuItem("Текстовый файл", { open = false; onAction(WsAction.AskNew(folder = false)) }, GlassIcons.FilePlus)
        }
    }
}

/** Баннер режима «выбрать файл для другого приложения». */
@Composable
fun PickBanner(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val pick = ui.pick ?: return
    val count = ui.activePane.selectedItems.count { !it.isDirectory }
    Row(Modifier.floatingBar().padding(start = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (pick.multiple) "Выберите файлы: долгое нажатие — отметить" else "Выберите файл",
            Modifier.weight(1f),
            fontSize = 14.sp,
        )
        TextButton({ onAction(WsAction.CancelPick) }, Modifier.focusRing(RoundedCornerShape(50))) { Text("Отмена", color = GlassColors.TextMid) }
        if (pick.multiple) {
            TextButton({ onAction(WsAction.Pick()) }, Modifier.focusRing(RoundedCornerShape(50)), enabled = count > 0) {
                Text("Выбрать ($count)", color = if (count > 0) GlassColors.Aqua else GlassColors.TextLow, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

/** Баннер «сохранить присланные файлы в эту папку». */
@Composable
fun IncomingBanner(ui: WorkspaceUi, onAction: (WsAction) -> Unit) {
    val incoming = ui.incoming ?: return
    val here = ui.activePane.location
    Row(Modifier.floatingBar().padding(start = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Сохранить: ${objectsLabel(incoming.names.size.toLong())}", fontSize = 14.sp, maxLines = 1)
            Text(
                if (here is Location.Folder) "в «${here.title(ui.roots)}»" else "откройте папку",
                fontSize = 11.sp,
                color = GlassColors.TextMid,
                maxLines = 1,
            )
        }
        TextButton({ onAction(WsAction.CancelIncoming) }, Modifier.focusRing(RoundedCornerShape(50))) { Text("Отмена", color = GlassColors.TextMid) }
        TextButton({ onAction(WsAction.SaveIncoming) }, Modifier.focusRing(RoundedCornerShape(50)), enabled = here is Location.Folder) {
            Text("Сохранить", color = GlassColors.Aqua, fontWeight = FontWeight.SemiBold)
        }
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
    if (inTrash) GlassMenuItem("Восстановить", { act(WsAction.Restore(paths)) }, GlassIcons.Restore)
    if (!inTrash && items.any { !it.isDirectory && app.glassfm.core.model.FileTypes.viewKind(it.name) != null }) {
        GlassMenuItem("Просмотр", { act(WsAction.QuickLook(paths)) }, GlassIcons.Eye, hint = "Пробел")
    }
    if (single != null && !single.isDirectory) {
        GlassMenuItem("Открыть с помощью…", { act(WsAction.ShowDialog(WsDialog.OpenAs(single))) }, GlassIcons.OpenWith)
        if (writable && (app.glassfm.core.model.FileTypes.isText(single.name) || single.sizeBytes < 2_000_000 && single.category == app.glassfm.core.model.FileCategory.OTHER)) {
            GlassMenuItem("Редактировать как текст", { act(WsAction.Edit(single.path)) }, GlassIcons.Code)
        }
    }
    if (loc is Location.Search || loc == Location.Recent || loc is Location.Category) {
        single?.let { GlassMenuItem("Показать в папке", { act(WsAction.ShowInFolder(it.path)) }, GlassIcons.Locate) }
    }
    if (items.any { !it.isDirectory }) GlassMenuItem("Поделиться", { act(WsAction.Share(paths)) }, GlassIcons.Share)
    if (inArchive) {
        GlassMenuItem("Извлечь…", { act(WsAction.AskExtract()) }, GlassIcons.Extract)
        if (ui.split) GlassMenuItem("Извлечь в другую панель", { act(WsAction.ToOtherPane(move = false)) }, GlassIcons.ToPane, hint = "F5")
    }
    if (ui.split && writable) {
        GlassMenuItem("Копировать в другую панель", { act(WsAction.ToOtherPane(move = false)) }, GlassIcons.ToPane, hint = "F5")
        GlassMenuItem("Переместить в другую панель", { act(WsAction.ToOtherPane(move = true)) }, GlassIcons.ToPane, hint = "F6")
    }
    if (writable) {
        GlassMenuItem("Дублировать", { act(WsAction.Duplicate(paths)) }, GlassIcons.Copy, hint = "Ctrl+D")
        GlassMenuItem("Сжать…", { act(WsAction.AskCompress(paths)) }, GlassIcons.Archive)
    }
    if (single != null && !inTrash && !inArchive && ArchiveFormat.detect(single.name) != null) {
        GlassMenuItem("Распаковать…", { act(WsAction.AskExtract(single.path)) }, GlassIcons.Extract)
        if (single.extension in setOf("apk", "apks", "xapk", "apkm", "jar")) {
            GlassMenuItem("Открыть как архив", { act(WsAction.Open(Location.Archive(single.path, ""))) }, GlassIcons.Folder)
        }
    }
    if (single != null && single.isDirectory && !inTrash) {
        val inside = if (inArchive) ArchivePaths.split(single.path)?.let { (archive, inner) -> Location.Archive(archive, inner) } else Location.Folder(single.path)
        inside?.let { GlassMenuItem("Открыть в новой вкладке", { act(WsAction.Open(it, newTab = true)) }, GlassIcons.Tab) }
        if (!inArchive) {
            val bookmarked = ui.settings.bookmarks.any { it.path == single.path }
            GlassMenuItem(if (bookmarked) "Убрать из избранного" else "В избранное", { act(WsAction.ToggleBookmark(single.path)) }, GlassIcons.Star)
            GlassMenuItem("Анализ места", { act(WsAction.Analyze(single.path)) }, GlassIcons.Chart)
            GlassMenuItem("Ярлык на экран", { act(WsAction.PinShortcut(single.path)) }, GlassIcons.Pin)
        }
    }
    if (!inTrash) GlassMenuItem("Копировать путь", { act(WsAction.CopyPath(paths)) }, GlassIcons.Link)
    if (!inArchive) GlassMenuItem("Удалить безвозвратно", { act(WsAction.Delete(paths)) }, GlassIcons.Trash, danger = true, hint = "Shift+Del")
    GlassMenuItem("Свойства", { act(WsAction.ShowProperties(paths)) }, GlassIcons.Info, hint = "Alt+Enter")
}

/** Короткая сводка пути для заголовков диалогов. */
fun shortPath(path: String): String = Paths.name(path)

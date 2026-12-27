package app.glassfm.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.ScreenHeading
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.loadingSpinner
import app.glassfm.core.model.AppSettings
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatDate
import app.glassfm.core.model.objectsLabel

@Composable
internal fun DuplicateScreen(
    state: WsDialog.Duplicates,
    settings: AppSettings,
    onAction: (WsAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val result = state.report
    val remote = LocalRemoteNav.current
    val focus = LocalFocusManager.current
    val dismiss = { onAction(WsAction.DismissDialog) }
    val refresh = { onAction(WsAction.FindDuplicates(state.root)) }
    val done = result != null || state.error != null
    Column(
        modifier.fillMaxSize().onKeyEvent { e ->
            if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
            if (e.key == Key.Escape) {
                dismiss()
                return@onKeyEvent true
            }
            if (!remote) return@onKeyEvent false
            when (e.key) {
                Key.DirectionDown -> focus.moveFocus(FocusDirection.Down)
                Key.DirectionUp -> focus.moveFocus(FocusDirection.Up)
                Key.DirectionLeft -> focus.moveFocus(FocusDirection.Left)
                Key.DirectionRight -> focus.moveFocus(FocusDirection.Right)
                else -> false
            }
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ScreenHeading("Дубликаты", subtitle = state.root, leading = {
            val first = remember { FocusRequester() }
            if (remote) LaunchedEffect(state.request) { first.requestFocus() }
            GlassIconButton(GlassIcons.Back, "Назад", dismiss, Modifier.focusRequester(first))
        }) {
            if (done) GlassIconButton(GlassIcons.Refresh, "Повторить поиск", refresh)
        }
        LazyColumn(
            Modifier.widthIn(max = 780.dp).weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = Spacing.m, vertical = Spacing.s),
            verticalArrangement = Arrangement.spacedBy(Spacing.s),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().glass(RoundedCornerShape(Radius.xl), fill = 0.1f, scrim = 0.32f, glow = true)
                        .padding(Spacing.l),
                    verticalArrangement = Arrangement.spacedBy(Spacing.s),
                ) {
                    if (!done) {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(28.dp).loadingSpinner())
                            Text(if (state.progress.readBytes == 0L) "Ищем файлы одного размера…" else "Сравниваем содержимое…")
                        }
                        Text(
                            "Файлов ${state.progress.files}  ·  Прочитано ${formatBytes(state.progress.readBytes)}",
                            color = GlassColors.TextMid, fontSize = 14.sp,
                        )
                        DialogButton("Остановить", dismiss)
                    } else if (result == null) {
                        Text(state.error.orEmpty(), color = GlassColors.Amber)
                        DialogButton("Повторить", refresh, accent = true)
                    } else {
                        val count = remember(result) { result.groups.sumOf { it.copies.size } }
                        Text(
                            if (count == 0) "Совпадений не найдено" else "Копии занимают ${formatBytes(result.duplicateBytes)}",
                            fontSize = 21.sp, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            "Проверено файлов: ${result.progress.files}  ·  Копий: $count",
                            color = GlassColors.TextMid, fontSize = 14.sp,
                        )
                        if (result.truncated || result.skipped > 0) {
                            val skipped = if (result.skipped > 0) " Пропущено: ${result.skipped}." else ""
                            Text(
                                "Результат неполный.$skipped Откройте меньшую папку и повторите поиск.",
                                fontSize = 14.sp, color = GlassColors.Amber,
                            )
                        }
                        if (count > 0) {
                            if (settings.useTrash) {
                                Text(
                                    "В каждой группе оставляем самый ранний файл по дате изменения. Выберите ненужные копии.",
                                    fontSize = 14.sp, color = GlassColors.TextMid,
                                )
                                DialogButton(
                                    if (state.selected.size == count) "Снять выбор" else "Выбрать все копии",
                                    { onAction(WsAction.SelectCopies(state.request)) }, tint = GlassColors.Aqua,
                                )
                            } else {
                                Text("Чтобы убрать копии, включите корзину в настройках.", color = GlassColors.Amber)
                            }
                        } else {
                            Text("Поиск пропускает скрытые и пустые файлы, ссылки и служебные папки.", color = GlassColors.TextMid)
                        }
                    }
                }
            }
            result?.groups?.forEachIndexed { index, group ->
                item(key = "keep:${group.keep.path}") {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(
                            "Группа ${index + 1}  ·  ${formatBytes(group.keep.sizeBytes)} каждый",
                            Modifier.padding(start = Spacing.s, top = Spacing.m),
                            color = GlassColors.TextMid, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                        )
                        DuplicateRow(group.keep, true, state, settings, onAction)
                    }
                }
                items(group.copies, key = { "copy:${it.path}" }) { file ->
                    DuplicateRow(file, false, state, settings, onAction)
                }
            }
        }
        if (state.selected.isNotEmpty() && settings.useTrash) {
            Row(
                Modifier.widthIn(max = 780.dp).fillMaxWidth().padding(Spacing.m)
                    .glass(RoundedCornerShape(Radius.l), fill = 0.15f, scrim = 0.38f).padding(Spacing.s),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                Column(Modifier.weight(1f).padding(start = Spacing.s)) {
                    Text("Выбрано: ${state.selected.size}", fontSize = 13.sp, color = GlassColors.TextMid)
                    Text(formatBytes(state.selectedBytes), fontWeight = FontWeight.Bold)
                }
                DialogButton("В корзину", { onAction(WsAction.TrashCopies(state.request)) }, accent = true)
            }
        }
    }
    state.confirmation?.let { token ->
        GlassDialog(
            title = "Переместить копии в корзину?",
            onDismiss = dismiss,
            dismiss = {
                val cancel = remember { FocusRequester() }
                if (remote) LaunchedEffect(token) { cancel.requestFocus() }
                Box(Modifier.focusRequester(cancel)) { DialogButton("Отмена", dismiss) }
            },
            confirm = { DialogButton("Переместить", { onAction(WsAction.TrashCopies(state.request, token)) }, accent = true) },
        ) {
            Text("Выбрано ${objectsLabel(state.selected.size.toLong())} на ${formatBytes(state.selectedBytes)}. Перед переносом сравним файлы ещё раз. Место освободится после очистки корзины.")
        }
    }
}

@Composable
private fun DuplicateRow(
    file: FileItem,
    keep: Boolean,
    state: WsDialog.Duplicates,
    settings: AppSettings,
    onAction: (WsAction) -> Unit,
) {
    val selected = !keep && file.path in state.selected
    val shape = RoundedCornerShape(Radius.l)
    val choose = if (keep || !settings.useTrash) Modifier else Modifier.focusRing(shape).clip(shape)
        .toggleable(selected, role = Role.Checkbox) { onAction(WsAction.SelectCopies(state.request, file.path)) }
    Row(
        Modifier.fillMaxWidth().glass(shape, fill = if (selected) 0.25f else 0.08f, scrim = 0.3f)
            .then(choose).padding(start = Spacing.m, top = Spacing.s, bottom = Spacing.s, end = Spacing.xs),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalAlignment = Alignment.CenterVertically,
    ) {
        FileGlyph(file, 38.dp, settings.view.thumbnails)
        Column(Modifier.weight(1f)) {
            Text(file.name, maxLines = 2, overflow = TextOverflow.MiddleEllipsis, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            val parent = Paths.parent(file.path).orEmpty().removePrefix(state.root).trimStart('/')
            Text(
                parent.ifBlank { "В этой папке" }, maxLines = 2, overflow = TextOverflow.MiddleEllipsis,
                fontSize = 12.sp, color = GlassColors.TextMid,
            )
            Text(
                (if (keep) "Оставляем  ·  " else "") + formatDate(file.modifiedMs),
                fontSize = 12.sp, color = if (keep) GlassColors.Success else GlassColors.TextMid,
            )
        }
        if (keep) Icon(GlassIcons.Shield, "Оставляем", Modifier.size(22.dp), tint = GlassColors.Success)
        else if (settings.useTrash) SelectionDot(selected)
        GlassIconButton(GlassIcons.Locate, "Показать в папке ${file.name}", { onAction(WsAction.ShowInFolder(file.path)) })
    }
}

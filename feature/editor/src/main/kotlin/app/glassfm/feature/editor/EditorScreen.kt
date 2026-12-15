package app.glassfm.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.glass

sealed interface EditorAction {
    data object Back : EditorAction
    data object Save : EditorAction
    data object SaveAndClose : EditorAction
    data object Discard : EditorAction
    data object DismissAsk : EditorAction
    data object Overwrite : EditorAction
    data object ToggleWrap : EditorAction
    data object ToggleFind : EditorAction
    data class Find(val query: String) : EditorAction
    data class FindNext(val backward: Boolean) : EditorAction
}

@Composable
fun EditorScreen(state: EditorState, text: TextFieldState, onAction: (EditorAction) -> Unit, snackbar: SnackbarHostState, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs)
                    .glass(RoundedCornerShape(Radius.xl), fill = 0.12f).padding(horizontal = Spacing.xs, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassIconButton(GlassIcons.Back, "Закрыть", { onAction(EditorAction.Back) })
                Column(Modifier.weight(1f)) {
                    Text((if (state.modified) "• " else "") + state.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(
                        listOfNotNull(state.format?.label, "только чтение".takeIf { state.readOnly }).joinToString(" · ").ifEmpty { state.path },
                        fontSize = 11.sp, color = GlassColors.TextMid, maxLines = 1,
                    )
                }
                if (state.lines == null) GlassIconButton(GlassIcons.Search, "Найти", { onAction(EditorAction.ToggleFind) }, active = state.findOpen)
                GlassIconButton(GlassIcons.Wrap, "Перенос строк", { onAction(EditorAction.ToggleWrap) }, active = state.wrap)
                if (!state.readOnly) {
                    GlassIconButton(GlassIcons.Save, "Сохранить", { onAction(EditorAction.Save) }, enabled = state.modified && !state.saving, tint = GlassColors.Aqua)
                }
            }
            if (state.findOpen) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.m), verticalAlignment = Alignment.CenterVertically) {
                    GlassTextField(state.find, { onAction(EditorAction.Find(it)) }, Modifier.weight(1f), placeholder = "Найти в тексте")
                    Text(if (state.find.isEmpty()) "" else "${state.matches}", Modifier.width(44.dp), color = GlassColors.TextMid, fontSize = 12.sp, textAlign = TextAlign.Center)
                    GlassIconButton(GlassIcons.Collapse, "Предыдущее", { onAction(EditorAction.FindNext(backward = true)) })
                    GlassIconButton(GlassIcons.Expand, "Следующее", { onAction(EditorAction.FindNext(backward = false)) })
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth().padding(Spacing.s).glass(RoundedCornerShape(Radius.l), fill = 0.05f, border = 0.14f)) {
                when {
                    state.loading -> CircularProgressIndicator(Modifier.align(Alignment.Center), color = GlassColors.Aqua)
                    state.error != null -> Column(Modifier.align(Alignment.Center).padding(Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(GlassIcons.Warning, null, Modifier.size(36.dp), tint = GlassColors.Amber)
                        Text(state.error, color = GlassColors.TextHigh, textAlign = TextAlign.Center, modifier = Modifier.padding(top = Spacing.s))
                    }
                    state.lines != null -> LineViewer(state.lines, state.wrap)
                    else -> {
                        val style = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 14.sp, color = GlassColors.TextHigh, lineHeight = 20.sp)
                        val field = Modifier.fillMaxSize().padding(Spacing.m)
                        if (state.wrap) {
                            BasicTextField(state = text, modifier = field, textStyle = style, cursorBrush = SolidColor(GlassColors.Aqua), lineLimits = TextFieldLineLimits.MultiLine(), readOnly = state.readOnly)
                        } else {
                            // Без переноса — ширина не ограничена, строки уходят вправо с прокруткой.
                            Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                                BasicTextField(state = text, modifier = Modifier.padding(Spacing.m), textStyle = style, cursorBrush = SolidColor(GlassColors.Aqua), lineLimits = TextFieldLineLimits.MultiLine(), readOnly = state.readOnly)
                            }
                        }
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        if (state.askSave) {
            GlassDialog(
                title = "Сохранить изменения?",
                onDismiss = { onAction(EditorAction.DismissAsk) },
                confirm = {
                    Row {
                        DialogButton("Не сохранять", { onAction(EditorAction.Discard) }, danger = true)
                        DialogButton("Сохранить", { onAction(EditorAction.SaveAndClose) }, accent = true)
                    }
                },
                dismiss = { DialogButton("Отмена", { onAction(EditorAction.DismissAsk) }) },
            ) { Text("В «${state.name}» есть несохранённые правки.", color = GlassColors.TextMid) }
        }
        if (state.changedOnDisk) {
            GlassDialog(
                title = "Файл изменён",
                onDismiss = { onAction(EditorAction.DismissAsk) },
                confirm = { DialogButton("Перезаписать", { onAction(EditorAction.Overwrite) }, danger = true) },
                dismiss = { DialogButton("Отмена", { onAction(EditorAction.DismissAsk) }) },
            ) {
                Text(
                    "«${state.name}» изменили в другой программе, пока он был открыт здесь. Перезаписать вашей версией? Те правки пропадут.",
                    color = GlassColors.TextMid,
                )
            }
        }
    }
}

/** Большой файл: строки с номерами, только чтение — поле ввода на мегабайтах тормозит. */
@Composable
private fun LineViewer(lines: List<String>, wrap: Boolean) {
    val digits = lines.size.toString().length
    Box(if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
        LazyColumn(Modifier.padding(Spacing.s)) {
            itemsIndexed(lines) { i, line ->
                Row {
                    Text((i + 1).toString().padStart(digits), fontFamily = FontFamily.Monospace, fontSize = 12.sp, color = GlassColors.TextLow, modifier = Modifier.padding(end = Spacing.s))
                    Text(line, fontFamily = FontFamily.Monospace, fontSize = 12.sp, softWrap = wrap)
                }
            }
        }
    }
}

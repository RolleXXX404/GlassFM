package app.glassfm.feature.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassMenu
import app.glassfm.core.designsystem.GlassMenuItem
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.Spacing

@Composable
internal fun EditorTools(
    state: EditorState, onAction: (EditorAction) -> Unit, go: () -> Unit, offerFind: Boolean, offerSave: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    var appearance by remember(state.path) { mutableStateOf(false) }
    fun invoke(action: EditorAction) {
        open = false
        onAction(action)
    }
    Box {
        GlassIconButton(GlassIcons.More, "Меню редактора", { open = true })
        GlassMenu(open, { open = false }) {
            if (offerSave) GlassMenuItem("Сохранить", { invoke(EditorAction.Save) }, GlassIcons.Save, hint = "Ctrl+S")
            if (offerFind) GlassMenuItem("Найти", { invoke(EditorAction.ToggleFind) }, GlassIcons.Search, hint = "Ctrl+F")
            GlassMenuItem("Перейти к строке", { open = false; go() }, GlassIcons.Locate, hint = "Ctrl+G")
            if (state.language == CodeLanguage.HTML) {
                GlassMenuItem("Структура HTML", { invoke(EditorAction.OpenOutline) }, GlassIcons.Code)
            }
            if (!state.readOnly) {
                GlassMenuItem("Поиск и замена", { invoke(EditorAction.ToggleReplace) }, GlassIcons.Search, hint = "Ctrl+H")
            }
            GlassMenuItem("Шрифт и отступы", { open = false; appearance = true }, GlassIcons.Text)
            GlassMenuItem("Номера строк", { invoke(EditorAction.ToggleNumbers) }, GlassIcons.List, checked = state.prefs.showNumbers)
            if (state.language != null) {
                GlassMenuItem("Подсветка кода", { invoke(EditorAction.ToggleSyntax) }, GlassIcons.Palette, checked = state.prefs.syntax)
                if (!state.readOnly) {
                    GlassMenuItem("Панель кода", { invoke(EditorAction.ToggleCodeBar) }, GlassIcons.Keyboard, checked = state.prefs.codeBar)
                }
            }
            GlassMenuItem("Перенос строк", { invoke(EditorAction.ToggleWrap) }, GlassIcons.Wrap, checked = state.wrap)
        }
    }
    if (appearance) EditorAppearance(state.prefs, { appearance = false }) {
        appearance = false
        onAction(it)
    }
}

internal fun EditorState.position(text: TextFieldState): EditorPosition {
    if (!readOnly) return editorPosition(text.text, text.selection.end, page?.firstLine ?: 1, page?.firstColumn ?: 1)
    val line = if (lines is IndexedLines && readTarget != null) lines.row(readTarget.row).line + 1 else 1
    return EditorPosition(line, 1)
}

@Composable
internal fun GoToDialog(state: EditorState, text: TextFieldState, dismiss: () -> Unit, jump: (EditorAction.Jump) -> Unit) {
    val max = state.page?.totalLines ?: state.lines?.size ?: 1
    val current = remember { state.position(text).line.toString() }
    var line by remember { mutableStateOf(TextFieldValue(current, TextRange(0, current.length))) }
    var column by remember { mutableStateOf("") }
    val row = line.text.toIntOrNull() ?: 0
    val col = if (column.isBlank()) 1 else column.toIntOrNull() ?: 0
    val valid = row in 1..max && col > 0
    fun confirm() {
        if (valid) jump(EditorAction.Jump(row, col))
    }
    GlassDialog(
        title = "Перейти к строке", onDismiss = dismiss,
        dismiss = { DialogButton("Отмена", dismiss) },
        confirm = { DialogButton("Перейти", ::confirm, enabled = valid, accent = true) },
    ) {
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Text("Всего строк — $max", fontSize = 14.sp, color = GlassColors.TextMid)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text("Строка", fontSize = 13.sp, color = GlassColors.TextMid)
                    GlassTextField(
                        line, { if (it.text.length <= 9 && it.text.all(Char::isDigit)) line = it },
                        Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = "Номер строки" },
                        isError = row !in 1..max && line.text.isNotEmpty(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Text("Столбец", fontSize = 13.sp, color = GlassColors.TextMid)
                    GlassTextField(
                        column, { if (it.length <= 9 && it.all(Char::isDigit)) column = it },
                        Modifier.fillMaxWidth().semantics { contentDescription = "Столбец" },
                        placeholder = "1", isError = col <= 0,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { confirm() }),
                    )
                }
            }
        }
    }
}

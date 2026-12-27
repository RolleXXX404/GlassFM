package app.glassfm.feature.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.BackHeading
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassSnackbarHost
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ToolbarDivider
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.loadingSpinner
import app.glassfm.core.model.textBoundary

@Composable
fun EditorScreen(
    state: EditorState,
    text: TextFieldState,
    onAction: (EditorAction) -> Unit,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val ready = !state.loading && state.error == null
    val canFind = ready && (state.lines == null || state.lines is IndexedLines)
    val canSave = ready && state.modified && !state.saving && !state.readOnly && !state.processing
    val editor = remember { FocusRequester() }
    val jumping = remember(state.path) { mutableStateOf(false) }
    val openJump = { jumping.value = true }
    fun move(backward: Boolean) {
        if ((state.matches?.count ?: 0) == 0) return
        onAction(EditorAction.FindNext(backward))
        if (!state.readOnly) editor.requestFocus()
    }
    BoxWithConstraints(
        modifier.fillMaxSize().imePadding().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            val page = state.page
            when {
                event.key == Key.Escape -> onAction(EditorAction.Back)
                event.isCtrlPressed && event.key == Key.S && canSave -> onAction(EditorAction.Save)
                event.isCtrlPressed && event.key == Key.G && ready -> openJump()
                event.isCtrlPressed && event.isShiftPressed && event.key == Key.O && ready && state.language == CodeLanguage.HTML ->
                    onAction(EditorAction.OpenOutline)
                event.isCtrlPressed && event.key == Key.F && canFind -> onAction(EditorAction.ToggleFind)
                event.isCtrlPressed && event.key == Key.H && ready && !state.readOnly -> onAction(EditorAction.ToggleReplace)
                event.isCtrlPressed && event.key == Key.PageDown && page != null && page.last + 1 < page.count ->
                    onAction(EditorAction.Page(page.last + 1))
                event.isCtrlPressed && event.key == Key.PageUp && page != null && page.index > 0 ->
                    onAction(EditorAction.Page(page.index - 1))
                event.key == Key.F3 && state.findOpen -> move(event.isShiftPressed)
                else -> return@onPreviewKeyEvent false
            }
            true
        },
    ) {
        val short = maxHeight < 280.dp
        val roomForCode = maxHeight >= 348.dp
        val narrow = maxWidth < 350.dp * LocalDensity.current.fontScale
        val saveInHeader = !state.readOnly && (!narrow || state.modified && !state.findOpen || state.saving || state.processing)
        val searchInHeader = canFind && (!narrow || !saveInHeader)
        Column(Modifier.fillMaxSize()) {
            BackHeading(
                state.name, { onAction(EditorAction.Back) },
                fileTitle = true,
                subtitle = when {
                    state.loading -> "Открытие…"
                    state.error != null -> null
                    state.saving -> "Сохранение…"
                    state.processing -> "Обработка текста…"
                    state.readOnly -> "Только чтение"
                    state.modified -> "Не сохранено"
                    state.language != null -> listOfNotNull(state.language.title, state.format?.charset).joinToString(" · ")
                    else -> if (short) state.format?.label else "Текстовый файл"
                },
                actions = if (!ready) null else {
                    {
                        if (searchInHeader) GlassIconButton(
                            if (state.findOpen) GlassIcons.Close else GlassIcons.Search,
                            if (state.findOpen) "Закрыть поиск" else "Найти",
                            { onAction(EditorAction.ToggleFind) }, active = state.findOpen,
                        )
                        if (saveInHeader) {
                            if (state.saving || state.processing) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(22.dp).loadingSpinner())
                                }
                            } else GlassIconButton(
                                GlassIcons.Save, "Сохранить", { onAction(EditorAction.Save) },
                                enabled = canSave, active = canSave,
                            )
                        }
                        EditorTools(state, onAction, openJump, canFind && !searchInHeader, canSave && !saveInHeader)
                    }
                },
            )
            AnimatedVisibility(state.findOpen && canFind) { FindBar(state, text, short, narrow, onAction, ::move) }
            if (ready && state.page != null && state.page.count > 1 && (!short || !state.findOpen)) {
                EditorPaging(state.page) { onAction(EditorAction.Page(it)) }
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.m).padding(bottom = Spacing.s)
                    .glass(RoundedCornerShape(Radius.l), fill = 0.065f, scrim = 0.27f),
            ) {
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    when {
                        state.loading -> Box(Modifier.align(Alignment.Center).size(40.dp).loadingSpinner())
                        state.error != null -> Column(
                            Modifier.align(Alignment.Center).verticalScroll(rememberScrollState()).padding(Spacing.l),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(Spacing.s),
                        ) {
                            Icon(GlassIcons.Warning, null, Modifier.size(36.dp), tint = GlassColors.Amber)
                            Text(state.error, textAlign = TextAlign.Center)
                            DialogButton("Повторить", { onAction(EditorAction.Retry) }, accent = true)
                        }
                        state.lines != null -> LineViewer(state.lines, state)
                        else -> DocumentField(state, text, editor, onAction)
                    }
                    GlassSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
                if (ready && state.language != null && !state.readOnly && state.prefs.codeBar && !state.findOpen && roomForCode) {
                    val remote = LocalRemoteNav.current
                    CodeBar(state.language, !state.processing && !state.saving) {
                        onAction(EditorAction.Code(it))
                        if (!remote) editor.requestFocus()
                    }
                }
                if (ready && !short) EditorFooter(state, text, onAction, openJump)
            }
        }
        if (jumping.value) GoToDialog(state, text, { jumping.value = false }) {
            jumping.value = false
            onAction(it)
            if (!state.readOnly) editor.requestFocus()
        }
        state.outline?.let { OutlineSheet(it, state.name, onAction) }
        EditorPrompts(state, onAction)
    }
}

@Composable
private fun EditorFooter(state: EditorState, text: TextFieldState, onAction: (EditorAction) -> Unit, go: () -> Unit) {
    HorizontalDivider(color = GlassColors.Line)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs)) {
        val twoRows = maxWidth < 394.dp * LocalDensity.current.fontScale
        val pos = if (!state.readOnly) state.position(text) else null
        val statistics = when {
            state.lines != null -> "Строк: ${state.lines.size}"
            !text.selection.collapsed -> "Выбрано: ${text.selection.length}"
            pos != null -> {
                val at = "${pos.line}:${pos.column}"
                if (twoRows) "Стр. $at" else "$at  ·  ${state.page?.totalLength ?: text.text.length} симв."
            }
            else -> "${text.text.length} симв."
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val format = state.format?.label
            Column(
                Modifier.weight(1f).focusRing(RoundedCornerShape(Radius.s)).clickable(onClick = go)
                    .semantics {
                        contentDescription = if (pos == null) "Перейти к строке"
                            else "Строка ${pos.line}, столбец ${pos.column}. Перейти к строке"
                    }.padding(vertical = Spacing.xs),
                verticalArrangement = Arrangement.spacedBy(Spacing.xxs),
            ) {
                if (twoRows && format != null) Text(format, fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (twoRows || format == null) statistics else "$format  ·  $statistics",
                    fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!state.readOnly) {
                GlassIconButton(GlassIcons.Undo, "Отменить правку", { onAction(EditorAction.Undo) }, enabled = state.canUndo)
                GlassIconButton(GlassIcons.Redo, "Повторить правку", { onAction(EditorAction.Redo) }, enabled = state.canRedo)
                ToolbarDivider()
            }
            GlassIconButton(GlassIcons.Wrap, "Перенос строк", { onAction(EditorAction.ToggleWrap) }, active = state.wrap)
        }
    }
}

@Composable
private fun EditorPrompts(state: EditorState, onAction: (EditorAction) -> Unit) {
    val prompt = state.prompt ?: return
    val question = prompt.question
    val dismiss = { onAction(EditorAction.Answer(prompt, EditorReply.CANCEL)) }
    val confirm = { onAction(EditorAction.Answer(prompt, EditorReply.CONFIRM)) }
    val title = when (question) {
        EditorQuestion.SAVE_CHANGES -> "Сохранить изменения?"
        EditorQuestion.USE_UTF8 -> "Сохранить в UTF-8?"
        EditorQuestion.OVERWRITE -> "Файл изменён"
        EditorQuestion.RECREATE -> "Создать файл заново?"
        EditorQuestion.REPLACE_ALL -> if (state.replacement.isEmpty()) "Убрать все совпадения?" else "Заменить все совпадения?"
    }
    val label = when (question) {
        EditorQuestion.SAVE_CHANGES -> "Сохранить"
        EditorQuestion.USE_UTF8 -> "Сохранить в UTF-8"
        EditorQuestion.OVERWRITE -> "Перезаписать"
        EditorQuestion.RECREATE -> "Создать"
        EditorQuestion.REPLACE_ALL -> if (state.replacement.isEmpty()) "Убрать все" else "Заменить все"
    }
    val message = when (question) {
        EditorQuestion.SAVE_CHANGES -> "В «${state.name}» есть несохранённые правки."
        EditorQuestion.USE_UTF8 -> "В Windows-1251 нет некоторых символов из текста. В UTF-8 они сохранятся. Старые программы могут прочитать файл неверно."
        EditorQuestion.OVERWRITE -> "«${state.name}» изменили в другой программе. Если сохранить вашу версию, те правки пропадут."
        EditorQuestion.RECREATE -> "Файла «${state.name}» больше нет в этой папке. Сохранить здесь вашу версию?"
        EditorQuestion.REPLACE_ALL -> {
            fun preview(value: String) = if (value.length <= 80) value else value.take(textBoundary(value, 0, 80)) + "…"
            val old = preview(state.find)
            val change = if (state.replacement.isEmpty()) "Убрать «$old»" else "«$old» → «${preview(state.replacement)}»"
            "$change\n\nСовпадений во всём документе — ${prompt.count}. Правку можно отменить одним действием."
        }
    }
    GlassDialog(
        title = title,
        onDismiss = dismiss,
        confirm = {
            val replacing = question == EditorQuestion.OVERWRITE
            DialogButton(label, confirm, accent = !replacing, danger = replacing)
        },
        dismiss = {
            val cancel = remember { FocusRequester() }
            if (LocalRemoteNav.current) LaunchedEffect(prompt) { cancel.requestFocus() }
            Box(Modifier.focusRequester(cancel)) { DialogButton("Отмена", dismiss) }
            if (question == EditorQuestion.SAVE_CHANGES) {
                DialogButton("Не сохранять", { onAction(EditorAction.Answer(prompt, EditorReply.DISCARD)) }, danger = true)
            }
        },
    ) { Text(message, color = GlassColors.TextMid) }
}

package app.glassfm.feature.editor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.BackHeading
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassSnackbarHost
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ToolbarDivider
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.loadingSpinner

sealed interface EditorAction {
    data object Retry : EditorAction
    data object Back : EditorAction
    data object Save : EditorAction
    data class Answer(val prompt: EditorPrompt, val reply: EditorReply) : EditorAction
    data object ToggleWrap : EditorAction
    data object ToggleFind : EditorAction
    data class Find(val query: String) : EditorAction
    data class FindNext(val backward: Boolean) : EditorAction
}

@Composable
fun EditorScreen(
    state: EditorState,
    text: TextFieldState,
    onAction: (EditorAction) -> Unit,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val ready = !state.loading && state.error == null
    val canFind = ready && state.lines == null
    val canSave = ready && state.modified && !state.saving && !state.readOnly
    val editor = remember { FocusRequester() }
    fun move(backward: Boolean) {
        if ((state.matches?.count ?: 0) == 0) return
        onAction(EditorAction.FindNext(backward))
        editor.requestFocus()
    }
    BoxWithConstraints(
        modifier.fillMaxSize().imePadding().onPreviewKeyEvent { event ->
            if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
            when {
                event.key == Key.Escape -> onAction(EditorAction.Back)
                event.isCtrlPressed && event.key == Key.S && canSave -> onAction(EditorAction.Save)
                event.isCtrlPressed && event.key == Key.F && canFind -> onAction(EditorAction.ToggleFind)
                event.key == Key.F3 && state.findOpen -> move(event.isShiftPressed)
                else -> return@onPreviewKeyEvent false
            }
            true
        },
    ) {
        val short = maxHeight < 280.dp
        Column(Modifier.fillMaxSize()) {
            BackHeading(
                state.name, { onAction(EditorAction.Back) },
                subtitle = when {
                    state.loading -> "Открытие…"
                    state.error != null -> null
                    state.saving -> "Сохранение…"
                    state.readOnly -> "Только чтение"
                    state.modified -> "Не сохранено"
                    else -> if (short) state.format?.label else "Текстовый файл"
                },
                actions = if (!ready) null else {
                    {
                        if (canFind) GlassIconButton(
                            if (state.findOpen) GlassIcons.Close else GlassIcons.Search,
                            if (state.findOpen) "Закрыть поиск" else "Найти",
                            { onAction(EditorAction.ToggleFind) }, active = state.findOpen,
                        )
                        if (!state.readOnly) {
                            if (state.saving) {
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Box(Modifier.size(22.dp).loadingSpinner())
                                }
                            } else GlassIconButton(
                                GlassIcons.Save, "Сохранить", { onAction(EditorAction.Save) },
                                enabled = canSave, active = canSave,
                            )
                        }
                    }
                },
            )
            AnimatedVisibility(state.findOpen && canFind) { FindBar(state, text, onAction, ::move) }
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
                        state.lines != null -> LineViewer(state.lines, state.wrap)
                        else -> DocumentField(state, text, editor)
                    }
                    GlassSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
                }
                if (ready && !short) EditorFooter(state, text, onAction)
            }
        }
        EditorPrompts(state, onAction)
    }
}

@Composable
private fun FindBar(
    state: EditorState,
    text: TextFieldState,
    onAction: (EditorAction) -> Unit,
    move: (Boolean) -> Unit,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val matches = state.matches
    val count = matches?.count
    val selected = text.selection
    val current = if (selected.length == state.find.length) matches?.number(selected.min) ?: 0 else 0
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.m).padding(bottom = Spacing.s)
            .glass(RoundedCornerShape(Radius.l), fill = 0.12f, scrim = 0.17f).padding(end = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassTextField(
            state.find, { onAction(EditorAction.Find(it)) }, Modifier.weight(1f).focusRequester(focus),
            placeholder = "Найти в тексте", transparent = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { move(false) }),
        )
        if (state.find.isNotEmpty()) {
            val label = when {
                count == null -> "…"
                count == 0 -> "Нет"
                current > 0 -> "$current / $count"
                else -> count.toString()
            }
            Text(
                label, Modifier.padding(end = Spacing.s).semantics { contentDescription = "Совпадения $label" },
                color = if (count == 0) GlassColors.Amber else GlassColors.TextMid, fontSize = 13.sp, maxLines = 1,
            )
        }
        val enabled = (count ?: 0) > 0
        GlassIconButton(GlassIcons.Collapse, "Предыдущее совпадение", { move(true) }, enabled = enabled)
        GlassIconButton(GlassIcons.Expand, "Следующее совпадение", { move(false) }, enabled = enabled)
    }
}

@Composable
private fun DocumentField(state: EditorState, text: TextFieldState, editor: FocusRequester) {
    val scroll = rememberScrollState()
    val vertical = rememberScrollState()
    val layout = remember { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
    val style = TextStyle(
        fontFamily = FontFamily.Monospace, fontSize = 15.sp, lineHeight = 23.sp, color = GlassColors.TextHigh,
    )
    BoxWithConstraints(Modifier.fillMaxSize().padding(Spacing.l)) {
        val minWidth = maxWidth
        val minHeight = maxHeight
        // И при отключённом переносе пустая область справа остаётся доступна для ввода.
        Box(if (state.wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(scroll)) {
            if (text.text.isEmpty()) Text("Начните писать…", style = style, color = GlassColors.TextLow)
            BasicTextField(
                state = text,
                modifier = Modifier.defaultMinSize(minWidth, minHeight).focusRequester(editor)
                    .highlightMatches(state, vertical, scroll, minWidth) { layout.value?.invoke() },
                scrollState = vertical,
                onTextLayout = { layout.value = it },
                textStyle = style,
                cursorBrush = SolidColor(GlassColors.Aqua),
                lineLimits = TextFieldLineLimits.MultiLine(),
                readOnly = state.readOnly,
            )
        }
    }
}

/** Подсветка лежит под текстом и не меняет документ, выделение и историю отмены. */
private fun Modifier.highlightMatches(
    state: EditorState,
    vertical: ScrollState,
    horizontal: ScrollState,
    viewportWidth: Dp,
    layout: () -> TextLayoutResult?,
): Modifier {
    val matches = state.matches ?: return this
    if (!state.findOpen || state.find.isEmpty() || matches.count == 0) return this
    return drawWithCache {
        val text = layout() ?: return@drawWithCache onDrawBehind {}
        val top = vertical.value.toFloat()
        val first = text.getLineForVerticalPosition(top)
        val last = text.getLineForVerticalPosition(top + size.height)
        val path = Path()
        val length = state.find.length
        fun add(start: Int, end: Int) {
            matches.forEachIn(start - length + 1, end) { at ->
                if (at + length <= text.layoutInput.text.length) path.addPath(text.getPathForRange(at, at + length))
            }
        }
        if (state.wrap) {
            add(text.getLineStart(first), text.getLineEnd(last))
        } else {
            // Без переноса одна строка может занимать весь файл.
            val x = horizontal.value.toFloat()
            for (line in first..last) {
                val y = (text.getLineTop(line) + text.getLineBottom(line)) / 2f
                val a = text.getOffsetForPosition(Offset(x, y))
                val b = text.getOffsetForPosition(Offset(x + viewportWidth.toPx(), y))
                add(minOf(a, b), maxOf(a, b))
            }
        }
        val color = GlassColors.Amber.copy(alpha = if (GlassColors.isDark) 0.34f else 0.23f)
        onDrawBehind {
            clipRect { translate(top = -top) { drawPath(path, color) } }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorFooter(state: EditorState, text: TextFieldState, onAction: (EditorAction) -> Unit) {
    HorizontalDivider(color = GlassColors.Line)
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = Spacing.l, end = Spacing.xs, top = Spacing.xs, bottom = Spacing.xs)) {
        val twoRows = maxWidth < 394.dp * LocalDensity.current.fontScale
        val statistics = when {
            state.lines != null -> "Строк: ${state.lines.size}"
            !text.selection.collapsed -> "Выбрано: ${text.selection.length}"
            else -> "${text.text.length} симв."
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val format = state.format?.label
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xxs)) {
                if (twoRows && format != null) Text(format, fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (twoRows || format == null) statistics else "$format  ·  $statistics",
                    fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (!state.readOnly) {
                val undo = text.undoState
                GlassIconButton(GlassIcons.Undo, "Отменить правку", { undo.undo() }, enabled = undo.canUndo)
                GlassIconButton(GlassIcons.Redo, "Повторить правку", { undo.redo() }, enabled = undo.canRedo)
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
    }
    val label = when (question) {
        EditorQuestion.SAVE_CHANGES -> "Сохранить"
        EditorQuestion.USE_UTF8 -> "Сохранить в UTF-8"
        EditorQuestion.OVERWRITE -> "Перезаписать"
        EditorQuestion.RECREATE -> "Создать"
    }
    val message = when (question) {
        EditorQuestion.SAVE_CHANGES -> "В «${state.name}» есть несохранённые правки."
        EditorQuestion.USE_UTF8 -> "В Windows-1251 нет некоторых символов из текста. В UTF-8 они сохранятся. Старые программы могут прочитать файл неверно."
        EditorQuestion.OVERWRITE -> "«${state.name}» изменили в другой программе. Если сохранить вашу версию, те правки пропадут."
        EditorQuestion.RECREATE -> "Файла «${state.name}» больше нет в этой папке. Сохранить здесь вашу версию?"
    }
    GlassDialog(
        title = title,
        onDismiss = dismiss,
        confirm = {
            val replacing = question == EditorQuestion.OVERWRITE
            DialogButton(label, confirm, accent = !replacing, danger = replacing)
        },
        dismiss = {
            DialogButton("Отмена", dismiss)
            if (question == EditorQuestion.SAVE_CHANGES) {
                DialogButton("Не сохранять", { onAction(EditorAction.Answer(prompt, EditorReply.DISCARD)) }, danger = true)
            }
        },
    ) { Text(message, color = GlassColors.TextMid) }
}

/** Большой файл просматривается построчно. Нумерация не попадает в буфер обмена. */
@Composable
private fun LineViewer(lines: List<String>, wrap: Boolean) {
    val digits = lines.size.toString().length
    val indexed = lines as? IndexedLines
    val scroll = rememberScrollState()
    Box(if (wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(scroll)) {
        SelectionContainer {
            LazyColumn(contentPadding = PaddingValues(Spacing.m)) {
                items(indexed?.rowCount ?: lines.size) { index ->
                    val row = indexed?.row(index)
                    val line = row?.text ?: lines[index]
                    val number = if (row?.continued == true) "↳" else ((row?.line ?: index) + 1).toString()
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        DisableSelection {
                            Text(
                                number.padStart(digits), fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp, lineHeight = 21.sp, color = GlassColors.TextLow,
                            )
                        }
                        Text(line, fontFamily = FontFamily.Monospace, fontSize = 14.sp, lineHeight = 21.sp, softWrap = wrap)
                    }
                }
            }
        }
    }
}

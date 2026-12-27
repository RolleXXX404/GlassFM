package app.glassfm.feature.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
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
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Spacing
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

@Composable
internal fun DocumentField(state: EditorState, text: TextFieldState, editor: FocusRequester, onAction: (EditorAction) -> Unit) {
    val scroll = rememberScrollState()
    val vertical = rememberScrollState()
    val dispatch = rememberUpdatedState(onAction)
    val scope = rememberCoroutineScope()
    val part = state.page?.index ?: 0
    val remote = LocalRemoteNav.current
    val guard = remember(part) {
        InputTransformation {
            if (changes.changeCount != 0 && EditorDocument.needsSplit(asCharSequence())) {
                val value = if (length <= EditorFiles.EDIT_LIMIT) asCharSequence().toString() else null
                val input = EditorAction.LargeInput(part, originalText.toString(), value, selection.end)
                revertAllChanges()
                // Сначала даём Compose завершить текущую транзакцию ввода.
                scope.launch { yield(); dispatch.value(input) }
            }
        }
    }
    LaunchedEffect(state.page?.index, state.page?.last) {
        if (text.selection.end == 0) {
            vertical.scrollTo(0)
            scroll.scrollTo(0)
        }
    }
    val layout = remember { mutableStateOf<(() -> TextLayoutResult?)?>(null) }
    val size = state.prefs.textSize
    val style = TextStyle(
        fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = (size + 8).sp, color = GlassColors.TextHigh,
    )
    LaunchedEffect(state.reveal) {
        if (state.reveal == 0L) return@LaunchedEffect
        val expected = text.text.toString()
        val at = text.selection.end
        val measured = snapshotFlow { layout.value?.invoke() }.first { it?.layoutInput?.text?.text == expected } ?: return@LaunchedEffect
        val caret = measured.getCursorRect(at.coerceIn(0, expected.length))
        vertical.scrollTo((caret.top.toInt() - vertical.viewportSize / 3).coerceAtLeast(0))
        if (!state.wrap) scroll.scrollTo((caret.left.toInt() - scroll.viewportSize / 3).coerceAtLeast(0))
    }
    Row(
        Modifier.fillMaxSize().padding(
            start = if (state.prefs.showNumbers) Spacing.xs else Spacing.l, end = Spacing.m,
            top = Spacing.m, bottom = Spacing.m,
        ),
    ) {
        if (state.prefs.showNumbers) {
            LineGutter(state.page, text, vertical, size, state.wrap) { layout.value?.invoke() }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
            val minWidth = maxWidth
            val minHeight = maxHeight
            val widthLimit = with(LocalDensity.current) { 32_000.toDp() }
            // И при отключённом переносе пустая область справа остаётся доступна для ввода.
            Box(if (state.wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(scroll)) {
                if (text.text.isEmpty()) Text("Начните писать…", style = style, color = GlassColors.TextLow)
                BasicTextField(
                    state = text,
                    modifier = Modifier.widthIn(max = widthLimit).defaultMinSize(minWidth, minHeight).focusRequester(editor)
                        .onPreviewKeyEvent { key ->
                            if (key.type != KeyEventType.KeyDown || key.isAltPressed || key.isMetaPressed) return@onPreviewKeyEvent false
                            val code = state.language != null && !state.readOnly
                            when {
                                code && !remote && !key.isCtrlPressed && key.key == Key.Tab ->
                                    onAction(EditorAction.Code(if (key.isShiftPressed) CodeTool.OUTDENT else CodeTool.INDENT))
                                !key.isCtrlPressed -> return@onPreviewKeyEvent false
                                code && key.key == Key.D -> onAction(EditorAction.Code(CodeTool.DUPLICATE))
                                code && key.key == Key.Slash && state.language != CodeLanguage.JSON -> onAction(EditorAction.Code(CodeTool.COMMENT))
                                key.key == Key.Y || key.key == Key.Z && key.isShiftPressed -> onAction(EditorAction.Redo)
                                key.key == Key.Z -> onAction(EditorAction.Undo)
                                else -> return@onPreviewKeyEvent false
                            }
                            true
                        }
                        .highlightMatches(state, vertical, scroll, minWidth) { layout.value?.invoke() },
                    scrollState = vertical,
                    inputTransformation = guard,
                    outputTransformation = codeTransformation(state.activeLanguage, part, state.wrap, layout, vertical, scroll),
                    onTextLayout = { layout.value = it },
                    textStyle = style,
                    cursorBrush = SolidColor(GlassColors.Aqua),
                    lineLimits = TextFieldLineLimits.MultiLine(),
                    readOnly = state.readOnly,
                )
            }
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
        val base = state.page?.offset ?: 0
        fun add(start: Int, end: Int) {
            matches.highlights(base + start, base + end) { a, b ->
                path.addPath(text.getPathForRange(a - base, b - base))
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

/** Рисуем только номера видимых строк. Размеры берём у самого поля, включая
 * текущий шрифт, переносы, прокрутку и высоту составных символов. */
@Composable
private fun LineGutter(
    page: EditorPage?, text: TextFieldState, scroll: ScrollState, textSize: Int, wrap: Boolean,
    result: () -> TextLayoutResult?,
) {
    val digits = (page?.lastLine ?: 1).toString().length.coerceAtLeast(2)
    val measure = rememberTextMeasurer(cacheSize = 100)
    val numberStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = (textSize - 3).coerceIn(10, 18).sp)
    val pixels = remember(measure, digits, numberStyle) { measure.measure("0".repeat(digits), numberStyle).size.width }
    val width = with(LocalDensity.current) { pixels.toDp() } + Spacing.m
    val muted = GlassColors.TextLow
    val accent = GlassColors.Aqua
    Box(Modifier.width(width).fillMaxHeight().drawWithCache {
        val layout = result() ?: return@drawWithCache onDrawBehind {}
        val numbers = EditorLineNumbers(layout.layoutInput.text, page?.firstLine ?: 1, (page?.firstColumn ?: 1) > 1)
        val inset = Spacing.s.toPx()
        onDrawBehind {
            val top = scroll.value.toFloat()
            val first = layout.getLineForVerticalPosition(top)
            val last = layout.getLineForVerticalPosition(top + size.height)
            val active = layout.getLineForOffset(text.selection.end.coerceAtMost(layout.layoutInput.text.length))
            clipRect {
                for (line in first..last) {
                    val label = numbers.label(layout.getLineStart(line)) ?: if (wrap) continue else "↳"
                    val measured = measure.measure(label, numberStyle, maxLines = 1, softWrap = false)
                    val middle = (layout.getLineTop(line) + layout.getLineBottom(line)) / 2f
                    drawText(measured, color = if (line == active) accent else muted,
                        topLeft = Offset(size.width - inset - measured.size.width, middle - top - measured.size.height / 2f))
                }
            }
        }
    })
}

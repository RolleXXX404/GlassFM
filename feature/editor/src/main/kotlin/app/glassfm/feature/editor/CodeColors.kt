package app.glassfm.feature.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassPalette

/** Преобразование меняет только цвет, оставляя смещения IME и исходные байты прежними. */
internal class CodeColors(palette: GlassPalette) {
    private val colors = Ink.entries.associateWith { kind ->
        SpanStyle(color = when (kind) {
            Ink.TAG -> palette.aqua
            Ink.FIELD -> palette.violet
            Ink.STRING -> palette.amber
            Ink.KEYWORD -> palette.aqua
            Ink.NUMBER -> palette.success
            Ink.COMMENT -> palette.textMid
        })
    }

    operator fun get(kind: Ink) = colors.getValue(kind)
}

@Composable
internal fun codeColors(): CodeColors {
    val palette = GlassColors.palette
    return remember(palette) { CodeColors(palette) }
}

private data class VisibleCode(val start: Int = 0, val end: Int = 1536)

/** Учитываем строки на экране и небольшой запас. Пересчитываем диапазон с шагом
 * 512 символов, чтобы прокрутка на один пиксель не меняла стили всего поля. */
private fun TextLayoutResult.visibleCode(vertical: ScrollState, horizontal: ScrollState, wrap: Boolean): VisibleCode {
    val top = vertical.value.toFloat()
    val first = getLineForVerticalPosition(top)
    val last = getLineForVerticalPosition(top + vertical.viewportSize)
    val x = horizontal.value.toFloat()
    fun at(row: Int, left: Float) = getOffsetForPosition(Offset(left, (getLineTop(row) + getLineBottom(row)) / 2f))
    val from = if (wrap) getLineStart(first) else at(first, x)
    val to = if (wrap) getLineEnd(last) else at(last, x + horizontal.viewportSize)
    val start = (minOf(from, to) / 512 - 1).coerceAtLeast(0) * 512
    val end = (maxOf(from, to) / 512 + 2) * 512
    return VisibleCode(start, maxOf(end, start + 1536))
}

@Composable
internal fun codeTransformation(
    language: CodeLanguage?,
    part: Int,
    wrap: Boolean,
    layout: State<(() -> TextLayoutResult?)?>,
    vertical: ScrollState,
    horizontal: ScrollState,
): OutputTransformation? {
    if (language == null) return null
    val colors = codeColors()
    val visible = remember(part, wrap) { mutableStateOf(VisibleCode()) }
    LaunchedEffect(visible) {
        snapshotFlow { layout.value?.invoke()?.visibleCode(vertical, horizontal, wrap) }
            .collect { if (it != null) visible.value = it }
    }
    val area = visible.value
    return remember(language, colors, area) {
        OutputTransformation {
            val value = asCharSequence().toString()
            EditorSyntax.color(value, language, area.start, area.end) { kind, start, end ->
                addStyle(colors[kind], start, end)
            }
        }
    }
}

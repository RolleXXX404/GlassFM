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

/** Для обычного переноса хватает одного диапазона. При горизонтальной прокрутке
 * между видимыми участками двух строк могут лежать тысячи невидимых тегов.
 * С запасом по краям небольшая прокрутка не требует пересоздавать стили. */
private fun TextLayoutResult.visibleCode(vertical: ScrollState, horizontal: ScrollState, wrap: Boolean): List<IntRange> {
    val top = vertical.value.toFloat()
    val first = getLineForVerticalPosition(top)
    val last = getLineForVerticalPosition(top + vertical.viewportSize)
    if (wrap) {
        val start = (getLineStart(first) / 512 - 1).coerceAtLeast(0) * 512
        val end = (getLineEnd(last) / 512 + 2) * 512
        return listOf(start until maxOf(end, start + 1536))
    }
    val x = horizontal.value.toFloat()
    val width = horizontal.viewportSize
    return buildList {
        for (row in first..last) {
            if (getLineRight(row) < x || getLineLeft(row) > x + width) continue
            val y = (getLineTop(row) + getLineBottom(row)) / 2f
            val a = getOffsetForPosition(Offset(x, y))
            val b = getOffsetForPosition(Offset(x + width, y))
            val start = maxOf(getLineStart(row), (minOf(a, b) / 64 - 1) * 64)
            val end = minOf(getLineEnd(row), (maxOf(a, b) / 64 + 2) * 64)
            if (start < end) add(start until end)
        }
    }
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
    val visible = remember(part, wrap) { mutableStateOf(listOf(0 until 1536)) }
    LaunchedEffect(visible) {
        snapshotFlow { layout.value?.invoke()?.visibleCode(vertical, horizontal, wrap) }
            .collect { if (it != null) visible.value = it }
    }
    val area = visible.value
    return remember(language, colors, area) {
        OutputTransformation {
            val value = asCharSequence().toString()
            EditorSyntax.color(value, language, area) { kind, start, end ->
                addStyle(colors[kind], start, end)
            }
        }
    }
}

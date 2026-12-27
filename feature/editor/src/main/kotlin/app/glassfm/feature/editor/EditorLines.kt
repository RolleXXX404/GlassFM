package app.glassfm.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.Spacing
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

/** Нумерация не попадает в буфер обмена. Переход к совпадению работает и
 * внутри перенесённого фрагмента, и при горизонтальной прокрутке. */
@Composable
internal fun LineViewer(lines: List<String>, state: EditorState) {
    val digits = lines.size.toString().length
    val indexed = lines as? IndexedLines
    val scroll = rememberScrollState()
    val list = rememberLazyListState()
    val target = state.readTarget
    val size = state.prefs.textSize
    val height = (size + 8).sp
    val targetLayout = remember(target, state.wrap, size, state.prefs.showNumbers) { mutableStateOf<TextLayoutResult?>(null) }
    LaunchedEffect(targetLayout) {
        if (target == null || indexed == null) return@LaunchedEffect
        val row = indexed.row(target.row)
        list.scrollToItem(target.row)
        val layout = snapshotFlow { targetLayout.value }.filterNotNull().first()
        val rect = layout.getCursorRect((target.offset - row.start).coerceIn(0, row.text.length))
        if (state.wrap) list.scrollToItem(target.row, rect.top.toInt())
        else scroll.scrollTo((rect.left.toInt() - scroll.viewportSize / 4).coerceAtLeast(0))
    }
    val tint = GlassColors.Amber.copy(alpha = if (GlassColors.isDark) 0.34f else 0.23f)
    val selected = GlassColors.Aqua.copy(alpha = 0.42f)
    val colors = codeColors()
    val language = state.activeLanguage
    Box(if (state.wrap) Modifier.fillMaxSize() else Modifier.fillMaxSize().horizontalScroll(scroll)) {
        SelectionContainer {
            LazyColumn(state = list, contentPadding = PaddingValues(Spacing.m)) {
                items(indexed?.rowCount ?: lines.size) { index ->
                    val row = indexed?.row(index)
                    val line = row?.text ?: lines[index]
                    val number = if (row?.continued == true) "↳" else ((row?.line ?: index) + 1).toString()
                    val label = remember(line, row?.start, state.matches, target, tint, selected, colors, language) {
                        buildAnnotatedString {
                            append(line)
                            if (language != null) {
                                EditorSyntax.color(line, language) { kind, from, to -> addStyle(colors[kind], from, to) }
                            }
                            if (row != null) {
                                state.matches?.highlights(row.start, row.start + line.length) { from, to ->
                                    addStyle(SpanStyle(background = tint), from - row.start, to - row.start)
                                }
                                if (target?.match == true) {
                                    val a = maxOf(0, target.offset - row.start)
                                    val b = minOf(line.length, target.offset + state.find.length - row.start)
                                    if (a < b) addStyle(SpanStyle(background = selected), a, b)
                                }
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        if (state.prefs.showNumbers) DisableSelection {
                            Text(
                                number.padStart(digits), fontFamily = FontFamily.Monospace,
                                fontSize = (size - 2).coerceIn(10, 18).sp, lineHeight = height,
                                color = if (target?.row == index) GlassColors.Aqua else GlassColors.TextLow,
                            )
                        }
                        val focused = target?.row == index
                        key(if (focused) targetLayout else null) {
                            Text(
                                label, fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = height,
                                softWrap = state.wrap, onTextLayout = { if (focused) targetLayout.value = it },
                            )
                        }
                    }
                }
            }
        }
    }
}

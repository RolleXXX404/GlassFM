package app.glassfm.feature.editor

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.glass

@Composable
internal fun FindBar(
    state: EditorState,
    text: TextFieldState,
    compact: Boolean,
    narrow: Boolean,
    onAction: (EditorAction) -> Unit,
    move: (Boolean) -> Unit,
) {
    val focus = remember { FocusRequester() }
    if (state.prompt == null) LaunchedEffect(Unit) { focus.requestFocus() }
    val matches = state.matches
    val enabled = matches != null && matches.count > 0 && !state.processing
    val selection = text.selection
    val at = if (state.readOnly) state.readTarget?.takeIf { it.match }?.offset else {
        if (selection.length == state.find.length) selection.min + (state.page?.offset ?: 0) else null
    }
    val current = if (at != null) matches?.number(at) ?: 0 else 0
    val options = state.options
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Spacing.m).padding(bottom = Spacing.s)
            .glass(RoundedCornerShape(Radius.l), fill = 0.12f, scrim = 0.17f).padding(end = Spacing.xs),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            GlassTextField(
                state.find, { onAction(EditorAction.Find(it)) }, Modifier.weight(1f).focusRequester(focus),
                placeholder = "Найти в тексте", transparent = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { move(false) }),
            )
            if (state.find.isNotEmpty()) {
                val label = when {
                    matches == null -> "…"
                    matches.count == 0 -> "Нет"
                    current > 0 && narrow && matches.count >= 10_000 -> "$current /\n${matches.count}"
                    current > 0 -> "$current / ${matches.count}"
                    else -> matches.count.toString()
                }
                Text(
                    label, Modifier.padding(end = Spacing.xs).semantics { contentDescription = "Совпадения $label" },
                    color = if (matches?.count == 0) GlassColors.Amber else GlassColors.TextMid,
                    fontSize = 12.sp, lineHeight = 15.sp, maxLines = 2,
                )
            }
            GlassIconButton(GlassIcons.Collapse, "Предыдущее совпадение", { move(true) }, enabled = enabled)
            GlassIconButton(GlassIcons.Expand, "Следующее совпадение", { move(false) }, enabled = enabled)
        }
        if (!compact || !state.replaceOpen) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = Spacing.s, bottom = Spacing.s),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                GlassChip("Аа", options.matchCase, { onAction(EditorAction.Options(options.copy(matchCase = !options.matchCase))) },
                    Modifier.semantics { contentDescription = "Учитывать регистр" })
                GlassChip(if (narrow) "Слово" else "Слово целиком", options.wholeWords, {
                    onAction(EditorAction.Options(options.copy(wholeWords = !options.wholeWords)))
                }, Modifier.semantics { contentDescription = "Слово целиком" })
                if (!state.readOnly) {
                    GlassChip(if (state.replaceOpen) "Скрыть" else "Заменить", state.replaceOpen, { onAction(EditorAction.ToggleReplace) })
                }
            }
        }
        if (state.replaceOpen && !state.readOnly) {
            val canChange = enabled && !state.saving && state.prompt == null
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                GlassTextField(
                    state.replacement, { onAction(EditorAction.Replacement(it)) }, Modifier.weight(1f),
                    placeholder = "Заменить на", transparent = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done, autoCorrectEnabled = false),
                    keyboardActions = KeyboardActions(onDone = { if (canChange) onAction(EditorAction.ReplaceNext) }),
                )
                GlassIconButton(
                    GlassIcons.Forward, "Заменить совпадение", { onAction(EditorAction.ReplaceNext) },
                    enabled = canChange, tint = GlassColors.Aqua,
                )
                DialogButton("Все", { onAction(EditorAction.ReplaceAll) }, enabled = canChange, accent = true)
            }
        }
    }
}

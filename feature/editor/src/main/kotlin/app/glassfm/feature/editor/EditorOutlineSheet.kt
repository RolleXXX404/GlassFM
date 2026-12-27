package app.glassfm.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassSheet
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.focusRing

@Composable
internal fun OutlineSheet(state: OutlineState, filename: String, onAction: (EditorAction) -> Unit) {
    GlassSheet(
        title = "Структура HTML", subtitle = filename, onDismiss = { onAction(EditorAction.Back) },
        leading = { Icon(GlassIcons.Code, null, tint = GlassColors.Aqua) },
    ) {
        val outline = state.data
        when {
            state.error != null -> Text(state.error, color = GlassColors.Amber)
            outline == null -> {
                Text("Ищем разделы…", color = GlassColors.TextMid)
                ThinProgress(null)
            }
            outline.entries.isEmpty() -> Text("Нет заголовков, разделов или элементов с id", color = GlassColors.TextMid)
            else -> {
                var query by remember(outline) { mutableStateOf("") }
                if (outline.entries.size > 8) {
                    GlassTextField(query, { if (it.length <= 160) query = it }, Modifier.fillMaxWidth(), placeholder = "Заголовок, тег или id")
                }
                val entries = remember(outline, query) {
                    outline.entries.withIndex().filter { query.isBlank() || it.value.label.contains(query.trim(), ignoreCase = true) }
                }
                if (outline.truncated) {
                    Text("В списке первые ${outline.entries.size} разделов. Поиск по тексту охватывает весь файл.",
                        Modifier.padding(vertical = Spacing.s), color = GlassColors.TextMid, fontSize = 13.sp)
                }
                if (entries.isEmpty()) Text("Нет подходящих разделов", Modifier.padding(Spacing.m), color = GlassColors.TextMid)
                val remote = LocalRemoteNav.current
                key(query) {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp)) {
                        itemsIndexed(entries, key = { _, ref -> ref.index }) { i, ref ->
                            val entry = ref.value
                            val first = if (remote && i == 0 && query.isEmpty()) remember { FocusRequester() } else null
                            if (first != null) LaunchedEffect(first) { first.requestFocus() }
                            val shape = RoundedCornerShape(Radius.m)
                            Row(
                                Modifier.fillMaxWidth().then(if (first != null) Modifier.focusRequester(first) else Modifier)
                                    .focusRing(shape).clip(shape).clickable(role = Role.Button) {
                                        onAction(EditorAction.GoToEntry(state, ref.index))
                                    }.heightIn(min = 54.dp).padding(horizontal = Spacing.s, vertical = Spacing.s),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(entry.label, color = GlassColors.TextHigh, fontWeight = FontWeight.Medium,
                                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text("Строка ${entry.line} · столбец ${entry.column}", color = GlassColors.TextMid, fontSize = 12.sp)
                                }
                                Icon(GlassIcons.Chevron, null, Modifier.size(18.dp), tint = GlassColors.Aqua)
                            }
                        }
                    }
                }
            }
        }
    }
}

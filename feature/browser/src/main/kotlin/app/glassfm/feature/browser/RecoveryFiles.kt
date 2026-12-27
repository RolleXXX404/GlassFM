package app.glassfm.feature.browser

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassSheet
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.mutedCard
import app.glassfm.core.fs.RecoveryAction
import app.glassfm.core.fs.RecoveryFile
import app.glassfm.core.fs.RecoveryNotice
import app.glassfm.core.model.Paths
import app.glassfm.core.model.objectsLabel

/** Только сохранённые имена. Не открываем источник даже для миниатюры или значка. */
@Composable
internal fun RecoveryFilesSheet(state: WsDialog.RecoveryFiles, record: RecoveryNotice?, back: () -> Unit) {
    GlassSheet(
        title = "Состав операции", subtitle = record?.title, onDismiss = back,
        leading = { Icon(GlassIcons.List, null, tint = GlassColors.Aqua) },
    ) {
        val files = state.files
        val remote = LocalRemoteNav.current
        val focus = remember { FocusRequester() }
        if (remote) LaunchedEffect(state.id) { focus.requestFocus() }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val count = if (record != null && files != null) objectsLabel(files.size.toLong()) else ""
            Text(count, Modifier.weight(1f), fontSize = 14.sp, color = GlassColors.TextMid)
            Box(Modifier.focusRequester(focus)) { DialogButton("К операциям", back, tint = GlassColors.Aqua) }
        }
        when {
            record == null -> Text("Запись больше недоступна", color = GlassColors.TextMid)
            state.error != null -> Text(state.error, color = GlassColors.Amber)
            files == null -> ThinProgress(null)
            else -> {
                if (record.action == RecoveryAction.COPY_MISSING) {
                    Text("Куда · ${record.folder}", Modifier.padding(bottom = Spacing.s), color = GlassColors.TextMid, fontSize = 13.sp)
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                    itemsIndexed(files) { index, file -> RecoveryFileRow(index, file, remote) }
                }
            }
        }
    }
}

@Composable
private fun RecoveryFileRow(index: Int, file: RecoveryFile, remote: Boolean) {
    val shape = RoundedCornerShape(Radius.m)
    Row(
        Modifier.fillMaxWidth().then(if (remote) Modifier.focusRing(shape).focusable() else Modifier)
            .mutedCard(shape).padding(horizontal = Spacing.s, vertical = Spacing.m),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Text((index + 1).toString(), color = GlassColors.Aqua, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        SelectionContainer(Modifier.weight(1f)) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(Paths.name(file.source), fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold)
                if (file.source.startsWith('/')) {
                    Text(Paths.parent(file.source).orEmpty(), fontSize = 12.sp, lineHeight = 16.sp, color = GlassColors.TextMid)
                }
                file.newName?.let { Text("Новое имя · $it", fontSize = 14.sp, lineHeight = 18.sp) }
                file.temporaryName?.let {
                    Text("Скрытое имя · $it", fontSize = 13.sp, lineHeight = 17.sp, color = GlassColors.TextMid)
                }
            }
        }
    }
}

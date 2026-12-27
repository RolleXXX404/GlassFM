package app.glassfm.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.SectionLabel
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.mutedCard
import app.glassfm.core.fs.RecoveryNotice
import app.glassfm.core.model.formatDate

private const val PAGE_SIZE = 5

@Composable
internal fun RecoveryList(records: List<RecoveryNotice>, onAction: (WsAction) -> Unit, focusFirst: Boolean) {
    var limit by remember { mutableIntStateOf(PAGE_SIZE) }
    val initialId = remember { records.firstOrNull()?.id.takeIf { focusFirst } }
    val remote = LocalRemoteNav.current
    SectionLabel("Незавершённые · ${records.size}")
    records.take(limit).forEach { record ->
        key(record.id) { RecoveryCard(record, onAction, focusFolder = remote && initialId == record.id) }
    }
    if (limit < records.size) {
        DialogButton("Показать ещё · ${minOf(PAGE_SIZE, records.size - limit)}", { limit += PAGE_SIZE }, tint = GlassColors.Aqua)
    }
}

@Composable
private fun RecoveryCard(record: RecoveryNotice, onAction: (WsAction) -> Unit, focusFolder: Boolean) {
    var confirming by remember(record.busy) { mutableStateOf(false) }
    val first = remember { FocusRequester() }
    if (focusFolder && !record.busy && (record.folder != null || record.hasFileList)) {
        LaunchedEffect(first) { first.requestFocus() }
    }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Spacing.xs).mutedCard().padding(Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.s),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            Icon(
                if (record.action == null) GlassIcons.Warning else GlassIcons.Restore,
                null, Modifier.size(21.dp), tint = if (record.action == null) GlassColors.Amber else GlassColors.Aqua,
            )
            Column(Modifier.weight(1f)) {
                SelectionContainer { Text(record.title, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.SemiBold) }
                if (record.createdMs > 0) Text(formatDate(record.createdMs), fontSize = 12.sp, color = GlassColors.TextLow)
            }
            GlassIconButton(
                GlassIcons.Close, "Убрать запись из журнала", { confirming = true },
                enabled = !record.busy, tint = GlassColors.TextMid,
            )
        }
        SelectionContainer {
            Text(record.detail, fontSize = 14.sp, lineHeight = 19.sp, color = GlassColors.TextMid)
        }
        record.folder?.let { folder ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Icon(GlassIcons.Folder, null, Modifier.size(16.dp), tint = GlassColors.TextMid)
                Text(folder, fontSize = 12.sp, lineHeight = 16.sp, color = GlassColors.TextMid, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            }
        }
        if (record.hasFileList && !record.busy) {
            GlassChip(
                "Показать состав", false, { onAction(WsAction.ShowRecoveryFiles(record.id)) },
                modifier = if (record.folder == null) Modifier.focusRequester(first) else Modifier, icon = GlassIcons.List,
            )
        }
        if (record.busy) {
            Text("Восстановление запрошено", color = GlassColors.Aqua, fontSize = 13.sp)
        } else if (record.folder != null || record.action != null) {
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs),
            ) {
                if (record.folder != null) {
                    Box(Modifier.focusRequester(first)) {
                        DialogButton("Открыть папку", { onAction(WsAction.OpenRecoveryFolder(record.id)) })
                    }
                }
                record.action?.let {
                    DialogButton(it.label, { onAction(WsAction.RecoverOperation(record.id)) }, accent = true)
                }
            }
        }
    }
    if (confirming) {
        val cancel = { confirming = false }
        GlassDialog(
            title = "Убрать запись из журнала?",
            onDismiss = cancel,
            dismiss = {
                val focus = remember { FocusRequester() }
                if (LocalRemoteNav.current) LaunchedEffect(record.id) { focus.requestFocus() }
                Box(Modifier.focusRequester(focus)) { DialogButton("Отмена", cancel) }
            },
            confirm = {
                DialogButton("Убрать запись", {
                    confirming = false
                    onAction(WsAction.ForgetRecovery(record.id))
                }, danger = true)
            },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                Text(record.title, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.MiddleEllipsis)
                Text("Файлы останутся на месте. После удаления записи продолжить эту задачу через журнал уже не получится.", color = GlassColors.TextMid)
            }
        }
    }
}

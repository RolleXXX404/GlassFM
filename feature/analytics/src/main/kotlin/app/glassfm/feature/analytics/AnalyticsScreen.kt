package app.glassfm.feature.analytics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.BackHeading
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.FolderArt
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.PageArt
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.SectionLabel
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.fadeSlideIn
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.icon
import app.glassfm.core.designsystem.loadingSpinner
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.StorageAnalysis
import app.glassfm.core.model.VolumeKind
import app.glassfm.core.model.extensionOf
import app.glassfm.core.model.formatBytes
import kotlin.math.roundToInt

private const val CHILD_PREVIEW = 60
private data class Segment(val label: String, val bytes: Long, val color: Color, val icon: ImageVector)

sealed interface AnalyticsAction {
    data object Back : AnalyticsAction
    data object Refresh : AnalyticsAction
    data class Drill(val path: String) : AnalyticsAction
    data class SelectVolume(val path: String) : AnalyticsAction
    data class OpenFolder(val path: String) : AnalyticsAction
    data class ShowFile(val path: String) : AnalyticsAction
}

@Composable
fun AnalyticsScreen(state: AnalyticsState, onAction: (AnalyticsAction) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        BackHeading(
            if (state.isVolumeRoot) "Хранилище" else Paths.name(state.root),
            { onAction(AnalyticsAction.Back) }, state.root,
        ) {
            GlassIconButton(GlassIcons.Folder, "Открыть в проводнике", { onAction(AnalyticsAction.OpenFolder(state.root)) })
            GlassIconButton(GlassIcons.Refresh, "Обновить", { onAction(AnalyticsAction.Refresh) }, enabled = !state.loading)
        }
        if (state.volumes.size > 1) {
            Row(
                Modifier.widthIn(max = 900.dp).fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.l, vertical = Spacing.xs),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            ) {
                state.volumes.forEach { v ->
                    val icon = when (v.kind) {
                        VolumeKind.INTERNAL -> GlassIcons.Phone
                        VolumeKind.SD_CARD -> GlassIcons.SdCard
                        VolumeKind.USB -> GlassIcons.Usb
                        VolumeKind.ROOT -> GlassIcons.Drive
                    }
                    GlassChip(v.label, state.volume?.path == v.path, { onAction(AnalyticsAction.SelectVolume(v.path)) }, icon = icon)
                }
            }
        }
        val analysis = state.analysis
        when {
            analysis == null && state.loading -> Column(
                Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.size(48.dp).loadingSpinner())
                Spacer(Modifier.height(Spacing.l))
                Text("Подсчитываем размеры папок…", color = GlassColors.TextMid)
            }
            state.error != null || analysis == null -> Column(
                Modifier.fillMaxSize().padding(Spacing.xl), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.m, Alignment.CenterVertically),
            ) {
                Icon(GlassIcons.Warning, null, Modifier.size(36.dp), tint = GlassColors.Amber)
                Text(state.error ?: "Нет данных", textAlign = TextAlign.Center)
                DialogButton("Повторить", { onAction(AnalyticsAction.Refresh) }, accent = true)
            }
            else -> key(state.root) { Content(state, analysis, onAction) }
        }
    }
}

@Composable
private fun Content(state: AnalyticsState, analysis: StorageAnalysis, onAction: (AnalyticsAction) -> Unit) {
    val volume = state.volume?.takeIf { state.isVolumeRoot && it.totalBytes > 0 }
    val parts = buildList {
        analysis.bytesByCategory.entries.sortedByDescending { it.value }.forEach { (category, bytes) ->
            if (bytes > 0) add(Segment(category.label, bytes, GlassColors.category(category), category.icon))
        }
        if (volume != null) {
            val hidden = volume.usedBytes - analysis.scannedBytes
            if (hidden > 0) add(Segment("Система и недоступное", hidden, GlassColors.System, GlassIcons.Lock))
            add(Segment("Свободно", volume.freeBytes, GlassColors.Free, GlassIcons.Drive))
        }
    }
    // Rust и Kotlin возвращают прямых потомков по убыванию размера.
    val children = analysis.children
    val biggest = children.firstOrNull()?.bytes?.coerceAtLeast(1L) ?: 1L
    var expanded by rememberSaveable(state.root) { mutableStateOf(false) }
    val visible = if (expanded) children.size else minOf(CHILD_PREVIEW, children.size)
    LazyColumn(
        Modifier.widthIn(max = 900.dp).fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = Spacing.l, vertical = Spacing.m),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
    ) {
        item {
            BoxWithConstraints(Modifier.fillMaxWidth().fadeSlideIn()) {
                if (maxWidth > 680.dp * LocalDensity.current.fontScale) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        Overview(state, analysis, parts, Modifier.weight(0.43f))
                        Breakdown(parts, Modifier.weight(0.57f))
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                        Overview(state, analysis, parts, Modifier.fillMaxWidth())
                        Breakdown(parts, Modifier.fillMaxWidth())
                    }
                }
            }
        }
        if (children.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel("Что занимает место", Modifier.weight(1f))
                    if (children.size > CHILD_PREVIEW) {
                        DialogButton(if (expanded) "Свернуть" else "Все (${children.size})", { expanded = !expanded }, tint = GlassColors.Aqua)
                    }
                }
            }
            items(visible, key = { "child:" + children[it].path }) { index ->
                val entry = children[index]
                StorageRow(entry, entry.bytes.toFloat() / biggest) {
                    onAction(if (entry.isDirectory) AnalyticsAction.Drill(entry.path) else AnalyticsAction.ShowFile(entry.path))
                }
            }
            if (visible < children.size) {
                item(key = "more") {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        DialogButton("Показать ещё ${children.size - visible}", { expanded = true }, tint = GlassColors.Aqua)
                    }
                }
            }
        }
        if (analysis.largestFiles.isNotEmpty()) {
            item { SectionLabel("Крупные файлы") }
            items(analysis.largestFiles, key = { "top:" + it.path }) { entry ->
                StorageRow(entry, null) { onAction(AnalyticsAction.ShowFile(entry.path)) }
            }
        }
        item {
            Text(
                "Файлов ${analysis.fileCount}  ·  Папок ${analysis.dirCount}  ·  ${analysis.engine}",
                Modifier.padding(top = Spacing.s, bottom = Spacing.xl), color = GlassColors.TextMid, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Overview(state: AnalyticsState, analysis: StorageAnalysis, parts: List<Segment>, modifier: Modifier) {
    val v = state.volume?.takeIf { state.isVolumeRoot && it.totalBytes > 0 }
    BoxWithConstraints(
        modifier.glass(RoundedCornerShape(Radius.xl), fill = 0.1f, glow = true, scrim = 0.32f).padding(Spacing.l),
    ) {
        val stacked = maxWidth < 275.dp * LocalDensity.current.fontScale
        val diameter = if (stacked) 164.dp else minOf(150.dp, maxWidth * 0.41f)
        val chart = @Composable {
            Box(Modifier.size(diameter), contentAlignment = Alignment.Center) {
                Donut(parts, Modifier.matchParentSize())
                if (v == null) FolderArt(diameter * 0.43f) else {
                    val percentage = (v.usedBytes.toDouble() / v.totalBytes * 100).roundToInt().coerceIn(0, 100)
                    Text("$percentage%", fontSize = 21.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
        val metrics = @Composable {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Text(if (v != null) "Занято" else "Размер папки", color = GlassColors.TextMid, fontSize = 13.sp)
                Text(formatBytes(v?.usedBytes ?: analysis.scannedBytes), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                if (v != null) {
                    Text("из ${formatBytes(v.totalBytes)}", fontSize = 13.sp, color = GlassColors.TextMid)
                    Spacer(Modifier.height(Spacing.xs))
                    Text("Свободно ${formatBytes(v.freeBytes)}", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = GlassColors.Aqua)
                } else {
                    Text("Файлов ${analysis.fileCount}", fontSize = 14.sp, color = GlassColors.TextMid)
                    Text("Папок ${analysis.dirCount}", fontSize = 14.sp, color = GlassColors.TextMid)
                }
                if (state.loading) ThinProgress(null)
            }
        }
        if (stacked) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(Spacing.m)) {
                chart()
                metrics()
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.xl)) {
                chart()
                metrics()
            }
        }
    }
}

@Composable
private fun Donut(parts: List<Segment>, modifier: Modifier) {
    val progress = remember { Animatable(0f) }
    // Подсчёт и запрос места на диске не одновременны. Нормируем углы по тому же
    // набору, который показан в легенде, чтобы дуги не перекрылись при изменении диска.
    val sum = parts.sumOf { it.bytes.toDouble() }
    LaunchedEffect(parts.map { it.bytes }) {
        progress.snapTo(0f)
        progress.animateTo(1f, tween(570))
    }
    Canvas(modifier) {
        val width = size.minDimension * 0.115f
        val side = size.minDimension - width
        val at = Offset(width / 2f, width / 2f)
        val stroke = Stroke(width)
        drawCircle(GlassColors.Line, side / 2f, style = stroke)
        if (sum <= 0) return@Canvas
        var start = -90f
        parts.forEach { part ->
            val sweep = (360.0 * part.bytes / sum).toFloat() * progress.value
            val gap = if (parts.size == 1) 0f else minOf(2.2f, sweep * 0.2f)
            if (sweep > 0f) drawArc(part.color, start + gap / 2, sweep - gap, false, at, Size(side, side), style = stroke)
            start += sweep
        }
    }
}

@Composable
private fun Breakdown(parts: List<Segment>, modifier: Modifier) {
    if (parts.isEmpty()) return
    val total = parts.sumOf { it.bytes.toDouble() }.coerceAtLeast(1.0)
    Column(
        modifier.glass(RoundedCornerShape(Radius.xl), fill = 0.075f, scrim = 0.27f)
            .padding(horizontal = Spacing.l, vertical = Spacing.s),
    ) {
        parts.forEach { part ->
            val ink = if (part.color == GlassColors.Free || part.color == GlassColors.System) GlassColors.TextMid else part.color
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Box(Modifier.size(32.dp).background(ink.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(part.icon, null, Modifier.size(19.dp), tint = ink)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                        Text(part.label, Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(formatBytes(part.bytes), fontSize = 13.sp, color = GlassColors.TextMid)
                    }
                    ThinProgress((part.bytes / total).toFloat(), Modifier.height(3.dp), color = ink)
                }
            }
        }
    }
}

@Composable
private fun StorageRow(entry: SizedEntry, fraction: Float?, onClick: () -> Unit) {
    val shape = RoundedCornerShape(Radius.m)
    Row(
        Modifier.fillMaxWidth().focusRing(shape).clip(shape).clickable(onClick = onClick)
            .heightIn(min = 56.dp).padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.m),
    ) {
        if (entry.isDirectory) {
            FolderArt(36.dp)
        } else {
            val ext = extensionOf(entry.name)
            val category = FileCategory.fromExtension(ext)
            PageArt(36.dp, GlassColors.category(category), category.icon, ext)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            Text(entry.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontSize = 15.sp)
            if (fraction != null) {
                ThinProgress(fraction, Modifier.height(3.dp), color = GlassColors.Aqua)
                if (entry.isDirectory) Text("Файлов ${entry.files}", fontSize = 12.sp, color = GlassColors.TextMid)
            } else {
                Text(Paths.parent(entry.path).orEmpty(), maxLines = 1, overflow = TextOverflow.StartEllipsis, fontSize = 12.sp, color = GlassColors.TextMid)
            }
        }
        Text(formatBytes(entry.bytes), fontSize = 13.sp, color = GlassColors.TextHigh)
        Icon(GlassIcons.Chevron, null, Modifier.size(16.dp), tint = GlassColors.TextLow)
    }
}

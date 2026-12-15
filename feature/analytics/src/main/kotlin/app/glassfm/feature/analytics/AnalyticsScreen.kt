package app.glassfm.feature.analytics

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.SectionLabel
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThinProgress
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.formatBytes

private data class Segment(val label: String, val bytes: Long, val color: Color)

sealed interface AnalyticsAction {
    data object Back : AnalyticsAction
    data object Refresh : AnalyticsAction
    data class Drill(val path: String) : AnalyticsAction
    data class SelectVolume(val path: String) : AnalyticsAction
    /** Открыть папку в проводнике. */
    data class OpenFolder(val path: String) : AnalyticsAction
    /** Показать файл в его папке. */
    data class ShowFile(val path: String) : AnalyticsAction
}

@Composable
fun AnalyticsScreen(state: AnalyticsState, onAction: (AnalyticsAction) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.m, vertical = Spacing.xs)
                .glass(RoundedCornerShape(Radius.xl), fill = 0.12f).padding(horizontal = Spacing.xs, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(GlassIcons.Back, "Назад", { onAction(AnalyticsAction.Back) })
            Column(Modifier.weight(1f)) {
                Text(if (state.isVolumeRoot) "Хранилище" else Paths.name(state.root), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(state.root, fontSize = 11.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.StartEllipsis)
            }
            GlassIconButton(GlassIcons.Folder, "Открыть в проводнике", { onAction(AnalyticsAction.OpenFolder(state.root)) })
            GlassIconButton(GlassIcons.Refresh, "Обновить", { onAction(AnalyticsAction.Refresh) })
        }
        if (state.volumes.size > 1) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.m), horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                state.volumes.forEach { v -> GlassChip(v.label, state.volume?.path == v.path, { onAction(AnalyticsAction.SelectVolume(v.path)) }) }
            }
        }
        val analysis = state.analysis
        when {
            analysis == null && state.loading -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CircularProgressIndicator(color = GlassColors.Aqua)
                Spacer(Modifier.height(Spacing.m))
                Text("Обход папок…", color = GlassColors.TextMid)
            }
            state.error != null || analysis == null -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text(state.error ?: "Нет данных", color = GlassColors.TextMid)
            }
            else -> Content(state, analysis, onAction)
        }
    }
}

@Composable
private fun Content(state: AnalyticsState, analysis: app.glassfm.core.model.StorageAnalysis, onAction: (AnalyticsAction) -> Unit) {
    val volume = state.volume
    val cats = analysis.bytesByCategory.entries.filter { it.value > 0 }.sortedByDescending { it.value }
    val segments = buildList {
        cats.forEach { add(Segment(it.key.label, it.value, GlassColors.category(it.key))) }
        if (state.isVolumeRoot && volume != null) {
            val system = (volume.usedBytes - analysis.scannedBytes).coerceAtLeast(0)
            if (system > 0) add(Segment("Система и недоступное", system, GlassColors.System))
            add(Segment("Свободно", volume.freeBytes, GlassColors.Free))
        }
    }
    val total = if (state.isVolumeRoot && volume != null) volume.totalBytes else analysis.scannedBytes
    val biggestChild = analysis.children.maxOfOrNull { it.bytes }?.coerceAtLeast(1) ?: 1
    LazyColumn(contentPadding = PaddingValues(Spacing.m), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        item {
            Box(Modifier.fillMaxWidth().padding(vertical = Spacing.l), contentAlignment = Alignment.Center) {
                Donut(segments, total, Modifier.fillMaxWidth(0.68f).aspectRatio(1f))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    if (state.isVolumeRoot && volume != null) {
                        Text(formatBytes(volume.usedBytes), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("занято из ${formatBytes(volume.totalBytes)}", color = GlassColors.TextMid, fontSize = 13.sp)
                    } else {
                        Text(formatBytes(analysis.scannedBytes), fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("в этой папке", color = GlassColors.TextMid, fontSize = 13.sp)
                    }
                    if (state.loading) Text("обновляется…", color = GlassColors.TextLow, fontSize = 11.sp)
                }
            }
        }
        items(segments, key = { "seg:" + it.label }) { s -> LegendRow(s, total) }
        if (analysis.children.isNotEmpty()) {
            item { SectionLabel("Что занимает место") }
            items(analysis.children.take(60), key = { "child:" + it.path }) { c ->
                ChildRow(c, biggestChild) {
                    if (c.isDirectory) onAction(AnalyticsAction.Drill(c.path)) else onAction(AnalyticsAction.ShowFile(c.path))
                }
            }
        }
        if (analysis.largestFiles.isNotEmpty()) {
            item { SectionLabel("Крупные файлы") }
            items(analysis.largestFiles, key = { "top:" + it.path }) { f -> FileRow(f) { onAction(AnalyticsAction.ShowFile(f.path)) } }
        }
        item {
            Text(
                "Файлов: ${analysis.fileCount} · папок: ${analysis.dirCount} · движок: ${analysis.engine}",
                Modifier.padding(top = Spacing.s, bottom = Spacing.xl), color = GlassColors.TextMid, fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun Donut(segments: List<Segment>, total: Long, modifier: Modifier) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(segments) {
        progress.snapTo(0f)
        progress.animateTo(1f, spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessLow))
    }
    Canvas(modifier) {
        val stroke = size.minDimension * 0.13f
        val d = size.minDimension - stroke
        val topLeft = Offset((size.width - d) / 2f, (size.height - d) / 2f)
        var start = -90f
        segments.forEach { s ->
            val sweep = if (total > 0) 360f * (s.bytes.toFloat() / total) * progress.value else 0f
            if (sweep > 0.5f) {
                drawArc(s.color, start, (sweep - 1.2f).coerceAtLeast(0.1f), false, topLeft, Size(d, d), style = Stroke(stroke, cap = StrokeCap.Butt))
            }
            start += sweep
        }
    }
}

@Composable
private fun LegendRow(s: Segment, total: Long) {
    val share = if (total > 0) (s.bytes.toFloat() / total).coerceIn(0f, 1f) else 0f
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(Radius.l), fill = 0.08f).padding(Spacing.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
            Text(s.label, Modifier.weight(1f).padding(start = 10.dp))
            Text(formatBytes(s.bytes), color = GlassColors.TextMid, fontSize = 13.sp)
        }
        Spacer(Modifier.height(Spacing.s))
        ThinProgress(share.coerceAtLeast(0.01f), color = s.color)
    }
}

@Composable
private fun ChildRow(c: SizedEntry, biggest: Long, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().focusRing(RoundedCornerShape(Radius.m)).clip(RoundedCornerShape(Radius.m)).clickable(onClick = onClick).padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (c.isDirectory) GlassIcons.Folder else GlassIcons.File, null, Modifier.size(20.dp), tint = if (c.isDirectory) GlassColors.Amber else GlassColors.TextMid)
        Column(Modifier.weight(1f).padding(horizontal = Spacing.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(c.name, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontSize = 14.sp)
                Text(formatBytes(c.bytes), fontSize = 13.sp, color = GlassColors.TextMid)
            }
            Spacer(Modifier.height(4.dp))
            ThinProgress((c.bytes.toFloat() / biggest).coerceIn(0.01f, 1f), color = GlassColors.Violet)
            if (c.isDirectory) Text("файлов: ${c.files}", fontSize = 11.sp, color = GlassColors.TextLow)
        }
        if (c.isDirectory) Icon(GlassIcons.Chevron, null, Modifier.size(16.dp), tint = GlassColors.TextLow)
    }
}

@Composable
private fun FileRow(f: SizedEntry, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().focusRing(RoundedCornerShape(Radius.m)).clip(RoundedCornerShape(Radius.m)).clickable(onClick = onClick).padding(horizontal = Spacing.s, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val color = GlassColors.category(FileCategory.fromExtension(app.glassfm.core.model.extensionOf(f.name)))
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Column(Modifier.weight(1f).padding(horizontal = Spacing.m)) {
            Text(f.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontSize = 14.sp)
            Text(Paths.parent(f.path) ?: "", maxLines = 1, overflow = TextOverflow.StartEllipsis, fontSize = 11.sp, color = GlassColors.TextLow)
        }
        Text(formatBytes(f.bytes), fontSize = 13.sp, color = GlassColors.TextMid, modifier = Modifier.width(76.dp))
    }
}

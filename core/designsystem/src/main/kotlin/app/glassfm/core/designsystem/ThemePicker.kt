package app.glassfm.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.model.ThemeMode

/** Выбор темы карточками-миниатюрами: каждая нарисована своей палитрой, «как в системе» — пополам. */
@Composable
fun ThemePicker(selected: ThemeMode, onSelect: (ThemeMode) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        ThemeMode.entries.forEach { mode ->
            ThemeCard(mode, mode == selected, { onSelect(mode) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ThemeCard(mode: ThemeMode, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val ring by animateFloatAsState(if (selected) 1f else 0f, GlassMotion.spring(), label = "ring")
    val shape = RoundedCornerShape(Radius.m)
    Column(modifier.focusRing(shape).clip(shape).selectable(selected, role = Role.RadioButton, onClick = onClick).padding(Spacing.xxs), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.94f)) {
            Canvas(
                Modifier.matchParentSize().clip(shape)
                    .border(1.dp + 1.5.dp * ring.coerceIn(0f, 1f), GlassColors.Aqua.copy(alpha = 0.20f + 0.80f * ring.coerceIn(0f, 1f)), shape),
            ) {
                when (mode) {
                    ThemeMode.DARK -> scene(GlassPalette.Dark)
                    ThemeMode.LIGHT -> scene(GlassPalette.Light)
                    ThemeMode.SYSTEM -> {
                        scene(GlassPalette.Light)
                        val half = Path().apply {
                            moveTo(size.width, 0f)
                            lineTo(size.width, size.height)
                            lineTo(0f, size.height)
                            close()
                        }
                        clipPath(half) { scene(GlassPalette.Dark) }
                    }
                }
            }
            if (ring > 0.01f) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(20.dp).scale(ring).clip(CircleShape)
                        .border(1.5.dp, GlassColors.OnAccent.copy(alpha = 0.9f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.matchParentSize()) { drawCircle(GlassColors.Aqua) }
                    Icon(GlassIcons.Done, null, Modifier.size(13.dp), tint = GlassColors.OnAccent)
                }
            }
        }
        Text(
            if (mode == ThemeMode.SYSTEM) "Авто" else mode.label,
            Modifier.padding(top = Spacing.s),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) GlassColors.Aqua else GlassColors.TextMid,
            textAlign = TextAlign.Center,
            maxLines = 2,
        )
    }
}

/** Эскиз текущей компоновки — шапка, общая поверхность списка и нижняя панель. */
private fun DrawScope.scene(p: GlassPalette) {
    val w = size.width
    val h = size.height
    val unit = minOf(w, h)
    val pad = w * 0.10f
    val surface = p.glass.copy(alpha = if (p.isDark) 0.16f else 0.72f)
    val text = p.textHigh.copy(alpha = 0.85f)
    fun bar(x: Float, y: Float, width: Float, height: Float, color: Color, radius: Float = height / 2) {
        drawRoundRect(color, Offset(x, y), Size(width, height), CornerRadius(radius))
    }
    drawRect(Brush.verticalGradient(listOf(p.ink, p.inkDeep)))
    drawRect(Brush.radialGradient(listOf(p.blobA, Color.Transparent), Offset(w * 0.05f, h * 0.08f), w))
    drawRect(Brush.radialGradient(listOf(p.blobB, Color.Transparent), Offset(w, h * 0.80f), w))
    val light = Path().apply {
        moveTo(0f, h * 0.54f)
        cubicTo(w * 0.31f, h * 0.14f, w * 0.67f, h * 0.46f, w, 0f)
        lineTo(0f, 0f)
        close()
    }
    drawPath(light, surface.copy(alpha = 0.14f))
    drawCircle(surface, unit * 0.065f, Offset(pad + unit * 0.065f, h * 0.15f))
    bar(pad + unit * 0.18f, h * 0.12f, w * 0.35f, h * 0.05f, text)
    bar(pad, h * 0.25f, w - 2 * pad, h * 0.49f, surface, unit * 0.10f)
    repeat(3) { i ->
        val y = h * (0.31f + i * 0.14f)
        val c = if (i == 0) p.folderBottom else p.categories[i]
        bar(pad * 1.6f, y, unit * 0.12f, h * 0.096f, c, unit * 0.024f)
        bar(pad * 1.6f + unit * 0.17f, y + h * 0.01f, w * (0.33f - i * 0.05f), h * 0.035f, text)
        bar(pad * 1.6f + unit * 0.17f, y + h * 0.068f, w * 0.2f, h * 0.02f, p.textMid)
    }
    bar(pad, h * 0.8f, w * 0.60f, h * 0.12f, surface)
    drawCircle(p.aqua, unit * 0.069f, Offset(w * 0.83f, h * 0.86f))
}

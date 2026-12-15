package app.glassfm.core.designsystem

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.model.ThemeMode

/** Выбор темы карточками-миниатюрами: каждая нарисована своей палитрой, «как в системе» — пополам. */
@Composable
fun ThemePicker(selected: ThemeMode, onSelect: (ThemeMode) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        ThemeMode.entries.forEach { mode ->
            ThemeCard(mode, mode == selected, { onSelect(mode) }, Modifier.weight(1f))
        }
    }
}

@Composable
private fun ThemeCard(mode: ThemeMode, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val ring by animateFloatAsState(if (selected) 1f else 0f, GlassMotion.spring(), label = "ring")
    val shape = RoundedCornerShape(Radius.m)
    Column(modifier.focusRing(shape).clip(shape).clickable(onClick = onClick).padding(Spacing.xs), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().aspectRatio(0.78f)) {
            Canvas(
                Modifier.matchParentSize().clip(shape)
                    .border(1.dp + 1.5.dp * ring, GlassColors.Aqua.copy(alpha = 0.25f + 0.75f * ring), shape),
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
            mode.label,
            Modifier.padding(top = Spacing.xs),
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) GlassColors.Aqua else GlassColors.TextMid,
            maxLines = 1,
        )
    }
}

/** Миниатюра экрана в палитре [p]: фон с пятнами, стеклянная плашка-заголовок, три строки-файла. */
private fun DrawScope.scene(p: GlassPalette) {
    val w = size.width
    val h = size.height
    drawRect(Brush.verticalGradient(listOf(p.ink, p.inkDeep)))
    drawCircle(Brush.radialGradient(listOf(p.blobA, Color.Transparent), Offset(w * 0.15f, h * 0.2f), w * 0.9f), w * 0.9f, Offset(w * 0.15f, h * 0.2f))
    drawCircle(Brush.radialGradient(listOf(p.blobB, Color.Transparent), Offset(w * 0.95f, h * 0.65f), w * 0.8f), w * 0.8f, Offset(w * 0.95f, h * 0.65f))
    drawCircle(Brush.radialGradient(listOf(p.blobC, Color.Transparent), Offset(w * 0.3f, h * 1.05f), w * 0.7f), w * 0.7f, Offset(w * 0.3f, h * 1.05f))
    val glass = p.glass.copy(alpha = (p.glassBase + 0.16f * p.glassGain).coerceIn(0f, 1f))
    val pad = w * 0.1f
    drawRoundRect(glass, Offset(pad, h * 0.08f), Size(w - pad * 2, h * 0.12f), CornerRadius(h * 0.06f))
    drawRoundRect(p.textHigh.copy(alpha = 0.7f), Offset(pad * 1.8f, h * 0.125f), Size(w * 0.36f, h * 0.03f), CornerRadius(h * 0.015f))
    for (i in 0 until 3) {
        val top = h * (0.27f + i * 0.17f)
        drawRoundRect(glass, Offset(pad, top), Size(w - pad * 2, h * 0.13f), CornerRadius(h * 0.04f))
        val icon = if (i == 0) p.folderBottom else p.categories[i]
        drawRoundRect(icon, Offset(pad * 1.6f, top + h * 0.03f), Size(h * 0.07f, h * 0.07f), CornerRadius(h * 0.02f))
        drawRoundRect(p.textHigh.copy(alpha = 0.75f), Offset(pad * 1.6f + h * 0.1f, top + h * 0.035f), Size(w * (0.38f - i * 0.06f), h * 0.025f), CornerRadius(h * 0.012f))
        drawRoundRect(p.textMid.copy(alpha = 0.45f), Offset(pad * 1.6f + h * 0.1f, top + h * 0.075f), Size(w * 0.24f, h * 0.02f), CornerRadius(h * 0.01f))
    }
    drawCircle(p.aqua, h * 0.055f, Offset(w - pad * 1.9f, h * 0.9f))
}

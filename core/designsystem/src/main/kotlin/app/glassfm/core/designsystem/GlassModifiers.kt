package app.glassfm.core.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp

/**
 * Матированное стекло. У материала три независимых слоя — подложка, рассеянный
 * свет и направленное отражение по контуру. На листах над текстом нужен [scrim].
 * Кисти пересоздаются при смене размера или палитры, а не на каждом кадре.
 */
@Composable
fun Modifier.glass(
    shape: Shape = RoundedCornerShape(Radius.l),
    fill: Float = 0.10f,
    border: Float = 0.26f,
    scrim: Float = 0f,
    glow: Boolean = false,
    palette: GlassPalette = GlassColors.palette,
): Modifier {
    val p = palette
    val tilt = LocalGlassTilt.current
    fun light(alpha: Float) = p.glass.copy(alpha = (p.glassBase + alpha * p.glassGain).coerceIn(0f, 1f))
    val high = if (p.isDark) border else (0.58f + border).coerceAtMost(1f)
    val low = if (p.isDark) border * 0.32f else border * 0.65f
    val rim = Brush.linearGradient(
        0f to p.edgeHi.copy(alpha = high),
        0.32f to p.edgeHi.copy(alpha = high * 0.42f),
        0.66f to p.edgeLo.copy(alpha = low * 0.65f),
        1f to p.edgeHi.copy(alpha = high * 0.65f),
    )
    val raised = if (glow || fill >= 0.12f) {
        shadow(if (glow) 10.dp else 6.dp, shape, clip = false, ambientColor = p.shadow, spotColor = p.shadow)
    } else this
    return raised
        .clip(shape)
        .drawWithCache {
            val frost = Brush.linearGradient(
                0f to light(fill + 0.045f),
                0.46f to light(fill * 0.78f),
                1f to light(fill * 0.48f),
                end = Offset(size.width * 0.6f, size.height),
            )
            val reflection = if (glow) Brush.radialGradient(
                listOf(p.edgeHi.copy(alpha = if (p.isDark) 0.12f else 0.35f), p.edgeHi.copy(alpha = 0f)),
                center = Offset(size.width * 0.22f, 0f),
                radius = size.width.coerceAtLeast(1f) * 0.65f,
            ) else null
            val moving = if (tilt == null) null else Reflection(size.width, p.edgeHi)
            val strength = when {
                p.isDark && (glow || fill >= 0.12f) -> 0.20f
                p.isDark -> 0.105f
                else -> 0.49f
            }
            onDrawBehind {
                if (scrim > 0f) drawRect(p.inkDeep.copy(alpha = scrim))
                drawRect(frost)
                if (reflection != null) drawRect(reflection)
                if (moving != null && tilt != null) with(moving) { drawLight(tilt.value, strength) }
            }
        }
        .border(1.dp, rim, shape)
}

fun Modifier.accentBorder(shape: Shape, active: Boolean): Modifier =
    if (active) border(1.5.dp, GlassColors.Aqua.copy(alpha = 0.88f), shape) else this

/** Плитка файла. Кромка выбора рисуется поверх материала, без повторного применения модификаторов. */
@Composable
fun Modifier.fileCard(
    shape: Shape = RoundedCornerShape(Radius.l),
    selected: Boolean = false,
    fill: Float = 0.09f,
): Modifier = glass(shape, fill, border = 0.24f, glow = selected)
    .then(if (selected) Modifier.background(GlassColors.Aqua.copy(alpha = 0.12f)) else Modifier)
    .accentBorder(shape, selected)

@Composable
fun Modifier.mutedCard(shape: Shape = RoundedCornerShape(Radius.m), fill: Float = 0.06f): Modifier =
    glass(shape, fill = fill, border = 0.14f)

/** Линза основного действия. В светлой теме акцент темнее, поэтому подпись остаётся белой. */
@Composable
fun Modifier.accentGlass(shape: Shape, palette: GlassPalette = GlassColors.palette): Modifier {
    val p = palette
    val tilt = LocalGlassTilt.current
    val gleam = if (p.isDark) 0.42f else 0.09f
    return shadow(7.dp, shape, clip = false, ambientColor = p.shadow, spotColor = p.shadow)
        .clip(shape)
        .background(p.aqua)
        .background(Brush.linearGradient(listOf(p.edgeHi.copy(alpha = gleam), Color.Transparent, p.inkDeep.copy(alpha = 0.10f))))
        .drawWithCache {
            val moving = if (tilt == null) null else Reflection(size.width, p.edgeHi)
            onDrawBehind {
                if (moving != null && tilt != null) with(moving) { drawLight(tilt.value, if (p.isDark) 0.45f else 0.20f) }
            }
        }
        .border(1.dp, Brush.linearGradient(listOf(p.edgeHi.copy(alpha = 0.75f), p.edgeHi.copy(alpha = 0.12f))), shape)
}

/**
 * Отражение скользит по верхней и нижней кромке. Сами кнопки неподвижны.
 * Кисть лежит в локальном начале координат, на каждом кадре достаточно сдвига холста.
 */
private class Reflection(width: Float, color: Color) {
    private val radius = (width * 0.48f).coerceAtLeast(1f)
    private val glow = Brush.radialGradient(
        listOf(color, color.copy(alpha = 0.32f), Color.Transparent),
        center = Offset.Zero,
        radius = radius,
    )

    fun DrawScope.drawLight(tilt: Offset, strength: Float) {
        if (tilt == Offset.Zero || size.isEmpty()) return
        val alpha = (tilt.getDistance() * 2.4f).coerceAtMost(1f)
        val x = size.width * (0.42f + tilt.x * 0.49f + tilt.y * 0.17f)
        val y = radius * tilt.y * 0.42f
        val line = 3.dp.toPx()
        translate(x, y) {
            drawCircle(glow, radius, Offset.Zero, alpha = alpha * strength)
            drawLine(glow, Offset(-radius, -y), Offset(radius, -y), line, alpha = alpha * 0.92f)
        }
        translate(size.width - x, size.height) {
            drawLine(glow, Offset(-radius, 0f), Offset(radius, 0f), line, alpha = alpha * 0.55f)
        }
    }
}

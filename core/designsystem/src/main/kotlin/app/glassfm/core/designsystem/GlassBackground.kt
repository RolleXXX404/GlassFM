package app.glassfm.core.designsystem

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/**
 * Свет за матовым стеклом. Две широкие изогнутые грани с полупрозрачной кромкой.
 * Движется целый слой фона. Пути и градиенты остаются в кеше, списки лежат отдельно.
 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier, animated: Boolean = true, content: @Composable BoxScope.() -> Unit) {
    Box(modifier.fillMaxSize()) {
        val drift = if (animated) rememberInfiniteTransition(label = "ambient")
            .animateFloat(-1f, 1f, infiniteRepeatable(tween(23_000, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "drift") else null
        Box(
            Modifier.matchParentSize()
                .graphicsLayer {
                    scaleX = 1.08f
                    scaleY = 1.08f
                    translationX = size.width * 0.032f * (drift?.value ?: 0f)
                    translationY = size.height * 0.024f * (drift?.value ?: 0f)
                }
                .drawWithCache {
                    val p = GlassColors.palette
                    val w = size.width
                    val h = size.height
                    val r = maxOf(w, h, 1f)
                    val base = Brush.verticalGradient(listOf(p.ink, p.inkDeep))
                    val lights = listOf(
                        Triple(p.blobB, Offset(w * 0.94f, h * 0.11f), r * 0.57f),
                        Triple(p.blobA, Offset(w * 0.23f, -h * 0.09f), r * 0.62f),
                        Triple(p.blobC, Offset(w * 1.08f, h * 0.93f), r * 0.68f),
                        Triple(p.blobA.copy(alpha = 0.30f), Offset(-w * 0.12f, h * 0.93f), r * 0.45f),
                    ).map { (color, center, radius) ->
                        Brush.radialGradient(listOf(color, color.copy(alpha = color.alpha * 0.48f), color.copy(alpha = 0f)), center, radius)
                    }
                    val ridge = Path().apply {
                        moveTo(-0.1f * w, h * 0.45f)
                        cubicTo(w * 0.20f, h * 0.06f, w * 0.82f, h * 0.30f, w * 1.07f, -h * 0.06f)
                        lineTo(w * 1.1f, h)
                        lineTo(-0.1f * w, h)
                        close()
                    }
                    val lower = Path().apply {
                        moveTo(-0.08f * w, h * 1.01f)
                        cubicTo(w * 0.24f, h * 0.77f, w * 0.76f, h * 1.05f, w * 1.08f, h * 0.57f)
                        lineTo(w * 1.1f, h * 1.1f)
                        lineTo(-0.1f * w, h * 1.1f)
                        close()
                    }
                    val reflection = Brush.linearGradient(
                        listOf(p.edgeHi.copy(alpha = if (p.isDark) 0.13f else 0.55f), p.edgeHi.copy(alpha = 0f)),
                        start = Offset(w * 0.60f, h * 0.04f),
                        end = Offset(w * 0.73f, h * 0.29f),
                    )
                    val shade = Brush.verticalGradient(
                        listOf(p.inkDeep.copy(alpha = if (p.isDark) 0.48f else 0.24f), p.inkDeep.copy(alpha = 0f)),
                        endY = h * 0.60f,
                    )
                    val edge = Brush.horizontalGradient(
                        listOf(p.edgeHi.copy(alpha = 0f), p.edgeHi.copy(alpha = if (p.isDark) 0.20f else 0.65f), p.edgeHi.copy(alpha = 0.04f)),
                    )
                    val bottom = Brush.verticalGradient(
                        listOf(p.blobB.copy(alpha = 0f), p.blobB.copy(alpha = 0.26f)),
                        startY = h * 0.58f,
                    )
                    val line = Stroke(1.dp.toPx())
                    onDrawBehind {
                        drawRect(base)
                        lights.forEach { drawRect(it) }
                        drawPath(ridge, shade)
                        drawPath(ridge, reflection)
                        drawPath(ridge, edge, style = line)
                        drawPath(lower, bottom)
                        drawPath(lower, edge, style = line)
                    }
                },
        )
        content()
    }
}

package app.glassfm.core.designsystem

import androidx.compose.animation.core.LinearEasing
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope

/**
 * Фон, за которым «живёт» стекло: три мягких радиальных пятна, медленно дрейфующих по своим
 * орбитам с разными периодами (рисунок не повторяется минутами). Цвета — из палитры темы.
 * Радиальные градиенты выглядят размыто на любом API — без Modifier.blur.
 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val transition = rememberInfiniteTransition(label = "bg")
    val a = transition.animateFloat(0f, 1f, infiniteRepeatable(tween(41_000, easing = LinearEasing), RepeatMode.Reverse), label = "a")
    val b = transition.animateFloat(0f, 1f, infiniteRepeatable(tween(29_000, easing = LinearEasing), RepeatMode.Reverse), label = "b")
    val c = transition.animateFloat(0f, 1f, infiniteRepeatable(tween(53_000, easing = LinearEasing), RepeatMode.Reverse), label = "c")
    Box(
        modifier
            .fillMaxSize()
            .drawBehind {
                val p = GlassColors.palette
                drawRect(Brush.verticalGradient(listOf(p.ink, p.inkDeep)))
                val w = size.width
                val h = size.height
                val r = maxOf(w, h) * 0.75f
                blob(Offset(w * (0.10f + 0.30f * a.value), h * (0.14f + 0.10f * b.value)), r, p.blobA)
                blob(Offset(w * (0.95f - 0.25f * b.value), h * (0.55f + 0.12f * c.value)), r * 0.9f, p.blobB)
                blob(Offset(w * (0.35f + 0.20f * c.value), h * (1.00f - 0.12f * a.value)), r * 0.8f, p.blobC)
            },
        content = content,
    )
}

private fun DrawScope.blob(center: Offset, radius: Float, color: Color) {
    drawCircle(
        brush = Brush.radialGradient(listOf(color, color.copy(alpha = color.alpha * 0.35f), Color.Transparent), center = center, radius = radius),
        radius = radius,
        center = center,
    )
}

package app.glassfm.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.CancellationException
import kotlin.math.hypot
import kotlin.math.max

/**
 * Смена темы волной: последний кадр старой темы снимается в картинку, под ней сразу включается
 * новая палитра, а картинку стирает растущий круг из точки последнего касания (там, где нажали
 * переключатель). По краю волны бежит светящееся кольцо цвета нового акцента.
 * Первый показ — без анимации.
 */
@Composable
internal fun ThemeReveal(dark: Boolean, content: @Composable (GlassPalette) -> Unit) {
    val target = if (dark) GlassPalette.Dark else GlassPalette.Light
    var shown by remember { mutableStateOf(target) }
    // Палитра — до детей: они читают её в этой же композиции. Сравнение — без подписки на чтение,
    // иначе запись тут же снова пометила бы эту функцию к перекомпоновке.
    if (Snapshot.withoutReadObservation { GlassColors.palette } !== shown) GlassColors.palette = shown

    val layer = rememberGraphicsLayer()
    var snapshot by remember { mutableStateOf<ImageBitmap?>(null) }
    val wave = remember { Animatable(1f) }
    val origin = remember { floatArrayOf(Float.NaN, Float.NaN) }

    var center by remember { mutableStateOf(Offset.Unspecified) }

    LaunchedEffect(target) {
        if (target === shown) return@LaunchedEffect
        center = Offset(origin[0], origin[1])
        snapshot = try {
            layer.toImageBitmap()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Например, при пересоздании окна слой может быть уже освобождён.
            null
        }
        wave.snapTo(0f)
        shown = target
        if (snapshot != null) wave.animateTo(1f, tween(720, easing = CubicBezierEasing(0.3f, 0f, 0.15f, 1f)))
        snapshot = null
        wave.snapTo(1f)
    }

    Box(
        Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    origin[0] = down.position.x
                    origin[1] = down.position.y
                }
            }
            .drawWithContent {
                layer.record { this@drawWithContent.drawContent() }
                drawLayer(layer)
                val old = snapshot ?: return@drawWithContent
                val w = size.width
                val h = size.height
                val o = if (center == Offset.Unspecified) Offset(w / 2f, h / 2f) else center
                val far = hypot(max(o.x, w - o.x), max(o.y, h - o.y))
                val r = far * wave.value
                val hole = Path().apply {
                    fillType = PathFillType.EvenOdd
                    addRect(Rect(0f, 0f, w, h))
                    addOval(Rect(o, r))
                }
                clipPath(hole) { drawImage(old) }
                // Светящаяся кромка волны: широкий мягкий ореол и тонкая яркая линия.
                val fade = 1f - wave.value
                val glow = GlassColors.Aqua
                drawCircle(
                    Brush.radialGradient(
                        0f to Color.Transparent,
                        ((r - 48f).coerceAtLeast(0f) / (r + 48f).coerceAtLeast(1f)) to Color.Transparent,
                        (r / (r + 48f).coerceAtLeast(1f)) to glow.copy(alpha = 0.35f * fade),
                        1f to Color.Transparent,
                        center = o,
                        radius = (r + 48f).coerceAtLeast(1f),
                    ),
                    radius = (r + 48f).coerceAtLeast(1f),
                    center = o,
                )
                drawCircle(glow.copy(alpha = 0.8f * fade), radius = r, center = o, style = Stroke(width = 3f))
            },
    ) {
        content(shown)
    }
}

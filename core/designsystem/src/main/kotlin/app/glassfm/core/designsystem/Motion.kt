package app.glassfm.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/*
 * Движение Glass FM: всё — на слое отрисовки (graphicsLayer, drawWithContent), без
 * перекомпоновки на каждом кадре; длинные эффекты ограничены первыми элементами экрана.
 */

/**
 * Появление содержимого: [key] меняется при входе в новое место. Пока [open] — элементы,
 * появляющиеся на экране, въезжают каскадом; через [CASCADE_WINDOW_MS] по часам кадров окно
 * закрывается (см. [AppearWindow]), и прокрутка дальше ничего не анимирует.
 */
@Stable
class Appear(val key: Long) {
    var open: Boolean = true
        internal set
}

private const val CASCADE_WINDOW_MS = 450L

/** Держит окно каскада открытым первые [CASCADE_WINDOW_MS] — по часам кадров, а не по стене. */
@Composable
fun AppearWindow(appear: Appear) {
    LaunchedEffect(appear) {
        awaitFrameTime(CASCADE_WINDOW_MS)
        appear.open = false
    }
}

/** Ждёт [ms] по часам кадров: на стенде и в тестах время кадров — своё, не настенное. */
suspend fun awaitFrameTime(ms: Long) {
    if (ms <= 0) return
    val start = withFrameNanos { it }
    while (withFrameNanos { it } - start < ms * 1_000_000L) Unit
}

/**
 * Каскад: элементы въезжают снизу с лёгким увеличением и проявлением, один за другим с шагом
 * [stepMs]. Только сразу после входа в место и только для первых [limit] — при прокрутке
 * позже ничего не анимируется.
 */
@Composable
fun Modifier.cascadeIn(appear: Appear?, index: Int, stepMs: Long = 24, limit: Int = 36): Modifier {
    if (appear == null) return this
    val fresh = remember(appear) { index < limit && appear.open }
    val p = remember(appear) { Animatable(if (fresh) 0f else 1f) }
    LaunchedEffect(appear) {
        if (fresh && p.value < 1f) {
            awaitFrameTime(index.coerceAtMost(limit) * stepMs)
            p.animateTo(1f, spring(dampingRatio = 0.74f, stiffness = 340f))
        }
    }
    return graphicsLayer {
        val v = p.value
        alpha = v.coerceIn(0f, 1f)
        translationY = (1f - v) * 26.dp.toPx()
        val s = 0.9f + 0.1f * v
        scaleX = s
        scaleY = s
    }
}

/** Нажатие: элемент «проседает» пружиной и отпружинивает обратно. */
@Composable
fun Modifier.pressScale(pressed: Boolean, depth: Float = 0.05f): Modifier {
    val s by animateFloatAsState(if (pressed) 1f - depth else 1f, GlassMotion.press(), label = "press")
    return graphicsLayer {
        scaleX = s
        scaleY = s
    }
}

/**
 * Блик: когда [trigger] становится true, по элементу один раз проходит диагональная полоса
 * света — отклик на выделение.
 */
@Composable
fun Modifier.glint(trigger: Boolean): Modifier {
    val sweep = remember { Animatable(2f) }
    // Только на переход «не выбран → выбран»: элемент, уже выбранный при появлении, не бликует.
    val was = remember { booleanArrayOf(trigger) }
    LaunchedEffect(trigger) {
        val rising = trigger && !was[0]
        was[0] = trigger
        if (rising) {
            sweep.snapTo(-0.4f)
            sweep.animateTo(1.4f, tween(650, easing = FastOutSlowInEasing))
        }
    }
    return drawWithContent {
        drawContent()
        val v = sweep.value
        if (v < -0.4f || v > 1.4f) return@drawWithContent
        val w = size.width
        val h = size.height
        val x = (w + h) * v - h
        val light = Color.White.copy(alpha = if (GlassColors.isDark) 0.28f else 0.6f)
        drawRect(
            Brush.linearGradient(
                0f to Color.Transparent,
                0.45f to light.copy(alpha = 0f),
                0.5f to light,
                0.55f to light.copy(alpha = 0f),
                1f to Color.Transparent,
                start = Offset(x, 0f),
                end = Offset(x + h * 0.9f, h),
            ),
        )
    }
}

/** Скелет загрузки: мягкая волна света бежит по заглушкам, пока содержимое не пришло. */
@Composable
fun Modifier.shimmer(): Modifier {
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "x")
    return drawWithContent {
        drawContent()
        val w = size.width
        val band = Color.White.copy(alpha = if (GlassColors.isDark) 0.10f else 0.55f)
        drawRect(
            Brush.linearGradient(
                listOf(Color.Transparent, band, Color.Transparent),
                start = Offset(w * x - w * 0.5f, 0f),
                end = Offset(w * x + w * 0.5f, size.height * 0.3f),
            ),
        )
    }
}

/** Парение: лёгкое покачивание вверх-вниз (иллюстрации пустых состояний). */
@Composable
fun Modifier.floating(amplitude: Float = 5f, periodMs: Int = 3200): Modifier {
    val t = rememberInfiniteTransition(label = "float")
    val y by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(periodMs / 2, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "y")
    return graphicsLayer { translationY = y * amplitude.dp.toPx() }
}

/** Мерцание: прозрачность и размер пульсируют со сдвигом [phaseMs] — для искорок. */
@Composable
fun Modifier.twinkle(phaseMs: Int, periodMs: Int = 1800): Modifier {
    val t = rememberInfiniteTransition(label = "twinkle")
    val v by t.animateFloat(
        0f,
        1f,
        infiniteRepeatable(tween(periodMs, delayMillis = 0, easing = LinearEasing), RepeatMode.Restart, androidx.compose.animation.core.StartOffset(phaseMs)),
        label = "v",
    )
    return graphicsLayer {
        val wave = kotlin.math.sin(v * Math.PI).toFloat()
        alpha = 0.2f + 0.8f * wave
        val s = 0.6f + 0.4f * wave
        scaleX = s
        scaleY = s
        rotationZ = v * 90f
    }
}

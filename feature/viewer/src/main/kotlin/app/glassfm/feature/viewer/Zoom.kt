package app.glassfm.feature.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

/**
 * Масштаб и сдвиг содержимого, вписанного в окно: разведение пальцами вокруг точки между
 * ними, двойное касание — приблизить туда, куда коснулись (или вернуть целиком), взмах —
 * с инерцией. Сдвиг ограничен краями: за картинку не уехать.
 */
@Stable
class ZoomState(val maxScale: Float = 8f) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    /** Размер окна и вписанного в него содержимого (при масштабе 1). */
    var container by mutableStateOf(Size.Zero)
        internal set
    var content by mutableStateOf(Size.Zero)

    /** Идёт жест или анимация — детали в полном разрешении подождут. */
    var moving by mutableStateOf(false)
        private set

    val zoomed: Boolean get() = scale > 1.02f

    private val pan = Animatable(Offset.Zero, Offset.VectorConverter)

    private fun clamp(o: Offset, s: Float): Offset {
        val maxX = max(0f, (content.width * s - container.width) / 2f)
        val maxY = max(0f, (content.height * s - container.height) / 2f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }

    /** Жест: [zoom] — во сколько раз, вокруг [centroid] (в координатах окна), плюс сдвиг [move]. */
    fun transform(centroid: Offset, move: Offset, zoom: Float) {
        val s = (scale * zoom).coerceIn(0.8f, maxScale)
        val k = s / scale
        val c = centroid - Offset(container.width / 2f, container.height / 2f)
        // Точка под пальцами остаётся под пальцами: (o - c)·k + c + сдвиг.
        val o = (offset - c) * k + c + move
        scale = s
        offset = clamp(o, s)
    }

    /** Окно содержимого, видимое сейчас, в долях вписанного размера (0..1 по каждой оси). */
    fun visible(): Rect {
        if (content.width <= 0f || content.height <= 0f) return Rect(0f, 0f, 1f, 1f)
        fun axis(view: Float, size: Float, o: Float): Pair<Float, Float> {
            val a = ((-view / 2f - o) / scale + size / 2f) / size
            val b = ((view / 2f - o) / scale + size / 2f) / size
            return a.coerceIn(0f, 1f) to b.coerceIn(0f, 1f)
        }
        val (l, r) = axis(container.width, content.width, offset.x)
        val (t, b) = axis(container.height, content.height, offset.y)
        return Rect(l, t, r, b)
    }

    suspend fun animateTo(targetScale: Float, targetOffset: Offset) {
        moving = true
        try {
            val startScale = scale
            val startOffset = offset
            val end = clamp(targetOffset, targetScale)
            val t = Animatable(0f)
            t.animateTo(1f, spring(dampingRatio = 0.86f, stiffness = 420f)) {
                scale = startScale + (targetScale - startScale) * value
                offset = startOffset + (end - startOffset) * value
            }
        } finally {
            moving = false
        }
    }

    /** Двойное касание: приблизить в точке или вернуть целиком. */
    suspend fun toggle(at: Offset) {
        if (zoomed) {
            animateTo(1f, Offset.Zero)
        } else {
            val s = 2.6f
            val c = at - Offset(container.width / 2f, container.height / 2f)
            animateTo(s, -c * (s - 1f))
        }
    }

    /** После жеста: меньше целого — вернуть целиком; иначе — инерция взмаха. */
    suspend fun settle(velocity: Velocity) {
        // Меньше целого или почти целое — вернуть ровно целиком.
        if (scale < 1.02f) {
            animateTo(1f, Offset.Zero)
            return
        }
        if (!zoomed || (abs(velocity.x) < 50f && abs(velocity.y) < 50f)) {
            moving = false
            return
        }
        moving = true
        try {
            pan.snapTo(offset)
            pan.animateDecay(Offset(velocity.x, velocity.y), exponentialDecay(frictionMultiplier = 1.6f)) {
                val c = clamp(value, scale)
                offset = c
            }
        } finally {
            moving = false
        }
    }

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }

    internal fun began() {
        moving = true
    }
}

/**
 * Жесты масштаба. Один палец при масштабе 1 — не наш: его забирает листание страниц.
 * [onTap] — одиночное касание (показать или спрятать панели).
 */
fun Modifier.zoomable(state: ZoomState, onTap: () -> Unit): Modifier = this
    .pointerInput(state) {
        coroutineScope {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                val tracker = VelocityTracker()
                var mine = false
                do {
                    val event = awaitPointerEvent()
                    val pressed = event.changes.count { it.pressed }
                    if (pressed >= 2 || state.zoomed) {
                        val zoom = event.calculateZoom()
                        val move = event.calculatePan()
                        if (zoom != 1f || move != Offset.Zero) {
                            if (!mine) state.began()
                            mine = true
                            state.transform(event.calculateCentroid(useCurrent = false), move, zoom)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                    event.changes.firstOrNull()?.let { tracker.addPosition(it.uptimeMillis, it.position) }
                } while (event.changes.any { it.pressed })
                if (mine) {
                    val v = tracker.calculateVelocity()
                    launch { state.settle(v) }
                }
            }
        }
    }
    .pointerInput(state) {
        coroutineScope {
            detectTapGestures(
                onDoubleTap = { p -> launch { state.toggle(p) } },
                onTap = { onTap() },
            )
        }
    }

/** Применить масштаб и сдвиг к содержимому (на слое отрисовки — без перекладки). */
fun Modifier.zoomed(state: ZoomState): Modifier = graphicsLayer {
    scaleX = state.scale
    scaleY = state.scale
    translationX = state.offset.x
    translationY = state.offset.y
}

package app.glassfm.core.designsystem

import androidx.compose.runtime.State
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import kotlin.math.abs
import kotlin.math.exp

/** Состояние читается при отрисовке блика. Изменение угла не перестраивает список файлов. */
val LocalGlassTilt = staticCompositionLocalOf<State<Offset>?> { null }

/**
 * Угловые скорости вокруг осей устройства (рад/с) → смещение отражения на экране.
 * Интегрируем только недавнее движение. Медленное возвращение к центру убирает дрейф
 * и позволяет держать телефон под любым углом. [rotation] задаётся в четвертях оборота.
 */
class GyroTilt {
    private var last = -1L
    private var orientation = 0
    private var target = Offset.Zero
    private var light = Offset.Zero
    private var published = Offset.Zero

    fun update(timeNanos: Long, rateX: Float, rateY: Float, rotation: Int): Offset {
        val previous = last
        last = timeNanos
        if (previous < 0 || orientation != rotation || timeNanos <= previous ||
            timeNanos - previous > 250_000_000L || !rateX.isFinite() || !rateY.isFinite()
        ) {
            orientation = rotation
            target = Offset.Zero
            light = Offset.Zero
            published = Offset.Zero
            return Offset.Zero
        }

        val dt = (timeNanos - previous) * 1e-9f
        val velocity = when (rotation) {
            1 -> Offset(rateX, -rateY)
            2 -> Offset(rateY, rateX)
            3 -> Offset(-rateX, rateY)
            else -> Offset(-rateY, -rateX)
        }
        val decay = exp(-dt / 1.5f)
        fun integrate(angle: Float, speed: Float): Float {
            val motion = if (abs(speed) < 0.018f) 0f else speed
            return (angle * decay + motion * dt * 2.15f).coerceIn(-1f, 1f)
        }
        target = Offset(integrate(target.x, velocity.x), integrate(target.y, velocity.y))
        light += (target - light) * (1f - exp(-dt / 0.062f))
        // Фиксируем слабый остаток, чтобы неподвижный телефон не вызывал постоянную перерисовку.
        if (light.getDistanceSquared() < 0.000036f) published = Offset.Zero
        else if ((light - published).getDistanceSquared() >= 0.000009f) published = light
        return published
    }
}

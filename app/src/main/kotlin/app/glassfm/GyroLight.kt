package app.glassfm

import android.animation.ValueAnimator
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.glassfm.core.designsystem.GyroTilt
import app.glassfm.core.designsystem.LocalGlassTilt

/** Одна подписка на видимое окно. В проигрывателе и при выключенном эффекте она не нужна. */
internal class GyroLight(private val manager: SensorManager?) {
    private val sensor = manager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val tilt = mutableStateOf(Offset.Zero)
    var available by mutableStateOf(sensor != null)
        private set

    @Composable
    fun Provide(enabled: Boolean, content: @Composable () -> Unit) {
        val view = LocalView.current
        val active = enabled && available
        if (active && manager != null && sensor != null) {
            LifecycleResumeEffect(view, this) {
                val filter = GyroTilt()
                val listener = object : SensorEventListener {
                    override fun onSensorChanged(event: SensorEvent) {
                        val rotation = view.display?.rotation ?: return
                        tilt.value = filter.update(event.timestamp, event.values[0], event.values[1], rotation)
                    }

                    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
                }
                val animate = ValueAnimator.areAnimatorsEnabled()
                val listening = animate && runCatching {
                    manager.registerListener(listener, sensor, 32_000)
                }.getOrDefault(false)
                if (animate && !listening) available = false
                onPauseOrDispose {
                    if (listening) manager.unregisterListener(listener)
                    tilt.value = Offset.Zero
                }
            }
        }
        CompositionLocalProvider(LocalGlassTilt provides if (active) tilt else null, content = content)
    }
}

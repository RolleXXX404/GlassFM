package harness

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.Density
import app.glassfm.core.designsystem.GlassBackground
import app.glassfm.core.designsystem.GlassTheme
import app.glassfm.core.designsystem.GyroTilt
import app.glassfm.core.designsystem.LocalGlassTilt
import app.glassfm.core.designsystem.LocalThumbnails
import app.glassfm.core.model.ViewMode
import app.glassfm.feature.browser.WorkspaceScreen
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/** 24 кадра в секунду. Подставляем только скорости поворота, фильтр и отрисовка взяты из приложения. */
internal fun recordMotion(out: File) {
    out.mkdirs()
    val sample = ui(pane(1), mode = ViewMode.GRID)
    val tilt = mutableStateOf(Offset.Zero)
    var dark by mutableStateOf(true)
    val scene = ImageComposeScene(width = 600, height = 1260, density = Density(1.5f)) {
        GlassTheme(dark) {
            CompositionLocalProvider(LocalThumbnails provides fakeThumbs, LocalGlassTilt provides tilt) {
                GlassBackground { WorkspaceScreen(sample, {}, snack()) }
            }
        }
    }
    val filter = GyroTilt()
    try {
        for (frame in 0 until 168) {
            val time = frame * 1_000_000_000L / 24
            val t = frame / 24.0
            // Два плавных переката и пауза, в которой отражение возвращается к центру.
            val phase = (t - 0.5) * 2 * PI / 2.3
            val moving = t in 0.5..5.44
            val x = if (moving) (sin(phase * 0.92) * 0.32).toFloat() else 0f
            val y = if (moving) (sin(phase) * 0.97).toFloat() else 0f
            tilt.value = filter.update(time, x, y, rotation = 0)
            dark = frame < 84
            scene.render(time).use { image ->
                image.encodeToData(EncodedImageFormat.PNG)!!.use { png ->
                    File(out, "motion-%03d.png".format(frame)).writeBytes(png.bytes)
                }
            }
        }
    } finally {
        scene.close()
    }
    println("168 кадров, 24 кадра/с — $out")
}

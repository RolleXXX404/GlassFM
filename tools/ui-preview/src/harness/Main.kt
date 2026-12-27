package harness

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassBackground
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassTheme
import app.glassfm.core.designsystem.LocalThumbnails
import app.glassfm.core.designsystem.Thumbnails
import app.glassfm.core.designsystem.glass
import kotlinx.coroutines.flow.flowOf
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.time.Instant
import java.util.Locale
import java.util.TimeZone

/** Стенд: экраны Glass FM в PNG. Аргументы — имена сценариев (пусто — все). */
fun main(args: Array<String>) {
    val out = File(System.getProperty("out", "out-png")).apply { mkdirs() }
    if (args.singleOrNull() == "--check") return checkInteractions()
    if (args.singleOrNull() == "--editor-bench") return benchmarkEditor()
    if (args.singleOrNull() == "--motion") return recordMotion(File(out.parentFile, "motion"))
    if (args.singleOrNull() == "--readme") {
        // Часы и язык компьютера не должны менять файлы документации при повторном запуске.
        Locale.setDefault(Locale.forLanguageTag("ru-RU"))
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        sampleTime = Instant.parse("2026-10-04T12:00:00Z").toEpochMilli()
        return renderReadme(scenarios().toMap())
    }
    val all = scenarios().toMap()
    // Имя сценария, «имя-light» — в светлой теме, «имя@мс» — кадр на этой миллисекунде (середина анимации).
    val requests = if (args.isEmpty()) all.keys.toList() else args.toList()
    for (request in requests) {
        val at = request.substringAfter('@', "").toLongOrNull()
        val base = request.substringBefore('@')
        val light = base.endsWith("-light")
        val name = base.removeSuffix("-light")
        val sc = requireNotNull(all[name]) { "Нет сценария «$name»" }
        val t = System.currentTimeMillis()
        render(File(out, request.replace('@', '_') + ".png"), sc, light, at)
        println("$request: ${System.currentTimeMillis() - t} мс")
    }
}

class Scenario(val w: Int = 412, val h: Int = 892, val density: Float = 2f, val fontScale: Float = 1f, val content: @Composable () -> Unit)

internal var sampleTime = System.currentTimeMillis()
    private set

/** Те же тестовые кадры, что в сценариях просмотрщика. */
val fakeThumbs = Thumbnails { item, px ->
    if (item.category != app.glassfm.core.model.FileCategory.IMAGES && item.category != app.glassfm.core.model.FileCategory.VIDEO) return@Thumbnails flowOf(null)
    val hue = if (item.category == app.glassfm.core.model.FileCategory.VIDEO) 140f else (item.name.hashCode().toUInt() % 48u).toFloat()
    flowOf(sunset(px, px, hue))
}

fun render(file: File, sc: Scenario, light: Boolean = false, atMs: Long? = null) {
    val clock = FrameDispatcher()
    val scene = ImageComposeScene(
        width = (sc.w * sc.density).toInt(), height = (sc.h * sc.density).toInt(),
        density = Density(sc.density, sc.fontScale), coroutineContext = clock.dispatcher,
    ) {
        GlassTheme(dark = !light) {
            CompositionLocalProvider(LocalThumbnails provides fakeThumbs) {
                GlassBackground { sc.content() }
            }
        }
    }
    // Время мигания курсора и других таймеров не зависит от скорости компьютера.
    fun frame(ms: Long): org.jetbrains.skia.Image {
        clock.flush(ms)
        return scene.render(ms * 1_000_000L)
    }
    var img = frame(0)
    if (atMs != null) {
        // Кадры через 16 мс до нужного момента — как на экране, чтобы анимации шли своим ходом.
        var t = 16L
        while (t < atMs) {
            frame(t).close()
            t += 16
        }
        img.close()
        img = frame(atMs.coerceAtLeast(0L))
    } else {
        for (i in 1..6) {
            img.close()
            img = frame(i * 400L)
        }
    }
    img.use { image -> image.encodeToData(EncodedImageFormat.PNG)!!.use { file.writeBytes(it.bytes) } }
    scene.close()
}

@Composable
fun snack() = remember { SnackbarHostState() }

/** Лист всех значков — проверка генератора tools/icons. */
@Composable
fun IconSheet() {
    val icons = GlassIcons::class.java.declaredMethods
        .filter { it.name.startsWith("get") && it.parameterCount == 0 && it.returnType.name.endsWith("ImageVector") }
        .sortedBy { it.name }
    Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        icons.chunked(6).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { m ->
                    val v = m.invoke(GlassIcons) as androidx.compose.ui.graphics.vector.ImageVector
                    Column(Modifier.width(62.dp).glass(RoundedCornerShape(10.dp), fill = 0.06f).padding(4.dp), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
                        Box(Modifier.size(30.dp)) { Icon(v, null, Modifier.size(28.dp), tint = GlassColors.TextHigh) }
                        Text(m.name.removePrefix("get"), fontSize = 8.sp, maxLines = 1, color = GlassColors.TextMid)
                    }
                }
            }
        }
    }
}

@Suppress("unused")
fun editorText() = TextFieldState(
    """
    # Список покупок

    - молоко
    - хлеб «Бородинский»
    - яблоки, 2 кг

    Не забыть: оплатить интернет до 10 октября.
    """.trimIndent()
)

/** Значок приложения, как его покажет рабочий стол: круг, «сквиркл», тематический; ярлык и уведомление. */
@Composable
fun LauncherSheet() {
    val res = File(System.getProperty("project", "."), "app/src/main/res/drawable")
    val bg = File(res, "ic_launcher_background.xml")
    val fg = File(res, "ic_launcher_foreground.xml")
    val mono = File(res, "ic_launcher_monochrome.xml")
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            for ((shape, px) in listOf(androidx.compose.foundation.shape.CircleShape to 120, RoundedCornerShape(30) to 120, androidx.compose.foundation.shape.CircleShape to 64)) {
                Box(Modifier.size(px.dp).clip(shape)) {
                    // Адаптивный значок: слои 108 dp, видна середина 72 dp.
                    Box(Modifier.requiredSize((px * 1.5f).dp).align(androidx.compose.ui.Alignment.Center)) {
                        VectorXmlImage(bg, Modifier.fillMaxSize())
                        VectorXmlImage(fg, Modifier.fillMaxSize())
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(120.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFFDCE8E4))) {
                Box(Modifier.requiredSize(180.dp).align(androidx.compose.ui.Alignment.Center)) { VectorXmlImage(mono, Modifier.fillMaxSize(), tint = Color(0xFF1F4D45)) }
            }
            Box(Modifier.size(96.dp)) { VectorXmlImage(File(res, "ic_shortcut_folder.xml"), Modifier.fillMaxSize()) }
            Box(Modifier.size(48.dp).background(Color(0xFF263238))) { VectorXmlImage(File(res, "ic_stat_glassfm.xml"), Modifier.fillMaxSize(), tint = Color.White) }
        }
    }
}

package harness

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.glassfm.core.model.ViewKind
import app.glassfm.feature.viewer.AudioView
import app.glassfm.feature.viewer.FileInfo
import app.glassfm.feature.viewer.ImageContent
import app.glassfm.feature.viewer.ImageView
import app.glassfm.feature.viewer.PageState
import app.glassfm.feature.viewer.PdfContent
import app.glassfm.feature.viewer.PdfImage
import app.glassfm.feature.viewer.PdfView
import app.glassfm.feature.viewer.PlayerUi
import app.glassfm.feature.viewer.VideoView
import app.glassfm.feature.viewer.ViewerItem
import app.glassfm.feature.viewer.ViewerScreen
import app.glassfm.feature.viewer.ViewerUi
import app.glassfm.feature.viewer.chromePadding

/** Нарисовать картинку-образец (на стенде нет декодеров Android). */
private fun picture(w: Int, h: Int, draw: DrawScope.() -> Unit): ImageBitmap {
    val bmp = ImageBitmap(w, h)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bmp), Size(w.toFloat(), h.toFloat()), draw)
    return bmp
}

/** «Снимок»: закатное небо, солнце, горы и их отражение в воде. */
internal fun sunset(w: Int, h: Int, hue: Float = 0f) = picture(w, h) {
    val sky = listOf(Color.hsv((230f + hue) % 360, 0.55f, 0.35f), Color.hsv((300f + hue) % 360, 0.45f, 0.75f), Color.hsv((28f + hue) % 360, 0.75f, 0.98f))
    drawRect(Brush.verticalGradient(sky, 0f, h * 0.62f), size = Size(w.toFloat(), h * 0.62f))
    drawCircle(Brush.radialGradient(listOf(Color(0xFFFFF3C4), Color(0x00FFC86B)), Offset(w * 0.62f, h * 0.5f), w * 0.22f), w * 0.22f, Offset(w * 0.62f, h * 0.5f))
    drawCircle(Color(0xFFFFE9A8), w * 0.06f, Offset(w * 0.62f, h * 0.5f))
    fun ridge(base: Float, peaks: List<Pair<Float, Float>>, color: Color) {
        val p = Path().apply {
            moveTo(0f, base)
            peaks.forEach { (x, y) -> lineTo(w * x, h * y) }
            lineTo(w.toFloat(), base)
            lineTo(w.toFloat(), h * 0.62f)
            lineTo(0f, h * 0.62f)
            close()
        }
        drawPath(p, color)
    }
    ridge(h * 0.5f, listOf(0.12f to 0.38f, 0.3f to 0.47f, 0.48f to 0.33f, 0.7f to 0.46f, 0.88f to 0.36f), Color(0xFF3B2A4D))
    ridge(h * 0.58f, listOf(0.2f to 0.5f, 0.42f to 0.56f, 0.66f to 0.49f, 0.9f to 0.57f), Color(0xFF1F1830))
    drawRect(Brush.verticalGradient(listOf(Color(0xFF2B2140), Color(0xFF0E1420)), h * 0.62f, h.toFloat()), Offset(0f, h * 0.62f), Size(w.toFloat(), h * 0.38f))
    for (i in 0 until 14) {
        val y = h * (0.64f + i * 0.024f)
        drawRect(Color(0xFFFFD58A).copy(alpha = 0.5f - i * 0.03f), Offset(w * (0.55f - i * 0.004f), y), Size(w * (0.14f + i * 0.008f), h * 0.004f))
    }
}

/** Страница PDF: заголовок, абзацы строк и картинка. */
private fun pdfPage(w: Int, index: Int) = picture(w, (w * 1.414f).toInt()) {
    val h = size.height
    drawRect(Color.White)
    drawRect(Color(0xFF1C3D5A), Offset(w * 0.08f, h * 0.06f), Size(w * 0.6f, h * 0.022f))
    var y = h * 0.12f
    repeat(3) { block ->
        repeat(6) { line ->
            val len = if (line == 5) 0.5f else 0.84f
            drawRect(Color(0xFF9AA5AE), Offset(w * 0.08f, y), Size(w * len, h * 0.008f))
            y += h * 0.018f
        }
        y += h * 0.02f
        if (block == 0) {
            drawRect(Brush.linearGradient(listOf(Color(0xFF7FC8BE), Color(0xFF6F6AD8))), Offset(w * 0.08f, y), Size(w * 0.84f, h * 0.22f))
            y += h * 0.25f
        }
    }
    drawRect(Color(0xFFB8C0C6), Offset(w * 0.46f, h * 0.95f), Size(w * 0.08f, h * 0.008f))
    if (index > 0) drawRect(Color(0xFF1C3D5A).copy(alpha = 0.06f), Offset.Zero, Size(w.toFloat(), h))
}

private val photoItems = listOf(
    ViewerItem("$HOME/DCIM/Camera/IMG_20261002_191544.jpg", "IMG_20261002_191544.jpg", ViewKind.IMAGE),
    ViewerItem("$HOME/DCIM/Camera/IMG_20261003_141522.jpg", "IMG_20261003_141522.jpg", ViewKind.IMAGE),
    ViewerItem("$HOME/DCIM/Camera/Видео с дачи.mp4", "Видео с дачи.mp4", ViewKind.VIDEO),
)

private fun ready(items: List<ViewerItem>) = items.associate { it.path to (PageState.Ready(it.path) as PageState) }

fun viewerScenarios(): List<Pair<String, Scenario>> = listOf(
    "viewer-photo" to Scenario {
        val ui = ViewerUi(photoItems, 1, ready(photoItems), canTrash = true)
        ViewerScreen(ui, {}, page = { _, _, zoom, _ ->
            val img = remember { ImageContent(BitmapPainter(sunset(1600, 1200)), 4000, 3000) }
            ImageView(img, zoom) {}
        }, snack())
    },
    "viewer-trash" to Scenario {
        val ui = ViewerUi(photoItems, 1, ready(photoItems), canTrash = true, pendingTrash = photoItems[1].path)
        ViewerScreen(ui, {}, page = { _, _, zoom, _ ->
            val img = remember { ImageContent(BitmapPainter(sunset(1600, 1200)), 4000, 3000) }
            ImageView(img, zoom) {}
        }, snack())
    },
    "viewer-zoom" to Scenario {
        val ui = ViewerUi(photoItems, 1, ready(photoItems), chrome = false)
        ViewerScreen(ui, {}, page = { _, _, zoom, _ ->
            val img = remember { ImageContent(BitmapPainter(sunset(1600, 1200)), 4000, 3000) }
            LaunchedEffect(Unit) { zoom.transform(Offset(560f, 820f), Offset.Zero, 3.2f) }
            ImageView(img, zoom) {}
        }, snack())
    },
    "viewer-video" to Scenario { VideoSample() },
    "viewer-video-wide" to Scenario(w = 780, h = 368) { VideoSample() },
    "viewer-audio" to Scenario { AudioSample() },
    "viewer-album" to Scenario(w = 360, h = 712) { AudioSample(hasCover = false) },
    "viewer-audio-wide" to Scenario(w = 800, h = 386) { AudioSample() },
    "viewer-audio-small" to Scenario(w = 320, h = 568, fontScale = 1.3f) { AudioSample() },
    "viewer-audio-short" to Scenario(w = 620, h = 274) { AudioSample(hasCover = false) },
    "viewer-pdf" to Scenario {
        val items = listOf(ViewerItem("$HOME/Download/Счёт №5.pdf", "Счёт №5.pdf", ViewKind.PDF))
        val ui = ViewerUi(items, 0, ready(items), canTrash = true)
        ViewerScreen(ui, {}, page = { _, _, _, _ ->
            val doc = remember {
                val size = Size(595f, 842f)
                PdfContent(3, size) { index, width -> PdfImage(pdfPage(width.coerceAtMost(900), index), size) }
            }
            PdfView(doc, {}, chromePadding())
        }, snack())
    },
    "viewer-loading" to Scenario {
        val items = listOf(ViewerItem("smb://ivan@nas.local/Public/Фильмы/Отпуск 2025.mkv", "Отпуск 2025.mkv", ViewKind.VIDEO))
        ViewerScreen(ViewerUi(items, 0, mapOf(items[0].path to PageState.Preparing(0.42f)), canLocate = true), {}, page = { _, _, _, _ -> }, snack())
    },
    "viewer-failed" to Scenario {
        val items = listOf(ViewerItem("$HOME/Download/clip.webm", "clip.webm", ViewKind.VIDEO))
        val ui = ViewerUi(items, 0, mapOf(items[0].path to PageState.Failed("Нет доступа к файлу — проверьте разрешения")), canTrash = true)
        ViewerScreen(ui, {}, page = { _, _, _, _ -> }, snack())
    },
    "viewer-info" to Scenario {
        val info = FileInfo(
            "IMG_20261003_141522.jpg",
            listOf(
                "Размеры" to "4000 × 3000 (12 Мп)", "Камера" to "Google Pixel 9", "Съёмка" to "f/1.7 · 1/250 с · ISO 64", "Снято" to "3 октября 2026, 14:15",
                "Размер" to "4,1 МБ", "Изменён" to "3 октября 2026, 14:15", "Папка" to "$HOME/DCIM/Camera",
            ),
        )
        val ui = ViewerUi(photoItems, 1, ready(photoItems), info = info, canTrash = true)
        ViewerScreen(ui, {}, page = { _, _, zoom, _ ->
            val img = remember { ImageContent(BitmapPainter(sunset(1600, 1200)), 4000, 3000) }
            ImageView(img, zoom) {}
        }, snack())
    },
)

@Composable
private fun VideoSample() {
    val items = photoItems
    val ui = ViewerUi(items, 2, ready(items), canTrash = true)
    val player = PlayerUi(ready = true, playing = false, positionMs = 47_000, durationMs = 3 * 60_000 + 12_000, videoWidth = 1920, videoHeight = 1080)
    ViewerScreen(ui, {}, page = { _, _, _, _ ->
        VideoView(player, chrome = true, surface = { m ->
            val frame = remember { sunset(960, 540, hue = 140f) }
            Box(m) { Image(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
        }, onToggle = {}, onSeek = {}, onTap = {}, controlsPadding = androidx.compose.foundation.layout.PaddingValues(bottom = chromePadding().calculateBottomPadding()))
    }, snack())
}

@Composable
private fun AudioSample(hasCover: Boolean = true) {
    val tracks = listOf(
        ViewerItem("$HOME/Music/01 — Утро.flac", "01 — Утро.flac", ViewKind.AUDIO),
        ViewerItem("$HOME/Music/02 — Северный ветер.mp3", "02 — Северный ветер.mp3", ViewKind.AUDIO),
        ViewerItem("$HOME/Music/03 — Дом.mp3", "03 — Дом.mp3", ViewKind.AUDIO),
    )
    val ui = ViewerUi(tracks, 1, ready(tracks), canTrash = true)
    val player = PlayerUi(ready = true, playing = hasCover, positionMs = 83_000, durationMs = 241_000, title = "Северный ветер", artist = "Лагуна", album = "Туман над водой")
    ViewerScreen(ui, {}, page = { item, _, _, _ ->
        val art = if (hasCover) remember { sunset(600, 600, hue = 200f) } else null
        AudioView(player, item.name, art, hasPrev = true, hasNext = true, onToggle = {}, onSeek = {}, onPrev = {}, onNext = {}, contentPadding = chromePadding())
    }, snack())
}

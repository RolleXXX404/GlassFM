package app.glassfm.feature.viewer

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.glassfm.core.designsystem.GlassColors
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.roundToInt

// ------------------------------------------------------------------ фото

/**
 * Снимок для показа: основа (по размеру экрана — сразу и без лишней памяти) и, когда
 * приблизили, — видимая область из оригинала в полном разрешении ([detail]: область в долях
 * снимка 0..1 и ширина в пикселях, которой она займёт экран).
 */
class ImageContent(
    val painter: Painter,
    /** Размер оригинала с учётом поворота EXIF. */
    val width: Int,
    val height: Int,
    val detail: (suspend (region: Rect, widthPx: Int) -> ImageBitmap?)? = null,
)

/** Соседние и фоновые страницы показывают последний кадр без работы декодера. */
internal interface AnimatedPainter {
    fun start()
    fun stop()
}

@Composable
fun ImageView(image: ImageContent, zoom: ZoomState, active: Boolean = true, onTap: () -> Unit) {
    val animation = image.painter as? AnimatedPainter
    if (active && animation != null) {
        LifecycleResumeEffect(animation) {
            animation.start()
            onPauseOrDispose { animation.stop() }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().zoomable(zoom, onTap), contentAlignment = Alignment.Center) {
        val w = constraints.maxWidth.toFloat()
        val h = constraints.maxHeight.toFloat()
        val ratio = image.width.toFloat() / image.height.coerceAtLeast(1)
        val fit = if (w / h > ratio) Size(h * ratio, h) else Size(w, w / ratio)
        SideEffect {
            zoom.container = Size(w, h)
            zoom.content = fit
        }
        val density = LocalDensity.current
        var tile by remember(image) { mutableStateOf<Pair<ImageBitmap, Rect>?>(null) }
        // Детали — когда жест закончился и основа уже размыта при таком масштабе.
        val base = image.painter.intrinsicSize.width.takeIf { it.isFinite() && it > 0 } ?: image.width.toFloat()
        val needDetail = zoom.scale * fit.width > base * 1.15f
        LaunchedEffect(image, zoom.scale, zoom.offset, zoom.moving, needDetail) {
            if (!needDetail || image.detail == null) {
                tile = null
                return@LaunchedEffect
            }
            if (zoom.moving) return@LaunchedEffect
            delay(120)
            val region = zoom.visible()
            val px = (region.width * fit.width * zoom.scale).roundToInt()
            if (region.width <= 0f || region.height <= 0f || px <= 0) return@LaunchedEffect
            image.detail.invoke(region, px)?.let { tile = it to region }
        }
        with(density) {
            Box(Modifier.size(fit.width.toDp(), fit.height.toDp()).zoomed(zoom)) {
                Image(image.painter, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                tile?.let { (bmp, r) ->
                    if (needDetail) {
                        Image(
                            bmp, null,
                            Modifier
                                .offset((r.left * fit.width).toDp(), (r.top * fit.height).toDp())
                                .size((r.width * fit.width).toDp(), (r.height * fit.height).toDp()),
                            contentScale = ContentScale.FillBounds,
                        )
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ PDF

class PdfImage(val bitmap: ImageBitmap, val pageSize: Size)

/** Для начала прокрутки достаточно размера первой страницы. Остальные приходят по запросу. */
class PdfContent(
    val pageCount: Int,
    val firstPageSize: Size,
    val render: suspend (index: Int, widthPx: Int) -> PdfImage?,
)

/**
 * Страницы подряд, как в читалке. Масштаб — разведением пальцев или двойным касанием:
 * страницы становятся шире (и перерисовываются чётче), лишнее по ширине — прокруткой вбок.
 */
@Composable
fun PdfView(doc: PdfContent, onTap: () -> Unit, contentPadding: PaddingValues = PaddingValues(0.dp)) {
    var zoom by remember(doc) { mutableFloatStateOf(1f) }
    val list = rememberLazyListState()
    val hScroll = rememberScrollState()
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .pointerInput(doc) {
                // Только два пальца: одним листают страницы.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        if (event.changes.count { it.pressed } >= 2) {
                            val z = event.calculateZoom()
                            if (z != 1f) {
                                zoom = (zoom * z).coerceIn(1f, 4f)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(doc) {
                coroutineScope {
                    detectTapGestures(onDoubleTap = { zoom = if (zoom > 1.2f) 1f else 2f }, onTap = { onTap() })
                }
            },
    ) {
        val width = maxWidth * zoom
        Box(Modifier.fillMaxSize().horizontalScroll(hScroll)) {
            LazyColumn(
                Modifier.width(width).fillMaxSize(),
                state = list,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(doc.pageCount) { index -> PdfPage(doc, index, width) }
            }
        }
        val current by remember(list) { derivedStateOf { list.firstVisibleItemIndex + 1 } }
        if (doc.pageCount > 1) {
            Text(
                "$current / ${doc.pageCount}",
                Modifier.align(Alignment.BottomEnd).padding(contentPadding).padding(14.dp)
                    .stageGlass(RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                color = GlassColors.OnStage,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun PdfPage(doc: PdfContent, index: Int, width: androidx.compose.ui.unit.Dp) {
    val px = with(LocalDensity.current) { width.roundToPx() }
    // Перерисовка — ступенями: разведение пальцами не заставляет рисовать страницу на каждый кадр.
    val bucket = max(256, ((px / 256f).roundToInt()) * 256).coerceAtMost(2400)
    var rendered by remember(doc, index) { mutableStateOf<PdfImage?>(null) }
    val size = rendered?.pageSize ?: doc.firstPageSize
    // Нулевая высота заставила бы LazyColumn запросить весь документ сразу.
    // Чрезмерно высокие страницы ограничиваем возможностями разметки Compose.
    val minimumHeight = with(LocalDensity.current) { 64.dp.toPx() }
    val ratio = if (size.width > 0f && size.height > 0f) {
        (size.width / size.height).coerceIn(px.coerceAtLeast(1) / 32_000f, (px / minimumHeight).coerceAtLeast(1f))
    } else 0.707f
    var failed by remember(doc, index) { mutableStateOf(false) }
    LaunchedEffect(doc, index, bucket) {
        delay(if (rendered == null) 0 else 220)
        val result = doc.render(index, bucket)
        if (result != null) rendered = result
        failed = result == null
    }
    Box(
        Modifier.padding(horizontal = 8.dp).fillMaxWidth().aspectRatio(ratio)
            .shadow(6.dp, RoundedCornerShape(3.dp))
            .background(GlassColors.OnStage, RoundedCornerShape(3.dp)),
    ) {
        val page = rendered
        if (page != null) Image(page.bitmap, "Страница ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        else if (failed) Box(Modifier.align(Alignment.Center)) { Message("Не удалось показать страницу ${index + 1}") }
    }
}

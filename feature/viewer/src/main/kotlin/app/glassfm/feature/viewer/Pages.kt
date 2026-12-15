package app.glassfm.feature.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.focusRing
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

@Composable
fun ImageView(image: ImageContent, zoom: ZoomState, onTap: () -> Unit) {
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

/** Документ PDF: число страниц, их размеры (в пунктах) и отрисовка страницы нужной ширины. */
class PdfContent(
    val pageCount: Int,
    val pageSize: (Int) -> Size,
    val render: suspend (index: Int, widthPx: Int) -> ImageBitmap?,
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
                    .background(GlassColors.Stage.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                color = GlassColors.OnStage,
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun PdfPage(doc: PdfContent, index: Int, width: androidx.compose.ui.unit.Dp) {
    val size = remember(doc, index) { doc.pageSize(index) }
    val ratio = if (size.height > 0f) size.width / size.height else 0.707f
    val px = with(LocalDensity.current) { width.roundToPx() }
    // Перерисовка — ступенями: разведение пальцами не заставляет рисовать страницу на каждый кадр.
    val bucket = max(256, ((px / 256f).roundToInt()) * 256)
    var bitmap by remember(doc, index) { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(doc, index, bucket) {
        delay(if (bitmap == null) 0 else 220)
        doc.render(index, bucket)?.let { bitmap = it }
    }
    Box(
        Modifier.padding(horizontal = 8.dp).fillMaxWidth().aspectRatio(ratio)
            .shadow(6.dp, RoundedCornerShape(3.dp))
            .background(GlassColors.OnStage, RoundedCornerShape(3.dp)),
    ) {
        bitmap?.let { Image(it, "Страница ${index + 1}", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds) }
    }
}

// ------------------------------------------------------------------ видео и музыка

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Ползунок времени: пока тянут — показывает, куда; отпустили — перематывает. */
@Composable
fun SeekBar(player: PlayerUi, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val duration = player.durationMs.coerceAtLeast(1)
    val value = dragging ?: (player.positionMs.toFloat() / duration).coerceIn(0f, 1f)
    Column(modifier) {
        Slider(
            value = value,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { onSeek((it * duration).toLong()) }
                dragging = null
            },
            enabled = player.ready && player.durationMs > 0,
            colors = SliderDefaults.colors(
                thumbColor = GlassColors.Aqua,
                activeTrackColor = GlassColors.Aqua,
                inactiveTrackColor = GlassColors.OnStage.copy(alpha = 0.22f),
            ),
        )
        Row(Modifier.fillMaxWidth()) {
            Text(formatTime(if (dragging != null) (value * duration).toLong() else player.positionMs), color = GlassColors.OnStage.copy(alpha = 0.8f), fontSize = 12.sp)
            Spacer(Modifier.weight(1f))
            Text(formatTime(player.durationMs), color = GlassColors.OnStage.copy(alpha = 0.8f), fontSize = 12.sp)
        }
    }
}

/** Круглая кнопка на сцене: играть или пауза. */
@Composable
fun PlayButton(playing: Boolean, onClick: () -> Unit, size: androidx.compose.ui.unit.Dp = 72.dp) {
    val pressed = remember { MutableInteractionSource() }
    Box(
        Modifier.focusRing(CircleShape, GlassColors.OnStage).size(size).clip(CircleShape)
            .background(Brush.radialGradient(listOf(GlassColors.Aqua.copy(alpha = 0.95f), GlassColors.Aqua.copy(alpha = 0.7f))))
            .clickable(pressed, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (playing) GlassIcons.Pause else GlassIcons.Play,
            if (playing) "Пауза" else "Играть",
            Modifier.size(size * 0.46f).offset(x = if (playing) 0.dp else size * 0.03f),
            tint = GlassColors.OnAccent,
        )
    }
}

/**
 * Видео: кадр по центру с верными пропорциями, поверх — кнопка и время, пока видны панели
 * (или стоит пауза). [surface] — поверхность плеера (на стенде — заглушка).
 */
@Composable
fun VideoView(
    player: PlayerUi,
    chrome: Boolean,
    surface: @Composable (Modifier) -> Unit,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onTap: () -> Unit,
    controlsPadding: PaddingValues = PaddingValues(0.dp),
) {
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) {
            coroutineScope { detectTapGestures(onDoubleTap = { onToggle() }, onTap = { onTap() }) }
        },
        contentAlignment = Alignment.Center,
    ) {
        val ratio = if (player.videoWidth > 0 && player.videoHeight > 0) player.videoWidth.toFloat() / player.videoHeight else 16f / 9f
        surface(Modifier.fillMaxWidth().aspectRatio(ratio, matchHeightConstraintsFirst = ratio < 1f))
        val showControls = chrome || !player.playing
        AnimatedVisibility(showControls && player.ready, enter = fadeIn() + scaleIn(initialScale = 0.8f), exit = fadeOut() + scaleOut(targetScale = 0.8f)) {
            PlayButton(player.playing, onToggle)
        }
        if (!player.ready && player.error == null) Spinner()
        player.error?.let { Message(it) }
        AnimatedVisibility(showControls && player.ready, Modifier.align(Alignment.BottomCenter), enter = fadeIn(), exit = fadeOut()) {
            SeekBar(player, onSeek, Modifier.padding(controlsPadding).padding(horizontal = 20.dp, vertical = 8.dp))
        }
    }
}

/**
 * Музыка: обложка (или нота на стеклянной карточке) с дыханием света, пока играет;
 * название, исполнитель, время и кнопки «назад — играть — дальше».
 */
@Composable
fun AudioView(
    player: PlayerUi,
    name: String,
    art: ImageBitmap?,
    hasPrev: Boolean,
    hasNext: Boolean,
    onToggle: () -> Unit,
    onSeek: (Long) -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    contentPadding: PaddingValues = PaddingValues(0.dp),
) {
    val pulse = rememberInfiniteTransition(label = "aura")
    val turn by pulse.animateFloat(0f, 360f, infiniteRepeatable(tween(14_000, easing = LinearEasing)), label = "turn")
    val breath by pulse.animateFloat(0f, 1f, infiniteRepeatable(tween(2600), RepeatMode.Reverse), label = "breath")
    val lift by animateFloatAsState(if (player.playing) 1f else 0f, spring(dampingRatio = 0.6f, stiffness = 220f), label = "lift")
    Column(
        Modifier.fillMaxSize().padding(contentPadding).padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(300.dp), contentAlignment = Alignment.Center) {
            // Сияние за обложкой: два мягких пятна акцентов медленно вращаются и «дышат» под музыку.
            Canvas(Modifier.fillMaxSize().graphicsLayer { rotationZ = turn; alpha = 0.35f + 0.45f * lift }) {
                val r = size.minDimension / 2f
                val grow = 0.86f + 0.14f * breath * lift
                drawCircle(Brush.radialGradient(listOf(GlassColors.Aqua.copy(alpha = 0.55f), GlassColors.Aqua.copy(alpha = 0f)), center + Offset(r * 0.25f, -r * 0.1f), r * grow), r * grow, center + Offset(r * 0.25f, -r * 0.1f))
                drawCircle(Brush.radialGradient(listOf(GlassColors.Violet.copy(alpha = 0.5f), GlassColors.Violet.copy(alpha = 0f)), center + Offset(-r * 0.25f, r * 0.15f), r * grow), r * grow, center + Offset(-r * 0.25f, r * 0.15f))
            }
            Box(
                Modifier.size(232.dp).graphicsLayer { val s = 0.92f + 0.08f * lift; scaleX = s; scaleY = s }
                    .shadow(24.dp, RoundedCornerShape(28.dp))
                    .clip(RoundedCornerShape(28.dp))
                    .background(Brush.linearGradient(listOf(GlassColors.Aqua.copy(alpha = 0.55f), GlassColors.Violet.copy(alpha = 0.6f)))),
                contentAlignment = Alignment.Center,
            ) {
                if (art != null) {
                    Image(art, "Обложка", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                } else {
                    Icon(GlassIcons.Music, null, Modifier.size(96.dp), tint = GlassColors.OnStage.copy(alpha = 0.92f))
                }
            }
        }
        Spacer(Modifier.height(28.dp))
        Text(
            player.title ?: name.substringBeforeLast('.'),
            color = GlassColors.OnStage, fontSize = 22.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
        val sub = listOfNotNull(player.artist, player.album).joinToString(" · ")
        if (sub.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(sub, color = GlassColors.OnStage.copy(alpha = 0.7f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        Spacer(Modifier.height(20.dp))
        SeekBar(player, onSeek, Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(28.dp)) {
            StageIcon(GlassIcons.SkipPrev, "Предыдущий", hasPrev, onPrev)
            PlayButton(player.playing, onToggle)
            StageIcon(GlassIcons.SkipNext, "Следующий", hasNext, onNext)
        }
        player.error?.let {
            Spacer(Modifier.height(12.dp))
            Message(it)
        }
    }
}

@Composable
private fun StageIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).focusRing(CircleShape).clip(CircleShape).clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, text, Modifier.size(30.dp), tint = GlassColors.OnStage.copy(alpha = if (enabled) 0.95f else 0.3f))
    }
}

@Composable
internal fun Spinner(progress: Float? = null) {
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "angle")
    Canvas(Modifier.size(54.dp)) {
        val stroke = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawCircle(GlassColors.OnStage.copy(alpha = 0.14f), style = stroke)
        if (progress != null) {
            drawArc(GlassColors.Aqua, -90f, 360f * progress.coerceIn(0f, 1f), false, style = stroke)
        } else {
            drawArc(GlassColors.Aqua, angle, 90f, false, style = stroke)
        }
    }
}

@Composable
internal fun Message(text: String) {
    Text(text, Modifier.padding(horizontal = 32.dp), color = GlassColors.OnStage.copy(alpha = 0.85f), fontSize = 15.sp, textAlign = TextAlign.Center)
}

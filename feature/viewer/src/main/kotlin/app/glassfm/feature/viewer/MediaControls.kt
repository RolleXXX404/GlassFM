package app.glassfm.feature.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassMotion
import app.glassfm.core.designsystem.GlassPalette
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.accentGlass
import app.glassfm.core.designsystem.focusRing
import app.glassfm.core.designsystem.loadingSpinner
import app.glassfm.core.designsystem.pressScale

fun formatTime(ms: Long): String {
    val total = (ms / 1000).coerceAtLeast(0)
    val h = total / 3600
    val m = total % 3600 / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

/** Во время перемещения ползунка обновляется только время предпросмотра. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeekBar(player: PlayerUi, onSeek: (Long) -> Unit, modifier: Modifier = Modifier) {
    var dragging by remember(player.ready, player.durationMs) { mutableStateOf<Float?>(null) }
    val duration = player.durationMs.coerceAtLeast(0L)
    val enabled = player.ready && duration > 0L
    val position = player.positionMs.coerceIn(0L, duration)
    val value = dragging ?: (position.toFloat() / duration.coerceAtLeast(1L))
    val slider = remember(player.ready, duration) { SliderState(value) }
    // Во время жеста положением управляет SliderState. Обновления плеера
    // снова двигают ползунок после того, как пользователь его отпустил.
    SideEffect { if (dragging == null) slider.value = value }
    val elapsed = dragging?.let { (it * duration).toLong().coerceIn(0L, duration) } ?: position
    val start = remember(elapsed / 1000) { formatTime(elapsed) }
    val end = remember(duration) { formatTime(duration) }
    val accent = GlassPalette.Dark.aqua
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(start, color = if (dragging != null) accent else GlassColors.OnStage, fontSize = 12.sp, maxLines = 1)
        Slider(
            state = slider,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                dragging?.let { onSeek((it * duration).toLong().coerceIn(0L, duration)) }
                dragging = null
            },
            enabled = enabled,
            modifier = Modifier.weight(1f).semantics {
                contentDescription = "Позиция воспроизведения"
                stateDescription = "$start из $end"
            },
            thumb = {
                Box(
                    Modifier.size(16.dp).background(if (enabled) accent else GlassPalette.Dark.textLow, CircleShape)
                        .border(2.dp, GlassColors.OnStage.copy(alpha = 0.8f), CircleShape),
                )
            },
            track = {
                Box(Modifier.fillMaxWidth().height(5.dp).clip(CircleShape).background(GlassColors.OnStage.copy(alpha = 0.21f))) {
                    Box(Modifier.fillMaxWidth(value).height(5.dp).background(accent, CircleShape))
                }
            },
        )
        Text(end, color = GlassPalette.Dark.textMid, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
fun PlayButton(playing: Boolean, onClick: () -> Unit, size: Dp = 72.dp) {
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    Box(
        Modifier.size(size).pressScale(pressed, 0.09f)
            .focusRing(CircleShape, GlassColors.OnStage).accentGlass(CircleShape, GlassPalette.Dark)
            .semantics { contentDescription = if (playing) "Пауза" else "Воспроизвести" }
            .clickable(source, indication = null, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Crossfade(playing, animationSpec = tween(140), label = "play") { active ->
            Icon(
                if (active) GlassIcons.Pause else GlassIcons.Play, null,
                Modifier.size(size * 0.46f).offset(x = if (active) 0.dp else size * 0.025f),
                tint = GlassPalette.Dark.onAqua,
            )
        }
    }
}

/** В низком окне кнопка воспроизведения переезжает к дорожке времени. */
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
    val toggle by rememberUpdatedState(onToggle)
    val tap by rememberUpdatedState(onTap)
    BoxWithConstraints(
        Modifier.fillMaxSize().pointerInput(Unit) {
            detectTapGestures(onDoubleTap = { toggle() }, onTap = { tap() })
        },
        contentAlignment = Alignment.Center,
    ) {
        val short = maxHeight < 444.dp
        val ratio = if (player.videoWidth > 0 && player.videoHeight > 0) player.videoWidth.toFloat() / player.videoHeight else 16f / 9f
        surface(Modifier.aspectRatio(ratio))
        val showControls = (chrome || !player.playing) && player.ready && player.error == null
        AnimatedVisibility(
            showControls && !short, enter = fadeIn() + scaleIn(initialScale = 0.82f),
            exit = fadeOut() + scaleOut(targetScale = 0.82f),
        ) { PlayButton(player.playing, onToggle) }
        if (!player.ready && player.error == null) Spinner()
        player.error?.let { Message(it) }
        AnimatedVisibility(
            showControls, Modifier.align(Alignment.BottomCenter).padding(controlsPadding),
            enter = fadeIn(), exit = fadeOut(),
        ) {
            Row(
                Modifier.padding(horizontal = Spacing.m, vertical = Spacing.xs).widthIn(max = 620.dp)
                    .stageGlass().padding(horizontal = Spacing.m, vertical = Spacing.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                if (short) PlayButton(player.playing, onToggle, size = 48.dp)
                SeekBar(player, onSeek, Modifier.weight(1f))
            }
        }
    }
}

/** В альбомной ориентации обложка и управление стоят рядом. */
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
    BoxWithConstraints(
        Modifier.fillMaxSize().drawWithCache {
            val p = GlassPalette.Dark
            val mist = Brush.radialGradient(
                listOf(p.blobA.copy(alpha = 0.28f), p.blobC.copy(alpha = 0.12f), Color.Transparent),
                Offset(size.width * 0.34f, size.height * 0.32f), size.maxDimension.coerceAtLeast(1f) * 0.81f,
            )
            onDrawBehind { drawRect(mist) }
        }.padding(contentPadding).padding(horizontal = Spacing.l),
        contentAlignment = Alignment.Center,
    ) {
        val landscape = maxWidth >= 500.dp && maxWidth > maxHeight
        val compact = maxHeight < 320.dp
        val short = maxHeight < 154.dp * LocalDensity.current.fontScale
        val controls: @Composable () -> Unit = {
            Column(
                Modifier.widthIn(max = 442.dp).fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) Spacing.xs else Spacing.m),
            ) {
                if (!short) {
                    Text(
                        player.title ?: name.substringBeforeLast('.'), color = GlassColors.OnStage,
                        fontSize = if (compact) 19.sp else 24.sp, fontWeight = FontWeight.Bold,
                        maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                    )
                    val sub = listOfNotNull(player.artist, player.album).joinToString(" · ")
                    if (sub.isNotEmpty()) {
                        Text(sub, color = GlassPalette.Dark.textMid, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                player.error?.let { Message(it) }
                Column(
                    Modifier.fillMaxWidth().stageGlass().padding(horizontal = Spacing.l)
                        .padding(top = if (compact) 0.dp else Spacing.s, bottom = if (compact) Spacing.xs else Spacing.l),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (player.error == null) SeekBar(player, onSeek)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(if (compact) Spacing.l else Spacing.xl),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        GlassIconButton(GlassIcons.SkipPrev, "Предыдущий трек", onPrev, enabled = hasPrev, tint = GlassColors.OnStage)
                        val button = if (compact) 50.dp else 68.dp
                        when {
                            player.error != null -> Icon(GlassIcons.Warning, null, Modifier.size(34.dp), tint = GlassPalette.Dark.amber)
                            !player.ready -> Box(Modifier.size(button), contentAlignment = Alignment.Center) { Spinner() }
                            else -> PlayButton(player.playing, onToggle, button)
                        }
                        GlassIconButton(GlassIcons.SkipNext, "Следующий трек", onNext, enabled = hasNext, tint = GlassColors.OnStage)
                    }
                }
            }
        }
        if (landscape) {
            val side = minOf(maxHeight - Spacing.s, maxWidth * 0.38f, 348.dp).coerceAtLeast(0.dp)
            Row(
                Modifier.widthIn(max = 820.dp).fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xl, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AlbumArtwork(art, player.playing, side)
                Box(Modifier.weight(1f).verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) { controls() }
            }
        } else {
            val side = minOf(maxWidth * 0.84f, maxHeight - 252.dp, 348.dp)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(Spacing.xl, Alignment.CenterVertically),
            ) {
                if (side >= 82.dp) AlbumArtwork(art, player.playing, side)
                controls()
            }
        }
    }
}

@Composable
private fun AlbumArtwork(art: ImageBitmap?, playing: Boolean, side: Dp) {
    val p = GlassPalette.Dark
    val shape = RoundedCornerShape(12)
    val lift by animateFloatAsState(if (playing) 1f else 0.92f, GlassMotion.spring(), label = "artwork")
    val breath = if (playing) rememberInfiniteTransition(label = "music").animateFloat(
        0.68f, 1f, infiniteRepeatable(tween(2700), RepeatMode.Reverse), label = "glow",
    ) else null
    Box(Modifier.size(side), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = breath?.value ?: 0.45f
                scaleX = 1.55f
                scaleY = 1.55f
            }.drawWithCache {
                val glow = Brush.radialGradient(
                    listOf(p.aqua.copy(alpha = 0.39f), p.violet.copy(alpha = 0.19f), Color.Transparent),
                    radius = size.minDimension.coerceAtLeast(1f) / 2f,
                )
                onDrawBehind { drawRect(glow) }
            },
        )
        Box(
            Modifier.fillMaxSize().graphicsLayer { scaleX = lift; scaleY = lift }
                .shadow(22.dp, shape).clip(shape)
                .background(Brush.linearGradient(listOf(p.blobB, p.blobC, p.blobA)))
                .border(1.dp, Brush.linearGradient(listOf(p.edgeHi.copy(alpha = 0.57f), p.line)), shape),
            contentAlignment = Alignment.Center,
        ) {
            if (art != null) {
                Image(art, "Обложка", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            } else {
                Canvas(Modifier.fillMaxSize()) {
                    repeat(14) { i ->
                        drawCircle(
                            p.edgeHi.copy(alpha = 0.17f - i * 0.01f),
                            size.width * (0.27f + 0.026f * i), style = Stroke(1.dp.toPx()),
                        )
                    }
                    drawCircle(p.inkDeep.copy(alpha = 0.46f), size.width * 0.25f)
                }
                Icon(GlassIcons.Wave, null, Modifier.size(side * 0.31f), tint = GlassColors.OnStage)
            }
        }
    }
}

@Composable
internal fun Spinner(progress: Float? = null) {
    val accent = GlassPalette.Dark.aqua
    if (progress == null || !progress.isFinite()) {
        Box(Modifier.size(42.dp).progressSemantics().loadingSpinner(color = accent))
    } else {
        val fraction = progress.coerceIn(0f, 1f)
        Canvas(Modifier.size(48.dp).progressSemantics(fraction)) {
            val stroke = Stroke(4.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(GlassColors.OnStage.copy(alpha = 0.14f), style = stroke)
            drawArc(accent, -90f, 360f * fraction, false, style = stroke)
        }
    }
}

@Composable
internal fun Message(text: String) {
    Text(
        text, Modifier.padding(horizontal = Spacing.l).stageGlass(RoundedCornerShape(Radius.m)).padding(Spacing.m),
        color = GlassColors.OnStage, fontSize = 15.sp, textAlign = TextAlign.Center,
    )
}

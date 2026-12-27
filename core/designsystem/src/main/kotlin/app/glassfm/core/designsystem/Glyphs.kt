package app.glassfm.core.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.textBoundary

/*
 * Значки объектов: папка, страница файла, миниатюра. Нарисованы, а не взяты картинками —
 * масштабируются от 20 до 120 dp, берут цвета из темы и умеют анимироваться (папка открывается).
 */

/** Стеклянная папка с двумя листами. При нажатии листы поднимаются, а карман наклоняется вперёд. */
@Composable
fun FolderArt(
    size: Dp,
    modifier: Modifier = Modifier,
    open: Float = 0f,
    emblem: ImageVector? = null,
    papers: Boolean = true,
    link: Boolean = false,
    muted: Boolean = false,
) {
    val mark = emblem?.let { rememberVectorPainter(it) }
    val linkMark = if (link) rememberVectorPainter(GlassIcons.Link) else null
    val tilt = open.coerceIn(0f, 1f)
    val rim = 40f + 11f * tilt
    val spread = 3f * tilt
    val pocket = remember(tilt) {
        Path().apply {
            moveTo(4f - spread, rim + 10f)
            quadraticTo(3f - spread, rim - 1f, 15f, rim - 1f)
            lineTo(40f, rim - 1f)
            cubicTo(52f, rim - 1f, 52f, rim - 6f, 63f, rim - 6f)
            lineTo(85f, rim - 6f)
            quadraticTo(97f + spread, rim - 6f, 96f + spread, rim + 6f)
            lineTo(92f, 75f)
            quadraticTo(91f, 87f, 79f, 87f)
            lineTo(21f, 87f)
            quadraticTo(9f, 87f, 8f, 75f)
            close()
        }
    }
    val motion = LocalGlassTilt.current
    val glint = if (motion == null || muted || size < 30.dp) Modifier else Modifier
        .drawWithCache {
            val highlight = GlassColors.palette.edgeHi
            val beam = Brush.linearGradient(
                0f to Color.Transparent, 0.39f to highlight.copy(alpha = 0.28f),
                0.48f to highlight, 0.57f to highlight.copy(alpha = 0.64f), 1f to Color.Transparent,
                start = Offset(-25f, 40f), end = Offset(25f, 62f),
            )
            val factor = this.size.minDimension / 100f
            onDrawWithContent {
                drawContent()
                val t = motion.value
                if (t != Offset.Zero) {
                    scale(factor, factor, Offset.Zero) {
                        clipPath(pocket) {
                            translate(43f + 49f * t.x + 21f * t.y) {
                                drawRect(
                                    beam, Offset(-140f, 0f), Size(280f, 100f),
                                    alpha = (t.getDistance() * 0.74f).coerceAtMost(0.31f),
                                )
                            }
                        }
                    }
                }
            }
        }
        // Геометрия папки не меняется от наклона, перерисовывается только отражение.
        .graphicsLayer()
    Canvas(modifier.size(size).then(glint)) {
        val p = GlassColors.palette
        val width = this.size.minDimension
        val detailed = width >= 34.dp.toPx()
        val factor = width / 100f
        val sky = if (muted) p.textMid else p.folderTop
        val sea = if (muted) p.textLow else p.folderBottom
        val back = if (muted) p.system else p.folderBack
        scale(factor, factor, Offset.Zero) {
            if (detailed) {
                scale(1f, 0.17f, Offset(50f, 87f)) {
                    val shadow = if (p.isDark) p.inkDeep else back
                    drawCircle(
                        Brush.radialGradient(listOf(shadow.copy(alpha = 0.45f), shadow.copy(alpha = 0f)), Offset(50f, 87f), 44f),
                        radius = 44f, center = Offset(50f, 87f),
                    )
                }
            }
            val shell = Path().apply {
                moveTo(7f, 25f)
                quadraticTo(7f, 13f, 19f, 13f)
                lineTo(36f, 13f)
                cubicTo(44f, 13f, 45f, 23f, 53f, 23f)
                lineTo(81f, 23f)
                quadraticTo(93f, 23f, 93f, 35f)
                lineTo(92f, 74f)
                quadraticTo(92f, 86f, 80f, 86f)
                lineTo(20f, 86f)
                quadraticTo(8f, 86f, 8f, 74f)
                close()
            }
            drawPath(shell, Brush.linearGradient(listOf(sky, back, back), Offset(18f, 8f), Offset(59f, 58f)))
            drawPath(shell, p.edgeHi.copy(alpha = 0.30f), style = Stroke(1.5f))
            if (papers) {
                val lift = 11f * tilt
                rotate(-5f - tilt * 3f, Offset(48f, 49f)) {
                    drawRoundRect(p.edgeHi.copy(alpha = 0.69f), Offset(15f, 29f - lift), Size(68f, 40f), CornerRadius(6f))
                }
                drawRoundRect(p.edgeHi, Offset(13f, 32f - lift * 0.64f), Size(74f, 40f), CornerRadius(6f))
            }
            drawPath(
                pocket, Brush.linearGradient(
                    0f to sky, 0.45f to lerp(sky, sea, 0.54f), 1f to sea,
                    start = Offset(26f, rim - 5f), end = Offset(51f, 89f),
                ),
            )
            if (detailed) {
                clipPath(pocket) {
                    val sheen = Path().apply {
                        moveTo(0f, rim - 9f)
                        lineTo(98f, rim - 9f)
                        cubicTo(88f, rim + 16f, 46f, rim + 10f, 4f, 79f)
                        close()
                    }
                    drawPath(sheen, Brush.verticalGradient(listOf(p.edgeHi.copy(alpha = 0.26f), Color.Transparent), rim, 82f))
                    drawRect(Brush.verticalGradient(listOf(Color.Transparent, back.copy(alpha = 0.25f)), 73f, 89f), size = Size(100f, 100f))
                }
            }
            drawPath(
                pocket,
                Brush.verticalGradient(listOf(p.edgeHi.copy(alpha = 0.92f), p.edgeHi.copy(alpha = 0.12f)), rim - 5f, 83f),
                style = Stroke(if (detailed) 1.5f else 2.2f),
            )
            if (mark != null) {
                val side = (if (detailed) 36f else 40f) - 5f * tilt
                translate((100f - side) / 2f, (rim + 86f - side) / 2f) {
                    with(mark) {
                        draw(Size(side, side), alpha = 0.83f, colorFilter = ColorFilter.tint(if (muted) p.ink else p.folderEmblem))
                    }
                }
            }
            if (linkMark != null) {
                drawCircle(p.panel, 17f, Offset(79f, 77f))
                drawCircle(p.aqua, 17f, Offset(79f, 77f), style = Stroke(2f))
                translate(68f, 66f) { with(linkMark) { draw(Size(22f, 22f), colorFilter = ColorFilter.tint(p.aqua)) } }
            }
        }
    }
}

/**
 * Страница файла с загнутым уголком в цвете категории: значок типа по центру и ярлычок
 * расширения снизу (на мелких размерах — только значок или только расширение).
 */
@Composable
fun PageArt(size: Dp, color: Color, icon: ImageVector?, extension: String, modifier: Modifier = Modifier) {
    val p = GlassColors.palette
    val iconPainter = icon?.let { rememberVectorPainter(it) }
    val showIcon = iconPainter != null && size >= 26.dp
    val showExt = extension.isNotEmpty() && size >= (if (showIcon) 52.dp else 30.dp)
    val labelSize = with(LocalDensity.current) { (size * 0.14f).toSp() }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = this.size.width
            val h = this.size.height
            val page = pagePath(w, h)
            val paper = if (p.isDark) lerp(p.panel, color, 0.33f) else lerp(p.edgeHi, color, 0.12f)
            val cut = ColorFilter.tint(color)
            val top = if (p.isDark) lerp(paper, color, 0.28f) else p.edgeHi
            drawPath(page, Brush.linearGradient(listOf(top, paper, lerp(paper, color, 0.12f))))
            val fold = foldPath(w, h)
            drawPath(fold, Brush.linearGradient(listOf(color.copy(alpha = 0.85f), color.copy(alpha = 0.38f))))
            drawPath(
                page,
                Brush.linearGradient(listOf(p.edgeHi.copy(alpha = 0.65f), color.copy(alpha = 0.48f), color.copy(alpha = 0.78f))),
                style = Stroke(width = (w * 0.021f).coerceAtLeast(1f)),
            )
            if (showIcon) {
                val s = w * if (showExt) 0.38f else 0.46f
                val cy = if (showExt) h * 0.42f else h * 0.55f
                translate(w * 0.5f - s / 2f, cy - s / 2f) { with(iconPainter) { draw(Size(s, s), colorFilter = cut) } }
            }
        }
        if (showExt) {
            val onColor = if (p.isDark) p.inkDeep else p.onAqua
            Text(
                remember(extension) {
                    val upper = extension.uppercase()
                    upper.substring(0, textBoundary(upper, 0, minOf(4, upper.length))).ifEmpty { "…" }
                },
                Modifier
                    .align(if (showIcon) Alignment.BottomCenter else Alignment.Center)
                    .padding(bottom = if (showIcon) size * 0.13f else 0.dp)
                    .clip(RoundedCornerShape(30))
                    .background(color)
                    .padding(horizontal = (size.value * 0.06f).dp, vertical = 0.dp),
                color = onColor,
                fontSize = labelSize,
                lineHeight = labelSize * 1.35f,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                letterSpacing = 0.3.sp,
            )
        }
    }
}

private fun DrawScope.pagePath(w: Float, h: Float): Path {
    val l = w * 0.15f
    val r = w * 0.85f
    val t = h * 0.06f
    val b = h * 0.94f
    val fold = w * 0.24f
    val c = w * 0.1f
    return Path().apply {
        moveTo(l + c, t)
        lineTo(r - fold, t)
        lineTo(r, t + fold)
        lineTo(r, b - c)
        quadraticTo(r, b, r - c, b)
        lineTo(l + c, b)
        quadraticTo(l, b, l, b - c)
        lineTo(l, t + c)
        quadraticTo(l, t, l + c, t)
        close()
    }
}

private fun DrawScope.foldPath(w: Float, h: Float): Path {
    val r = w * 0.85f
    val t = h * 0.06f
    val fold = w * 0.24f
    val c = w * 0.035f
    return Path().apply {
        moveTo(r - fold, t)
        lineTo(r - fold, t + fold - c)
        quadraticTo(r - fold, t + fold, r - fold + c, t + fold)
        lineTo(r, t + fold)
        close()
    }
}

/**
 * Миниатюра: появляется плавно и чуть «приближаясь» (1.08 → 1), чтобы подгрузка снимков
 * не мигала. [video] — значок воспроизведения поверх.
 */
@Composable
fun ThumbArt(bitmap: ImageBitmap, modifier: Modifier = Modifier, corner: Dp = 12.dp, video: Boolean = false, badge: Dp = 0.dp) {
    val show = remember(bitmap) { Animatable(0f) }
    LaunchedEffect(bitmap) { show.animateTo(1f, tween(220)) }
    val shape = RoundedCornerShape(corner)
    Box(modifier.clip(shape).border(1.dp, GlassColors.Tint.copy(alpha = 0.12f), shape), contentAlignment = Alignment.Center) {
        Image(
            bitmap,
            null,
            Modifier.matchParentSize().graphicsLayer {
                alpha = show.value
                val s = 1.08f - 0.08f * show.value
                scaleX = s
                scaleY = s
            },
            contentScale = ContentScale.Crop,
        )
        if (video && badge > 0.dp) {
            Box(Modifier.size(badge).clip(CircleShape).background(GlassColors.Stage.copy(alpha = 0.52f)).border(1.dp, GlassColors.OnStage.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(GlassIcons.Play, null, Modifier.size(badge * 0.5f).padding(start = badge * 0.04f), tint = GlassColors.OnStage)
            }
        }
    }
}

/** Те же силуэты в свойствах, отчёте и быстрых ссылках. */
val FileCategory.icon: ImageVector get() = when (this) {
    FileCategory.IMAGES -> GlassIcons.Image
    FileCategory.VIDEO -> GlassIcons.Video
    FileCategory.AUDIO -> GlassIcons.Music
    FileCategory.DOCUMENTS -> GlassIcons.Document
    FileCategory.ARCHIVES -> GlassIcons.Archive
    FileCategory.APPS -> GlassIcons.Package
    FileCategory.OTHER -> GlassIcons.File
}

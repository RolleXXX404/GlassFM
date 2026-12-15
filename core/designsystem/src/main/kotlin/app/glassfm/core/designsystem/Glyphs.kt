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
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Значки объектов: папка, страница файла, миниатюра. Нарисованы, а не взяты картинками —
 * масштабируются от 20 до 120 dp, берут цвета из темы и умеют анимироваться (папка открывается).
 */

/**
 * Папка: задняя стенка с ушком, листы внутри (если папка не пуста), передняя стенка с
 * градиентом и бликом по кромке, тиснёный значок на передней стенке ([emblem]: «Загрузки»,
 * «Камера»…). [open] 0..1 — передняя стенка отходит вперёд и вниз: папка «приоткрывается» под пальцем.
 */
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
    val emblemPainter = emblem?.let { rememberVectorPainter(it) }
    val linkPainter = if (link) rememberVectorPainter(GlassIcons.Link) else null
    Canvas(modifier.size(size)) {
        val p = GlassColors.palette
        val w = this.size.width
        val h = this.size.height
        val top = if (muted) p.textLow else p.folderTop
        val bottom = if (muted) p.textLow.copy(alpha = p.textLow.alpha * 0.8f) else p.folderBottom
        val back = if (muted) p.textLow.copy(alpha = p.textLow.alpha * 0.6f) else p.folderBack

        // Мягкая тень-«пол» под папкой: в светлой теме цвета тени, в тёмной — темнее фона.
        val floor = if (p.isDark) Color.Black.copy(alpha = 0.2f) else p.shadow.copy(alpha = 0.26f)
        drawOval(
            Brush.radialGradient(listOf(floor, Color.Transparent), center = Offset(w * 0.5f, h * 0.9f), radius = w * 0.46f),
            topLeft = Offset(w * 0.06f, h * 0.84f),
            size = Size(w * 0.88f, h * 0.12f),
        )

        val left = w * 0.07f
        val right = w * 0.93f
        val r = w * 0.085f
        val tabTop = h * 0.18f
        val bodyTop = h * 0.27f
        val base = h * 0.86f
        val backPath = Path().apply {
            moveTo(left, tabTop + r)
            quadraticTo(left, tabTop, left + r, tabTop)
            lineTo(w * 0.34f, tabTop)
            cubicTo(w * 0.40f, tabTop, w * 0.41f, bodyTop, w * 0.47f, bodyTop)
            lineTo(right - r, bodyTop)
            quadraticTo(right, bodyTop, right, bodyTop + r)
            lineTo(right, base - r)
            quadraticTo(right, base, right - r, base)
            lineTo(left + r, base)
            quadraticTo(left, base, left, base - r)
            close()
        }
        drawPath(backPath, Brush.verticalGradient(listOf(back, back.copy(alpha = back.alpha * 0.85f)), tabTop, base))

        if (papers) {
            // Листы внутри: выглядывают над передней стенкой, при открытии — сильнее.
            val lift = h * 0.05f * open
            drawRoundRect(
                Color.White.copy(alpha = if (p.isDark) 0.80f else 0.95f),
                Offset(w * 0.15f, h * 0.31f - lift),
                Size(w * 0.62f, h * 0.4f),
                CornerRadius(w * 0.04f),
            )
            drawRoundRect(
                Color.White.copy(alpha = if (p.isDark) 0.92f else 1f),
                Offset(w * 0.24f, h * 0.35f - lift * 0.6f),
                Size(w * 0.62f, h * 0.4f),
                CornerRadius(w * 0.04f),
            )
        }

        // Передняя стенка: при открытии её верх опускается и раздаётся вширь — наклон к зрителю.
        val frontTop = h * (0.385f + 0.09f * open)
        val spread = w * 0.035f * open
        val front = Path().apply {
            moveTo(left - spread, frontTop + r)
            quadraticTo(left - spread, frontTop, left - spread + r, frontTop)
            lineTo(right + spread - r, frontTop)
            quadraticTo(right + spread, frontTop, right + spread, frontTop + r)
            lineTo(right, base - r)
            quadraticTo(right, base, right - r, base)
            lineTo(left + r, base)
            quadraticTo(left, base, left, base - r)
            close()
        }
        drawPath(front, Brush.verticalGradient(listOf(top, bottom), frontTop, base))
        // Блик по верхней кромке и лёгкое затенение низа — объём без теней.
        clipPath(front) {
            drawRect(Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.38f), Color.Transparent), frontTop, frontTop + h * 0.07f))
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.10f)), base - h * 0.16f, base))
        }

        if (emblemPainter != null && w >= 32.dp.toPx()) {
            val s = w * 0.30f
            translate(left = (w - s) / 2f, top = frontTop + (base - frontTop - s) / 2f + h * 0.01f) {
                with(emblemPainter) { draw(Size(s, s), alpha = 0.55f, colorFilter = ColorFilter.tint(if (muted) p.textMid else p.folderEmblem)) }
            }
        }
        if (linkPainter != null) {
            val c = Offset(w * 0.8f, h * 0.78f)
            drawCircle(p.panel, w * 0.17f, c)
            drawCircle(p.aqua, w * 0.17f, c, style = Stroke(w * 0.025f))
            val s = w * 0.2f
            translate(c.x - s / 2f, c.y - s / 2f) { with(linkPainter) { draw(Size(s, s), colorFilter = ColorFilter.tint(p.aqua)) } }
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
    val showIcon = iconPainter != null && size >= 34.dp
    val showExt = extension.isNotEmpty() && (size >= 52.dp || !showIcon)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.matchParentSize()) {
            val w = this.size.width
            val h = this.size.height
            val page = pagePath(w, h)
            val paper = if (p.isDark) Color.White.copy(alpha = 0.07f) else Color.White.copy(alpha = 0.94f)
            drawPath(page, paper)
            drawPath(page, Brush.verticalGradient(listOf(color.copy(alpha = if (p.isDark) 0.34f else 0.18f), color.copy(alpha = if (p.isDark) 0.14f else 0.06f))))
            clipPath(page) {
                drawRect(Brush.linearGradient(listOf(Color.White.copy(alpha = 0.16f), Color.Transparent), Offset(0f, 0f), Offset(w * 0.6f, h * 0.6f)))
            }
            drawPath(page, color.copy(alpha = if (p.isDark) 0.6f else 0.45f), style = Stroke(width = (w * 0.022f).coerceAtLeast(1f)))
            drawPath(foldPath(w, h), color.copy(alpha = if (p.isDark) 0.75f else 0.55f))
            if (showIcon) {
                val s = w * 0.36f
                val cy = if (showExt) h * 0.43f else h * 0.53f
                translate(w * 0.5f - s / 2f, cy - s / 2f) { with(iconPainter!!) { draw(Size(s, s), colorFilter = ColorFilter.tint(color)) } }
            }
        }
        if (showExt) {
            val onColor = if (p.isDark) Color(0xFF07161C) else Color.White
            Text(
                extension.take(4).uppercase(),
                Modifier
                    .align(if (showIcon) Alignment.BottomCenter else Alignment.Center)
                    .padding(bottom = if (showIcon) size * 0.13f else 0.dp)
                    .clip(RoundedCornerShape(50))
                    .background(color)
                    .padding(horizontal = (size.value * 0.06f).dp, vertical = 0.dp),
                color = onColor,
                fontSize = (size.value * 0.13f).coerceAtLeast(7f).sp,
                lineHeight = (size.value * 0.16f).coerceAtLeast(9f).sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                letterSpacing = 0.3.sp,
            )
        }
    }
}

private fun DrawScope.pagePath(w: Float, h: Float): Path {
    val l = w * 0.17f
    val r = w * 0.83f
    val t = h * 0.06f
    val b = h * 0.94f
    val fold = w * 0.2f
    val c = w * 0.07f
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
    val r = w * 0.83f
    val t = h * 0.06f
    val fold = w * 0.2f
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
    LaunchedEffect(bitmap) { show.animateTo(1f, tween(320)) }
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
            Box(Modifier.size(badge).clip(CircleShape).background(Color.Black.copy(alpha = 0.42f)).border(1.dp, Color.White.copy(alpha = 0.5f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(GlassIcons.Play, null, Modifier.size(badge * 0.5f).padding(start = badge * 0.04f), tint = Color.White)
            }
        }
    }
}

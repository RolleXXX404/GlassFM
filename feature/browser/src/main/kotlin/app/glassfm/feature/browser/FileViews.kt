package app.glassfm.feature.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.Appear
import app.glassfm.core.designsystem.FolderArt
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassMotion
import app.glassfm.core.designsystem.PageArt
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.ThumbArt
import app.glassfm.core.designsystem.cascadeIn
import app.glassfm.core.designsystem.glass
import app.glassfm.core.designsystem.glint
import app.glassfm.core.designsystem.pressScale
import app.glassfm.core.designsystem.rememberThumbnail
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatDate
import app.glassfm.core.model.objectsLabel
import kotlinx.coroutines.launch

/** Колбэки элемента: одинаковы для всех видов. */
class ItemCallbacks(
    val onTap: (FileItem) -> Unit,
    val onDoubleTap: (FileItem) -> Unit,
    val onLongPress: (FileItem) -> Unit,
    val onSecondary: (FileItem) -> Unit,
    val onSwipeCopy: ((FileItem) -> Unit)?,
    val onSwipeDelete: ((FileItem) -> Unit)?,
)

private val CardShape = RoundedCornerShape(Radius.l)
private val TileShape = RoundedCornerShape(22.dp)
private val PreviewShape = RoundedCornerShape(16.dp)

/**
 * Список: стеклянная карточка, значок 42 dp, две строки; свайпы — копировать и удалить.
 * Под пальцем карточка проседает, папка приоткрывается; выделение — блик и акцентная кромка.
 */
@Composable
fun FileRow(
    item: FileItem,
    location: Location,
    selected: Boolean,
    selectionMode: Boolean,
    thumbnails: Boolean,
    folderCounts: Boolean,
    cb: ItemCallbacks,
    modifier: Modifier = Modifier,
    appear: Appear? = null,
    index: Int = 0,
) {
    val swipe = rememberSwipeToDismissBoxState()
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val open by animateFloatAsState(if (pressed && item.isDirectory) 1f else 0f, GlassMotion.spring(), label = "open")
    val tint by animateColorAsState(if (selected) GlassColors.Aqua.copy(alpha = 0.20f) else Color.Transparent, GlassMotion.spring(), label = "tint")
    val swipes = !selectionMode && cb.onSwipeCopy != null

    SwipeToDismissBox(
        state = swipe,
        modifier = modifier.cascadeIn(appear, index),
        enableDismissFromStartToEnd = swipes,
        enableDismissFromEndToStart = swipes && cb.onSwipeDelete != null,
        // Элемент не исчезает: действие выполняется, а карточка пружинит на место.
        onDismiss = { direction ->
            when (direction) {
                SwipeToDismissBoxValue.StartToEnd -> cb.onSwipeCopy?.invoke(item)
                SwipeToDismissBoxValue.EndToStart -> cb.onSwipeDelete?.invoke(item)
                SwipeToDismissBoxValue.Settled -> Unit
            }
            scope.launch { swipe.reset() }
        },
        backgroundContent = { SwipeBackground(swipe.dismissDirection) },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .pressScale(pressed, depth = 0.03f)
                .glass(CardShape, fill = if (selected) 0.16f else 0.09f, border = if (selected) 0.6f else 0.24f)
                .background(tint)
                .then(if (selected) Modifier.border(1.5.dp, GlassColors.Aqua.copy(alpha = 0.75f), CardShape) else Modifier)
                .glint(selected)
                .itemGestures(
                    doubleTapEnabled = !selectionMode,
                    onTap = { cb.onTap(item) },
                    onDoubleTap = { cb.onDoubleTap(item) },
                    onLongPress = { cb.onLongPress(item) },
                    onSecondary = { cb.onSecondary(item) },
                    onPress = { pressed = it },
                )
                .padding(horizontal = Spacing.m, vertical = 9.dp)
                .graphicsLayer { alpha = if (item.isHidden) 0.62f else 1f },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(selectionMode, enter = expandHorizontally() + fadeIn() + scaleIn(GlassMotion.pop()), exit = shrinkHorizontally() + fadeOut()) {
                SelectionDot(selected, Modifier.padding(end = Spacing.m))
            }
            FileGlyph(item, 42.dp, thumbnails, open = open)
            Column(Modifier.weight(1f).padding(start = Spacing.m)) {
                Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, fontWeight = FontWeight.Medium, color = GlassColors.TextHigh)
                Text(subtitleOf(item, location, folderCounts, LocalRoots.current), fontSize = 12.sp, color = GlassColors.TextMid, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** «Подробно»: плотные строки без карточек, размер и дата — колонками справа (как в Dolphin). */
@Composable
fun CompactRow(
    item: FileItem,
    location: Location,
    selected: Boolean,
    selectionMode: Boolean,
    thumbnails: Boolean,
    folderCounts: Boolean,
    cb: ItemCallbacks,
    modifier: Modifier = Modifier,
    appear: Appear? = null,
    index: Int = 0,
) {
    var pressed by remember { mutableStateOf(false) }
    val open by animateFloatAsState(if (pressed && item.isDirectory) 1f else 0f, GlassMotion.spring(), label = "open")
    val tint by animateColorAsState(
        when {
            selected -> GlassColors.Aqua.copy(alpha = 0.20f)
            pressed -> GlassColors.Tint.copy(alpha = 0.07f)
            else -> Color.Transparent
        },
        GlassMotion.soft(),
        label = "tint",
    )
    BoxWithConstraints(modifier.fillMaxWidth().cascadeIn(appear, index, stepMs = 14, limit = 48)) {
        val wide = maxWidth > 420.dp
        Row(
            Modifier
                .fillMaxWidth()
                .pressScale(pressed, depth = 0.015f)
                .clip(RoundedCornerShape(Radius.s))
                .background(tint)
                .glint(selected)
                .itemGestures(
                    doubleTapEnabled = !selectionMode,
                    onTap = { cb.onTap(item) },
                    onDoubleTap = { cb.onDoubleTap(item) },
                    onLongPress = { cb.onLongPress(item) },
                    onSecondary = { cb.onSecondary(item) },
                    onPress = { pressed = it },
                )
                .padding(horizontal = Spacing.s, vertical = 6.dp)
                .graphicsLayer { alpha = if (item.isHidden) 0.62f else 1f },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selectionMode) SelectionDot(selected, Modifier.padding(end = Spacing.s), size = 18)
            FileGlyph(item, 28.dp, thumbnails, open = open)
            Text(
                item.name,
                Modifier.weight(1f).padding(horizontal = Spacing.s),
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                fontSize = 14.sp,
                color = GlassColors.TextHigh,
            )
            val size = when {
                item.trash != null -> null
                item.isDirectory -> if (folderCounts && item.childCount >= 0) "${item.childCount}" else ""
                else -> formatBytes(item.sizeBytes)
            }
            if (size != null) Text(size, Modifier.width(72.dp), fontSize = 12.sp, color = GlassColors.TextMid, textAlign = TextAlign.End, maxLines = 1)
            if (wide || item.trash != null) {
                Text(
                    if (item.trash != null) subtitleOf(item, location, roots = LocalRoots.current) else formatDate(item.modifiedMs),
                    Modifier.padding(start = Spacing.m).width(if (item.trash != null) 170.dp else 96.dp),
                    fontSize = 12.sp,
                    color = GlassColors.TextMid,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Плитка: квадратное окно-превью (снимок во всю площадь, папка или страница файла на мягком
 * свечении своего цвета), под ним имя в две строки и размер. Под пальцем плитка проседает,
 * папка приоткрывается; при выделении превью «отступает» внутрь, появляется акцентное кольцо
 * и галочка с перелётом, по стеклу пробегает блик.
 */
@Composable
fun FileTile(
    item: FileItem,
    selected: Boolean,
    selectionMode: Boolean,
    thumbnails: Boolean,
    cb: ItemCallbacks,
    modifier: Modifier = Modifier,
    folderCounts: Boolean = true,
    appear: Appear? = null,
    index: Int = 0,
) {
    var pressed by remember { mutableStateOf(false) }
    val open by animateFloatAsState(if (pressed && item.isDirectory) 1f else 0f, GlassMotion.spring(), label = "open")
    val pick by animateFloatAsState(if (selected) 1f else 0f, GlassMotion.spring(), label = "pick")
    val badge by animateFloatAsState(if (selectionMode) 1f else 0f, GlassMotion.pop(), label = "badge")
    // [index] здесь — номер диагонали сетки: плитки въезжают волной из левого верхнего угла.
    Box(modifier.cascadeIn(appear, index, stepMs = 46, limit = 14).pressScale(pressed, depth = 0.06f)) {
        Column(
            Modifier
                .fillMaxWidth()
                .glass(TileShape, fill = if (selected) 0.17f else 0.07f, border = if (selected) 0.5f else 0.2f)
                .then(if (pick > 0.01f) Modifier.border((2 * pick).dp, GlassColors.Aqua.copy(alpha = 0.85f * pick), TileShape) else Modifier)
                .glint(selected)
                .itemGestures(
                    doubleTapEnabled = !selectionMode,
                    onTap = { cb.onTap(item) },
                    onDoubleTap = { cb.onDoubleTap(item) },
                    onLongPress = { cb.onLongPress(item) },
                    onSecondary = { cb.onSecondary(item) },
                    onPress = { pressed = it },
                )
                .padding(7.dp)
                .graphicsLayer { alpha = if (item.isHidden) 0.62f else 1f },
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            TilePreview(item, thumbnails, open, pick)
            // Подпись — в блоке постоянной высоты (плитки ровные), имя и размер прижаты друг к другу.
            Box(Modifier.fillMaxWidth().height(50.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        item.name,
                        fontSize = 12.5.sp,
                        lineHeight = 15.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        color = GlassColors.TextHigh,
                    )
                    Text(
                        when {
                            item.isDirectory -> if (folderCounts && item.childCount >= 0) objectsLabel(item.childCount.toLong()) else "папка"
                            else -> formatBytes(item.sizeBytes)
                        },
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                        color = GlassColors.TextLow,
                        maxLines = 1,
                    )
                }
            }
        }
        if (badge > 0.01f) {
            SelectionDot(
                selected,
                Modifier.align(Alignment.TopEnd).padding(11.dp).graphicsLayer {
                    scaleX = badge
                    scaleY = badge
                    alpha = badge.coerceIn(0f, 1f)
                },
                size = 22,
                halo = true,
            )
        }
    }
}

/** Окно-превью плитки: снимок во всю площадь или значок на свечении цвета объекта. */
@Composable
private fun TilePreview(item: FileItem, thumbnails: Boolean, open: Float, pick: Float) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .graphicsLayer {
                val s = 1f - 0.1f * pick
                scaleX = s
                scaleY = s
            }
            .clip(PreviewShape),
        contentAlignment = Alignment.Center,
    ) {
        val side = maxWidth
        val px = with(LocalDensity.current) { side.roundToPx() }
        val thumb = if (item.isDirectory) null else rememberThumbnail(item, px, thumbnails)
        val glow = if (item.isDirectory) GlassColors.palette.folderBottom else GlassColors.category(item.category)
        Box(
            Modifier.matchParentSize().background(
                Brush.radialGradient(
                    listOf(glow.copy(alpha = if (GlassColors.isDark) 0.26f else 0.20f), glow.copy(alpha = 0.05f), Color.Transparent),
                ),
            ).background(GlassColors.Tint.copy(alpha = 0.035f)),
        )
        when {
            thumb != null -> ThumbArt(thumb, Modifier.matchParentSize(), corner = 16.dp, video = item.category == FileCategory.VIDEO, badge = 38.dp)
            item.isDirectory -> FolderArt(side * 0.76f, open = open, emblem = folderEmblem(item.name), papers = item.childCount != 0, link = item.isSymlink)
            else -> PageArt(side * 0.7f, GlassColors.category(item.category), categoryIcon(item.category), item.extension)
        }
    }
}

@Composable
private fun SwipeBackground(direction: SwipeToDismissBoxValue) {
    val (color, label, align) = when (direction) {
        SwipeToDismissBoxValue.StartToEnd -> Triple(GlassColors.Aqua.copy(alpha = 0.35f), "Копировать", Alignment.CenterStart)
        SwipeToDismissBoxValue.EndToStart -> Triple(GlassColors.Danger.copy(alpha = 0.40f), "В корзину", Alignment.CenterEnd)
        SwipeToDismissBoxValue.Settled -> Triple(Color.Transparent, "", Alignment.Center)
    }
    Box(Modifier.fillMaxSize().clip(CardShape).background(color).padding(horizontal = 20.dp), contentAlignment = align) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            if (direction == SwipeToDismissBoxValue.StartToEnd) Icon(GlassIcons.Copy, null, Modifier.size(20.dp), tint = GlassColors.TextHigh)
            Text(label, fontWeight = FontWeight.SemiBold, color = GlassColors.TextHigh)
            if (direction == SwipeToDismissBoxValue.EndToStart) Icon(GlassIcons.Trash, null, Modifier.size(20.dp), tint = GlassColors.TextHigh)
        }
    }
}

/** Кружок выбора; галочка появляется с перелётом. [halo] — тёмная подложка поверх снимков. */
@Composable
fun SelectionDot(selected: Boolean, modifier: Modifier = Modifier, size: Int = 22, halo: Boolean = false) {
    // Над снимками кружку нужна подложка: тёмная в тёмной теме, молочная в светлой.
    val haloFill = if (GlassColors.isDark) Color.Black.copy(alpha = 0.25f) else Color.White.copy(alpha = 0.75f)
    val haloEdge = if (GlassColors.isDark) Color.White.copy(alpha = 0.85f) else GlassColors.TextLow
    val fill by animateColorAsState(if (selected) GlassColors.Aqua else if (halo) haloFill else Color.Transparent, GlassMotion.spring(), label = "dot")
    val check by animateFloatAsState(if (selected) 1f else 0f, GlassMotion.pop(), label = "check")
    Box(
        modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(fill)
            .border(1.5.dp, if (selected) GlassColors.Aqua else if (halo) haloEdge else GlassColors.TextMid, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (check > 0.01f) {
            Icon(
                GlassIcons.Done,
                null,
                tint = GlassColors.OnAccent,
                modifier = Modifier.size((size * 0.7f).dp).graphicsLayer {
                    scaleX = check
                    scaleY = check
                    rotationZ = (1f - check) * -40f
                },
            )
        }
    }
}

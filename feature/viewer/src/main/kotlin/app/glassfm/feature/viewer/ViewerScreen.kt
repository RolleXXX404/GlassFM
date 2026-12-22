package app.glassfm.feature.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.ActionButton
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.GlassPalette
import app.glassfm.core.designsystem.GlassSheet
import app.glassfm.core.designsystem.GlassSnackbarHost
import app.glassfm.core.designsystem.InfoRow
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.glass
import app.glassfm.core.model.Paths
import app.glassfm.core.model.ViewKind

/** Отступы под панели: страницы (PDF, музыка) не уходят под них. */
val ChromeTop = 76.dp
val ChromeBottom = 84.dp

/**
 * Просмотр: тёмная сцена, листание файлов, панели поверх (имя, «x из y», действия).
 * Что на странице — решает [page] (по готовому локальному файлу): на устройстве — декодеры
 * и плеер, на стенде — образцы. Подготовка (копия из сети) и ошибки — здесь же, для всех видов.
 */
@Composable
fun ViewerScreen(
    ui: ViewerUi,
    onAction: (ViewerAction) -> Unit,
    page: @Composable (item: ViewerItem, file: String, zoom: ZoomState, active: Boolean) -> Unit,
    snackbar: SnackbarHostState? = null,
) {
    val currentZoom = remember(ui.current?.path) { ZoomState() }
    val pager = rememberPagerState(initialPage = ui.index) { ui.items.size }
    val index by rememberUpdatedState(ui.index)
    val action by rememberUpdatedState(onAction)

    // Листание пальцем → в модель; смена страницы моделью (следующий трек, удаление) → пейджер.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { p -> if (p != index) action(ViewerAction.Page(p)) }
    }
    LaunchedEffect(ui.index, ui.items.size) {
        if (pager.currentPage != ui.index && ui.index in 0 until pager.pageCount) pager.animateScrollToPage(ui.index)
    }

    val current = ui.current
    val focus = remember { FocusRequester() }
    val remote = LocalRemoteNav.current
    LaunchedEffect(remote) { if (!remote) focus.requestFocus() }
    Box(
        Modifier.fillMaxSize().background(GlassColors.Stage)
            .onPreviewKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                when {
                    event.key == Key.Escape -> onAction(ViewerAction.Back)
                    event.key == Key.PageUp || event.isCtrlPressed && event.key == Key.DirectionLeft ->
                        onAction(ViewerAction.Page(ui.index - 1))
                    event.key == Key.PageDown || event.isCtrlPressed && event.key == Key.DirectionRight ->
                        onAction(ViewerAction.Page(ui.index + 1))
                    else -> return@onPreviewKeyEvent false
                }
                true
            }
            .then(if (remote) Modifier else Modifier.focusRequester(focus).focusable()),
    ) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            key = { ui.items.getOrNull(it)?.path ?: it },
            userScrollEnabled = !currentZoom.zoomed,
            beyondViewportPageCount = 1,
        ) { i ->
            val item = ui.items.getOrNull(i) ?: return@HorizontalPager
            when (val state = ui.pages[item.path]) {
                is PageState.Ready -> {
                    val active = i == ui.index
                    // Масштаб хранится лишь для открытого файла и соседних страниц.
                    val zoom = if (active) currentZoom else remember(item.path) { ZoomState() }
                    page(item, state.file, zoom, active)
                }
                is PageState.Failed -> Failure(state.message, onAction)
                is PageState.Preparing -> Preparing(item, state.progress)
                null -> Preparing(item, null)
            }
        }

        AnimatedVisibility(
            ui.chrome && current != null,
            Modifier.align(Alignment.TopCenter),
            enter = fadeIn(tween(155)) + slideInVertically(tween(215)) { -it / 2 },
            exit = fadeOut(tween(130)) + slideOutVertically(tween(170)) { -it / 2 },
        ) {
            TopBar(ui, onAction)
        }
        AnimatedVisibility(
            ui.chrome && current != null,
            Modifier.align(Alignment.BottomCenter),
            enter = fadeIn(tween(155)) + slideInVertically(tween(215)) { it / 2 },
            exit = fadeOut(tween(130)) + slideOutVertically(tween(170)) { it / 2 },
        ) {
            BottomBar(ui, onAction)
        }
        if (snackbar != null) GlassSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = ChromeBottom), GlassPalette.Dark)
    }

    ui.info?.let { info ->
        GlassSheet(
            title = info.name,
            onDismiss = { onAction(ViewerAction.CloseInfo) },
            leading = { Icon(GlassIcons.Info, null, tint = GlassColors.Aqua) },
        ) {
            SelectionContainer {
                Column { info.rows.forEach { (label, value) -> InfoRow(label, value) } }
            }
        }
    }
}

// И на белом PDF, и на тёмном кадре панели имеют один и тот же контраст.
@Composable
internal fun Modifier.stageGlass(shape: RoundedCornerShape = RoundedCornerShape(Radius.xl)): Modifier =
    glass(shape, fill = 0.095f, border = 0.24f, scrim = 0.87f, palette = GlassPalette.Dark)

@Composable
private fun Modifier.stageEdge(top: Boolean): Modifier {
    val dark = GlassColors.Stage.copy(alpha = 0.9f)
    val colors = if (top) listOf(dark, Color.Transparent) else listOf(Color.Transparent, dark)
    val edge = if (top) WindowInsetsSides.Top else WindowInsetsSides.Bottom
    return fillMaxWidth().background(Brush.verticalGradient(colors))
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + edge))
        .padding(horizontal = Spacing.m, vertical = Spacing.s)
}

@Composable
private fun TopBar(ui: ViewerUi, onAction: (ViewerAction) -> Unit) {
    val item = ui.current ?: return
    val multiple = ui.items.size > 1
    BoxWithConstraints(Modifier.stageEdge(top = true), contentAlignment = Alignment.Center) {
        val arrows = multiple && maxWidth >= 480.dp
        val remote = LocalRemoteNav.current
        val focus = remember { FocusRequester() }
        LaunchedEffect(remote) { if (remote) focus.requestFocus() }
        Row(
            Modifier.widthIn(max = 720.dp).fillMaxWidth().stageGlass().heightIn(min = 56.dp).padding(horizontal = Spacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassIconButton(GlassIcons.Back, "Назад", { onAction(ViewerAction.Back) }, Modifier.focusRequester(focus), tint = GlassColors.OnStage)
            Column(Modifier.weight(1f).padding(horizontal = Spacing.s)) {
                Text(
                    item.name, Modifier.semantics { heading() }, color = GlassColors.OnStage, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis,
                )
                val where = if (multiple) "${kindLabel(item.kind)}  ·  ${ui.index + 1} из ${ui.items.size}" else kindLabel(item.kind)
                Text(where, color = GlassPalette.Dark.textMid, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (arrows) {
                GlassIconButton(
                    GlassIcons.Chevron, "Предыдущий файл", { onAction(ViewerAction.Page(ui.index - 1)) },
                    Modifier.rotate(180f), enabled = ui.index > 0, tint = GlassColors.OnStage,
                )
                GlassIconButton(
                    GlassIcons.Chevron, "Следующий файл", { onAction(ViewerAction.Page(ui.index + 1)) },
                    enabled = ui.index < ui.items.lastIndex, tint = GlassColors.OnStage,
                )
            }
            GlassIconButton(GlassIcons.Info, "Подробнее", { onAction(ViewerAction.Info) }, tint = GlassColors.OnStage)
        }
    }
}

private fun kindLabel(kind: ViewKind) = when (kind) {
    ViewKind.IMAGE -> "Изображение"
    ViewKind.VIDEO -> "Видео"
    ViewKind.AUDIO -> "Музыка"
    ViewKind.PDF -> "Документ PDF"
}

@Composable
private fun BottomBar(ui: ViewerUi, onAction: (ViewerAction) -> Unit) {
    Box(Modifier.stageEdge(top = false), contentAlignment = Alignment.Center) {
        val buttons = 2 + listOf(ui.canLocate, ui.canTrash).count { it }
        BoxWithConstraints(
            Modifier.widthIn(max = 120.dp * buttons).fillMaxWidth().stageGlass().padding(Spacing.xs),
        ) {
            val labels = maxWidth >= 84.dp * buttons * LocalDensity.current.fontScale
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                @Composable
                fun action(icon: ImageVector, label: String, command: ViewerAction, ink: Color = GlassColors.OnStage) {
                    val click = { onAction(command) }
                    val enabled = command != ViewerAction.Trash || ui.pendingTrash == null
                    if (labels) ActionButton(icon, label, click, Modifier.weight(1f), tint = ink, enabled = enabled)
                    else GlassIconButton(icon, label, click, Modifier.weight(1f), enabled = enabled, tint = ink)
                }
                action(GlassIcons.Share, "Поделиться", ViewerAction.Share)
                action(GlassIcons.OpenWith, "Открыть в…", ViewerAction.OpenWith)
                if (ui.canLocate) action(GlassIcons.Locate, "В папке", ViewerAction.ShowInFolder)
                if (ui.canTrash) {
                    if (ui.pendingTrash == null) action(GlassIcons.Trash, "В корзину", ViewerAction.Trash, GlassPalette.Dark.danger)
                    else action(GlassIcons.Clock, "В очереди", ViewerAction.Trash, GlassPalette.Dark.textMid)
                }
            }
        }
    }
}

@Composable
private fun Preparing(item: ViewerItem, progress: Float?) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Spinner(progress)
        if (Paths.isRemote(item.path) || progress != null) {
            Spacer(Modifier.height(Spacing.m))
            Text(
                if (progress != null) "Подготовка файла · ${(progress * 100).toInt()}%" else "Готовлю файл…",
                color = GlassColors.OnStage.copy(alpha = 0.8f), fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun Failure(message: String, onAction: (ViewerAction) -> Unit) {
    Box(Modifier.fillMaxSize().padding(chromePadding()), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 450.dp).verticalScroll(rememberScrollState()).padding(Spacing.l),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(Spacing.m),
        ) {
            Icon(GlassIcons.Warning, null, Modifier.size(42.dp), tint = GlassPalette.Dark.amber)
            Message(message)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Spacing.s, Alignment.CenterHorizontally),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                DialogButton("Повторить", { onAction(ViewerAction.Retry) }, accent = true)
                DialogButton("Открыть в…", { onAction(ViewerAction.OpenWith) }, tint = GlassColors.OnStage)
            }
        }
    }
}

/** Где на странице свободно от панелей (и системных полос). */
@Composable
fun chromePadding(): PaddingValues {
    val bars = WindowInsets.safeDrawing.asPaddingValues()
    return PaddingValues(top = bars.calculateTopPadding() + ChromeTop, bottom = bars.calculateBottomPadding() + ChromeBottom)
}

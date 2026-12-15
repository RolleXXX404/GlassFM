package app.glassfm.feature.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.systemBars
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SnackbarHost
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassIconButton
import app.glassfm.core.designsystem.GlassIcons
import app.glassfm.core.designsystem.InfoRow
import app.glassfm.core.designsystem.Spacing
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
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(
    ui: ViewerUi,
    onAction: (ViewerAction) -> Unit,
    page: @Composable (item: ViewerItem, file: String, zoom: ZoomState, active: Boolean) -> Unit,
    snackbar: SnackbarHostState? = null,
) {
    val zooms = remember { HashMap<String, ZoomState>() }
    fun zoomOf(path: String) = zooms.getOrPut(path) { ZoomState() }
    val pager = rememberPagerState(initialPage = ui.index) { ui.items.size }
    val index by rememberUpdatedState(ui.index)
    val action by rememberUpdatedState(onAction)

    // Листание пальцем → в модель; смена страницы моделью (следующий трек, удаление) → пейджер.
    LaunchedEffect(pager) {
        snapshotFlow { pager.settledPage }.collect { p -> if (p != index) action(ViewerAction.Page(p)) }
    }
    LaunchedEffect(ui.index, ui.items.size) {
        if (pager.currentPage != ui.index && ui.index in 0 until pager.pageCount) pager.animateScrollToPage(ui.index)
        // Ушли со страницы — она снова целиком, как в галереях.
        val keep = ui.current?.path
        zooms.forEach { (path, z) -> if (path != keep && z.zoomed) z.reset() }
    }

    val current = ui.current
    Box(Modifier.fillMaxSize().background(GlassColors.Stage)) {
        HorizontalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            key = { ui.items.getOrNull(it)?.path ?: it },
            userScrollEnabled = current == null || !zoomOf(current.path).zoomed,
            beyondViewportPageCount = 1,
        ) { i ->
            val item = ui.items.getOrNull(i) ?: return@HorizontalPager
            when (val state = ui.pages[item.path]) {
                is PageState.Ready -> page(item, state.file, zoomOf(item.path), i == ui.index)
                is PageState.Failed -> Failure(state.message, onAction)
                is PageState.Preparing -> Preparing(item, state.progress)
                null -> Preparing(item, null)
            }
        }

        AnimatedVisibility(
            ui.chrome && current != null,
            Modifier.align(Alignment.TopCenter),
            enter = fadeIn() + slideInVertically { -it / 2 },
            exit = fadeOut() + slideOutVertically { -it / 2 },
        ) {
            TopBar(ui, onAction)
        }
        AnimatedVisibility(
            ui.chrome && current != null,
            Modifier.align(Alignment.BottomCenter),
            enter = fadeIn() + slideInVertically { it / 2 },
            exit = fadeOut() + slideOutVertically { it / 2 },
        ) {
            BottomBar(ui, onAction)
        }
        if (snackbar != null) SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = ChromeBottom))
    }

    ui.info?.let { info ->
        ModalBottomSheet(onDismissRequest = { onAction(ViewerAction.CloseInfo) }, containerColor = GlassColors.Panel) {
            Column(Modifier.padding(horizontal = Spacing.l).padding(bottom = Spacing.xl).navigationBarsPadding()) {
                Text(info.name, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(Spacing.s))
                info.rows.forEach { (k, v) -> InfoRow(k, v) }
            }
        }
    }
}

/** Затемнение под панелями: имя и кнопки читаются на любом снимке. */
private fun scrim(top: Boolean) = Brush.verticalGradient(
    if (top) listOf(GlassColors.Stage.copy(alpha = 0.78f), Color.Transparent) else listOf(Color.Transparent, GlassColors.Stage.copy(alpha = 0.82f)),
)

@Composable
private fun TopBar(ui: ViewerUi, onAction: (ViewerAction) -> Unit) {
    val item = ui.current ?: return
    Row(
        Modifier.fillMaxWidth().background(scrim(top = true)).statusBarsPadding().height(ChromeTop).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlassIconButton(GlassIcons.Back, "Назад", { onAction(ViewerAction.Back) }, tint = GlassColors.OnStage)
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Text(item.name, color = GlassColors.OnStage, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val where = if (ui.items.size > 1) "${ui.index + 1} из ${ui.items.size}" else kindLabel(item.kind)
            Text(where, color = GlassColors.OnStage.copy(alpha = 0.72f), fontSize = 12.sp)
        }
        GlassIconButton(GlassIcons.Info, "Подробнее", { onAction(ViewerAction.Info) }, tint = GlassColors.OnStage)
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
    Row(
        Modifier.fillMaxWidth().background(scrim(top = false)).navigationBarsPadding().height(ChromeBottom).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Action(GlassIcons.Share, "Поделиться") { onAction(ViewerAction.Share) }
        Action(GlassIcons.OpenWith, "Открыть в…") { onAction(ViewerAction.OpenWith) }
        if (ui.canLocate) Action(GlassIcons.Locate, "В папке") { onAction(ViewerAction.ShowInFolder) }
        if (ui.canTrash) Action(GlassIcons.Trash, "В корзину") { onAction(ViewerAction.Trash) }
    }
}

@Composable
private fun Action(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        GlassIconButton(icon, label, onClick, tint = GlassColors.OnStage)
        Text(label, color = GlassColors.OnStage.copy(alpha = 0.78f), fontSize = 11.sp)
    }
}

@Composable
private fun Preparing(item: ViewerItem, progress: Float?) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Spinner(progress)
        if (Paths.isRemote(item.path) || progress != null) {
            Spacer(Modifier.height(Spacing.m))
            Text(
                if (progress != null) "Копирую для просмотра: ${(progress * 100).toInt()}%" else "Готовлю файл…",
                color = GlassColors.OnStage.copy(alpha = 0.8f), fontSize = 14.sp,
            )
        }
    }
}

@Composable
private fun Failure(message: String, onAction: (ViewerAction) -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(GlassIcons.Warning, null, Modifier.size(48.dp), tint = GlassColors.Amber)
        Spacer(Modifier.height(Spacing.m))
        Message(message)
        Spacer(Modifier.height(Spacing.m))
        Row {
            DialogButton("Повторить", { onAction(ViewerAction.Retry) })
            Spacer(Modifier.width(Spacing.s))
            DialogButton("Открыть в другом приложении", { onAction(ViewerAction.OpenWith) }, accent = true)
        }
    }
}

/** Где на странице свободно от панелей (и системных полос). */
@Composable
fun chromePadding(): PaddingValues {
    val bars = WindowInsets.systemBars.asPaddingValues()
    return PaddingValues(top = bars.calculateTopPadding() + ChromeTop, bottom = bars.calculateBottomPadding() + ChromeBottom)
}

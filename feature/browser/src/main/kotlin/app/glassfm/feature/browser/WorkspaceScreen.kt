package app.glassfm.feature.browser

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import app.glassfm.core.designsystem.GlassBackground
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassSnackbarHost
import app.glassfm.core.designsystem.LocalRemoteNav
import app.glassfm.core.designsystem.Radius
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.designsystem.glass
import kotlinx.coroutines.launch

/** Общая для открытых вкладок история прокрутки, переживает переход в просмотр и обратно. */
class WorkspaceScrollState {
    internal val panes = HashMap<Long, ScrollMemory>()
}

/**
 * Рабочая область целиком. Чистая функция состояния: без Android — поэтому она же
 * рисуется на стенде (tools/ui-preview).
 */
@Composable
fun WorkspaceScreen(
    ui: WorkspaceUi,
    onAction: (WsAction) -> Unit,
    snackbar: SnackbarHostState,
    modifier: Modifier = Modifier,
    scrollState: WorkspaceScrollState = remember { WorkspaceScrollState() },
) {
    val memory = scrollState.panes
    // Закрытые панели и вкладки свою прокрутку больше не держат.
    SideEffect { memory.keys.retainAll(ui.panes.keys) }
    val duplicates = ui.dialog as? WsDialog.Duplicates
    if (duplicates != null) {
        DuplicateScreen(duplicates, ui.settings, onAction, modifier)
        return
    }
    // Корень держит фокус, чтобы сочетания клавиш работали сразу. На ТВ — нет: «назад» сначала уводил бы
    // фокус с элемента на невидимый корень (FocusDirection.Exit), а стрелки из корня никуда не ведут.
    val remote = LocalRemoteNav.current
    val focusManager = LocalFocusManager.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (!remote) runCatching { focus.requestFocus() } }
    BoxWithConstraints(
        modifier
            .fillMaxSize().imePadding()
            .onPreviewKeyEvent { e -> keyAction(e, ui)?.let { onAction(it); true } ?: false }
            // Enter без модификаторов — после элемента: элемент в фокусе открывает себя сам.
            .onKeyEvent { e ->
                enterAction(e, ui)?.let { onAction(it); return@onKeyEvent true }
                // На ТВ направляем только неиспользованные стрелки. Поля ввода и списки получают их первыми.
                if (!remote || e.type != KeyEventType.KeyDown || ui.dialog != null ||
                    e.isAltPressed || e.isCtrlPressed || e.isMetaPressed || e.isShiftPressed
                ) return@onKeyEvent false
                val direction = when (e.key) {
                    Key.DirectionRight -> FocusDirection.Right
                    Key.DirectionLeft -> FocusDirection.Left
                    Key.DirectionUp -> FocusDirection.Up
                    Key.DirectionDown -> FocusDirection.Down
                    else -> return@onKeyEvent false
                }
                focusManager.moveFocus(direction)
            }
            .then(if (remote) Modifier else Modifier.focusRequester(focus).focusable()),
    ) {
        // Постоянная панель мест — только на планшете: телефону в альбомной она съедает весь экран.
        // ТВ (960×540 dp) ниже планшетного порога, но с пульта «ящик» неудобен: там — тоже панель.
        val wide = maxWidth >= 840.dp && (maxHeight >= 560.dp || remote)
        val sideBySide = maxWidth > maxHeight || wide
        CompositionLocalProvider(
            LocalRoots provides ui.roots,
            LocalFavoriteFiles provides if (ui.canUseFileFavorites) ui.settings.favoriteFiles else emptySet(),
        ) {
            if (wide) {
                Row(Modifier.fillMaxSize()) {
                    PlacesPanel(
                        ui, onAction, onNavigate = {},
                        Modifier.width(284.dp).padding(start = Spacing.s, top = Spacing.s, bottom = Spacing.s).glass(RoundedCornerShape(Radius.xl), fill = 0.08f),
                    )
                    Box(Modifier.weight(1f)) { Workspace(ui, onAction, snackbar, memory, showPlacesButton = false, sideBySide = true, onPlaces = {}) }
                }
            } else {
                val drawer = rememberDrawerState(DrawerValue.Closed)
                val scope = rememberCoroutineScope()
                ModalNavigationDrawer(
                    drawerState = drawer,
                    // Открывается кнопкой: свайп от края на Android — системный «назад».
                    gesturesEnabled = drawer.isOpen,
                    drawerContent = {
                        ModalDrawerSheet(drawerContainerColor = GlassColors.Panel, modifier = Modifier.width(324.dp)) {
                            GlassBackground(animated = false) {
                                PlacesPanel(
                                    ui, onAction, onNavigate = { scope.launch { drawer.close() } },
                                    modifier = Modifier.glass(RoundedCornerShape(0.dp), fill = 0.045f, scrim = 0.60f),
                                )
                            }
                        }
                    },
                ) {
                    Workspace(ui, onAction, snackbar, memory, showPlacesButton = true, sideBySide = sideBySide, onPlaces = { scope.launch { drawer.open() } })
                }
            }
            WorkspaceDialogs(ui, onAction)
        }
    }
}

@Composable
private fun Workspace(
    ui: WorkspaceUi,
    onAction: (WsAction) -> Unit,
    snackbar: SnackbarHostState,
    memory: HashMap<Long, ScrollMemory>,
    showPlacesButton: Boolean,
    sideBySide: Boolean,
    onPlaces: () -> Unit,
) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        TopBar(ui, onAction, onPlaces, showPlacesButton)
        SearchFilters(ui, onAction)
        TabStrip(ui, onAction)
        if (ui.search == null) NavRow(ui, onAction)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            val tab = ui.activeTab
            val look = ui.paneLook()
            if (tab.panes.size > 1) {
                val panes: @Composable (Modifier) -> Unit = { m ->
                    tab.panes.forEach { id ->
                        val pane = ui.panes[id] ?: return@forEach
                        key(id) {
                            PaneView(
                                pane, look, active = id == tab.activePane, showHeader = true, onAction = onAction,
                                memory = memory.getOrPut(id) { ScrollMemory() },
                                modifier = m.padding(Spacing.xs).glass(RoundedCornerShape(Radius.l), fill = 0.04f, border = 0.12f),
                            )
                        }
                    }
                }
                if (sideBySide) {
                    Row(Modifier.fillMaxSize().padding(horizontal = Spacing.xs)) { panes(Modifier.weight(1f).fillMaxHeight()) }
                } else {
                    Column(Modifier.fillMaxSize().padding(horizontal = Spacing.xs)) { panes(Modifier.weight(1f).fillMaxWidth()) }
                }
            } else {
                ui.panes[tab.activePane]?.let { pane ->
                    key(pane.id) {
                        PaneView(pane, look, active = true, showHeader = false, onAction = onAction, memory = memory.getOrPut(pane.id) { ScrollMemory() }, modifier = Modifier.fillMaxSize())
                    }
                }
            }
            GlassSnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
        BottomBar(ui, onAction, Modifier.widthIn(max = 680.dp))
    }
}

/** Панель занимает собственную высоту. Даже при крупном шрифте последний файл доступен целиком. */
@Composable
private fun BottomBar(ui: WorkspaceUi, onAction: (WsAction) -> Unit, modifier: Modifier) {
    val pane = ui.activePane
    Column(modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
        OperationsPill(ui.operations, onAction, Modifier.padding(horizontal = Spacing.m), interrupted = ui.interrupted.size)
        when {
            ui.pick != null -> PickBanner(ui, onAction)
            ui.incoming != null -> IncomingBanner(ui, onAction)
            pane.selected.isNotEmpty() -> SelectionActions(ui, onAction)
            ui.clipboard != null -> ClipboardBar(ui, onAction)
            ui.search == null && ui.pathEdit == null -> WorkspaceTools(ui, onAction)
        }
    }
}

package app.glassfm.feature.browser

import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch

/** Связка модели с экраном на Android: системное «назад», события, снекбар с «Отменить». */
@Composable
fun WorkspaceRoute(vm: WorkspaceViewModel, scrollState: WorkspaceScrollState, onEvent: (WsEvent) -> Unit) {
    val ui by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val handle by rememberUpdatedState(onEvent)

    // Пока есть что закрыть или куда вернуться — «назад» наш; иначе системный (выход с анимацией).
    BackHandler(enabled = ui.canHandleBack) { vm.handleBack() }

    LaunchedEffect(vm) {
        vm.events.collect { e ->
            when (e) {
                is WsEvent.Snack -> launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val result = snackbar.showSnackbar(
                        message = e.text,
                        actionLabel = when {
                            e.undo -> "Отменить"
                            e.details -> "Подробнее"
                            else -> null
                        },
                        duration = if (e.undo || e.details) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                    if (result == SnackbarResult.ActionPerformed) {
                        vm.onAction(if (e.undo) WsAction.Undo else WsAction.ShowDialog(WsDialog.Operations))
                    }
                }
                else -> handle(e)
            }
        }
    }
    WorkspaceScreen(ui, vm::onAction, snackbar, scrollState = scrollState)
}

val WorkspaceUi.canHandleBack: Boolean
    get() {
        val pane = activePane
        return dialog != null || pathEdit != null || search != null || pane.filter != null || pane.selected.isNotEmpty() ||
            pane.canBack || pane.canUp || tabs.size > 1
    }

package app.glassfm.feature.browser

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import app.glassfm.core.model.ViewMode
import app.glassfm.core.model.folderPath

/**
 * Клавиши Dolphin и Проводника (для клавиатуры, DeX и Chromebook).
 * Пока вводится текст (поиск, фильтр, адрес, диалог), обычные клавиши остаются полю.
 */
fun keyAction(event: KeyEvent, ui: WorkspaceUi): WsAction? {
    if (event.type != KeyEventType.KeyDown) return null
    val ctrl = event.isCtrlPressed
    val shift = event.isShiftPressed
    val alt = event.isAltPressed
    val pane = ui.activePane
    val editing = ui.isEditing
    val hasSelection = pane.selected.isNotEmpty()
    return when (event.key) {
        Key.C -> if (ctrl && !editing) WsAction.Copy() else null
        Key.X -> if (ctrl && !editing) WsAction.Cut() else null
        Key.V -> if (ctrl && !editing) WsAction.Paste else null
        Key.Z -> if (ctrl && !editing) WsAction.Undo else null
        Key.A -> when {
            ctrl && shift && !editing -> WsAction.InvertSelection
            ctrl && !editing -> WsAction.SelectAll
            else -> null
        }
        Key.T -> if (ctrl) WsAction.NewTab() else null
        Key.W -> if (ctrl) WsAction.CloseTab(ui.activeTabId) else null
        Key.Tab -> if (ctrl) {
            val i = ui.tabs.indexOfFirst { it.id == ui.activeTabId }
            val next = ui.tabs[(i + if (shift) ui.tabs.size - 1 else 1) % ui.tabs.size]
            WsAction.SelectTab(next.id)
        } else null
        Key.F -> if (ctrl) WsAction.OpenSearch else null
        Key.I -> if (ctrl) WsAction.SetFilter(pane.filter ?: "") else null
        Key.L -> if (ctrl) WsAction.EditPath(pane.location.folderPath ?: "") else null
        Key.H -> if (ctrl) WsAction.ToggleHidden else null
        Key.D -> if (ctrl && !editing) WsAction.Duplicate() else null
        Key.One -> if (ctrl) WsAction.SetViewMode(ViewMode.LIST) else null
        Key.Two -> if (ctrl) WsAction.SetViewMode(ViewMode.COMPACT) else null
        Key.Three -> if (ctrl) WsAction.SetViewMode(ViewMode.GRID) else null
        Key.DirectionLeft -> if (alt) WsAction.Back else null
        Key.DirectionRight -> if (alt) WsAction.Forward else null
        Key.DirectionUp -> if (alt) WsAction.Up else null
        Key.Enter, Key.NumPadEnter -> if (alt) WsAction.ShowProperties() else null
        Key.Delete -> if (!editing && hasSelection) (if (shift) WsAction.Delete() else WsAction.Trash()) else null
        Key.F2 -> if (!editing && hasSelection) WsAction.AskRename() else null
        Key.Spacebar -> if (!editing && hasSelection) WsAction.QuickLook() else null
        Key.F3 -> WsAction.ToggleSplit
        Key.F5 -> if (hasSelection && ui.split) WsAction.ToOtherPane(move = false) else WsAction.Refresh
        Key.F6 -> if (hasSelection && ui.split) WsAction.ToOtherPane(move = true) else null
        Key.F10 -> WsAction.AskNew(folder = true)
        Key.Backspace -> if (!editing) WsAction.Back else null
        Key.Escape -> when {
            ui.dialog != null -> WsAction.DismissDialog
            ui.pathEdit != null -> WsAction.EditPath(null)
            ui.search != null -> WsAction.CloseSearch
            pane.filter != null -> WsAction.SetFilter(null)
            hasSelection -> WsAction.ClearSelection
            else -> null
        }
        else -> null
    }
}

/**
 * Enter без модификаторов. Ставится после элементов (onKeyEvent корня): элемент в фокусе забирает Enter
 * и открывает себя сам, а сюда событие доходит, только если фокус не на элементе — тогда открывается
 * единственный выделенный. По отпусканию: автоповтор не откроет его несколько раз подряд.
 */
fun enterAction(event: KeyEvent, ui: WorkspaceUi): WsAction? {
    if (event.type != KeyEventType.KeyUp || event.isAltPressed) return null
    if (event.key != Key.Enter && event.key != Key.NumPadEnter) return null
    val pane = ui.activePane
    return if (!ui.isEditing && pane.selectedItems.size == 1) WsAction.OpenItem(pane.id, pane.selectedItems.single()) else null
}

/** Вводится текст (поиск, фильтр, адрес, диалог): обычные клавиши остаются полю. */
private val WorkspaceUi.isEditing: Boolean
    get() = search != null || pathEdit != null || activePane.filter != null || dialog != null

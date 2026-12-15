package app.glassfm.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/*
 * Значки Glass FM: двухтоновые — линия 1.75 со скруглёнными концами и мягкая заливка
 * главной формы (22% того же цвета); мелкие детали — сплошные. 24×24.
 * Сгенерировано из tools/icons/icons.py (там же SVG-лист) — правьте там.
 */

private const val LINE = 0
private const val SOLID = 1
private const val SOFT = 2

private fun icon(name: String, vararg parts: Pair<String, Int>): ImageVector {
    val b = ImageVector.Builder(name = name, defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
    for ((d, kind) in parts) {
        when (kind) {
            SOLID -> b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black))
            SOFT -> b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black), fillAlpha = 0.22f)
            else -> b.addPath(
                pathData = addPathNodes(d),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.75f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }
    return b.build()
}

object GlassIcons {
    /** Меню. */
    val Menu: ImageVector by lazy { icon("Menu", "M4 7 H20 M4 12 H20 M4 17 H14" to LINE) }
    /** Назад. */
    val Back: ImageVector by lazy { icon("Back", "M19 12 H5.5 M11 6 L5 12 L11 18" to LINE) }
    /** Вперёд. */
    val Forward: ImageVector by lazy { icon("Forward", "M5 12 H18.5 M13 6 L19 12 L13 18" to LINE) }
    /** Вверх. */
    val Up: ImageVector by lazy { icon("Up", "M12 19 V5.5 M6 11 L12 5 L18 11" to LINE) }
    /** Дальше. */
    val Chevron: ImageVector by lazy { icon("Chevron", "M9.5 6 L15.5 12 L9.5 18" to LINE) }
    /** Развернуть. */
    val Expand: ImageVector by lazy { icon("Expand", "M6 9.5 L12 15.5 L18 9.5" to LINE) }
    /** Свернуть. */
    val Collapse: ImageVector by lazy { icon("Collapse", "M6 14.5 L12 8.5 L18 14.5" to LINE) }
    /** Закрыть. */
    val Close: ImageVector by lazy { icon("Close", "M6.5 6.5 L17.5 17.5 M17.5 6.5 L6.5 17.5" to LINE) }
    /** Готово. */
    val Done: ImageVector by lazy { icon("Done", "M5 12.6 L9.8 17.4 L19 7.6" to LINE) }
    /** Ещё. */
    val More: ImageVector by lazy { icon("More", "M10.3 5.4 a1.7 1.7 0 1 0 3.4 0 a1.7 1.7 0 1 0 -3.4 0 Z" to SOLID, "M10.3 12 a1.7 1.7 0 1 0 3.4 0 a1.7 1.7 0 1 0 -3.4 0 Z" to SOLID, "M10.3 18.6 a1.7 1.7 0 1 0 3.4 0 a1.7 1.7 0 1 0 -3.4 0 Z" to SOLID) }
    /** Создать. */
    val Plus: ImageVector by lazy { icon("Plus", "M12 5 V19 M5 12 H19" to LINE) }
    /** Поиск. */
    val Search: ImageVector by lazy { icon("Search", "M4.2 10.6 a6.4 6.4 0 1 0 12.8 0 a6.4 6.4 0 1 0 -12.8 0 Z" to SOFT, "M4.2 10.6 a6.4 6.4 0 1 0 12.8 0 a6.4 6.4 0 1 0 -12.8 0 Z M15.3 15.3 L20 20" to LINE) }
    /** Фильтр. */
    val Filter: ImageVector by lazy { icon("Filter", "M4 5.2 H20 L14 12.6 V18.4 L10 20.4 V12.6 Z" to SOFT, "M4 5.2 H20 L14 12.6 V18.4 L10 20.4 V12.6 Z" to LINE) }
    /** Обновить. */
    val Refresh: ImageVector by lazy { icon("Refresh", "M20.2 12 a8.2 8.2 0 1 1 -2.4 -5.8 L20.2 8.6 M20.2 3.8 V8.6 H15.4" to LINE) }
    /** Отменить. */
    val Undo: ImageVector by lazy { icon("Undo", "M9 14.5 L4 9.5 L9 4.5 M4 9.5 H14.5 a5.5 5.5 0 0 1 0 11 H11" to LINE) }
    /** Повторить. */
    val Redo: ImageVector by lazy { icon("Redo", "M15 14.5 L20 9.5 L15 4.5 M20 9.5 H9.5 a5.5 5.5 0 0 0 0 11 H13" to LINE) }
    /** Папка. */
    val Folder: ImageVector by lazy { icon("Folder", "M3 10.5 H21 V17.4 A2.1 2.1 0 0 1 18.9 19.5 H5.1 A2.1 2.1 0 0 1 3 17.4 Z" to SOFT, "M3 7.6 A2.1 2.1 0 0 1 5.1 5.5 H9.3 A1.5 1.5 0 0 1 10.36 5.94 L11.9 7.5 H18.9 A2.1 2.1 0 0 1 21 9.6 V17.4 A2.1 2.1 0 0 1 18.9 19.5 H5.1 A2.1 2.1 0 0 1 3 17.4 Z M3 10.5 H21" to LINE) }
    /** Новая папка. */
    val FolderPlus: ImageVector by lazy { icon("FolderPlus", "M3 10.5 H21 V17.4 A2.1 2.1 0 0 1 18.9 19.5 H5.1 A2.1 2.1 0 0 1 3 17.4 Z" to SOFT, "M3 7.6 A2.1 2.1 0 0 1 5.1 5.5 H9.3 A1.5 1.5 0 0 1 10.36 5.94 L11.9 7.5 H18.9 A2.1 2.1 0 0 1 21 9.6 V17.4 A2.1 2.1 0 0 1 18.9 19.5 H5.1 A2.1 2.1 0 0 1 3 17.4 Z M12 12.2 V17.2 M9.5 14.7 H14.5" to LINE) }
    /** Файл. */
    val File: ImageVector by lazy { icon("File", "M14.2 3 H7.1 A2.1 2.1 0 0 0 5 5.1 V18.9 A2.1 2.1 0 0 0 7.1 21 H16.9 A2.1 2.1 0 0 0 19 18.9 V7.8 Z" to SOFT, "M14.2 3 H7.1 A2.1 2.1 0 0 0 5 5.1 V18.9 A2.1 2.1 0 0 0 7.1 21 H16.9 A2.1 2.1 0 0 0 19 18.9 V7.8 Z M14 3.2 V6.8 A1.2 1.2 0 0 0 15.2 8 H18.8" to LINE) }
    /** Новый файл. */
    val FilePlus: ImageVector by lazy { icon("FilePlus", "M14.2 3 H7.1 A2.1 2.1 0 0 0 5 5.1 V18.9 A2.1 2.1 0 0 0 7.1 21 H16.9 A2.1 2.1 0 0 0 19 18.9 V7.8 Z" to SOFT, "M14.2 3 H7.1 A2.1 2.1 0 0 0 5 5.1 V18.9 A2.1 2.1 0 0 0 7.1 21 H16.9 A2.1 2.1 0 0 0 19 18.9 V7.8 Z M14 3.2 V6.8 A1.2 1.2 0 0 0 15.2 8 H18.8 M12 11.5 V17.5 M9 14.5 H15" to LINE) }
    /** Документ. */
    val Document: ImageVector by lazy { icon("Document", "M14.2 3 H7.1 A2.1 2.1 0 0 0 5 5.1 V18.9 A2.1 2.1 0 0 0 7.1 21 H16.9 A2.1 2.1 0 0 0 19 18.9 V7.8 Z" to SOFT, "M14.2 3 H7.1 A2.1 2.1 0 0 0 5 5.1 V18.9 A2.1 2.1 0 0 0 7.1 21 H16.9 A2.1 2.1 0 0 0 19 18.9 V7.8 Z M14 3.2 V6.8 A1.2 1.2 0 0 0 15.2 8 H18.8 M8.6 12.6 H15.4 M8.6 16.4 H13" to LINE) }
    /** Копировать. */
    val Copy: ImageVector by lazy { icon("Copy", "M10.8 8.6 H18.3 a2.2 2.2 0 0 1 2.2 2.2 V18.8 a2.2 2.2 0 0 1 -2.2 2.2 H10.8 a2.2 2.2 0 0 1 -2.2 -2.2 V10.8 a2.2 2.2 0 0 1 2.2 -2.2 Z" to SOFT, "M10.8 8.6 H18.3 a2.2 2.2 0 0 1 2.2 2.2 V18.8 a2.2 2.2 0 0 1 -2.2 2.2 H10.8 a2.2 2.2 0 0 1 -2.2 -2.2 V10.8 a2.2 2.2 0 0 1 2.2 -2.2 Z M6 15.4 H5.6 A2.1 2.1 0 0 1 3.5 13.3 V5.1 A2.1 2.1 0 0 1 5.6 3 H13.8 A2.1 2.1 0 0 1 15.9 5.1 V5.6" to LINE) }
    /** Вырезать. */
    val Cut: ImageVector by lazy { icon("Cut", "M3.3 6.3 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M3.3 17.7 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z" to SOFT, "M3.3 6.3 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M3.3 17.7 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M20.5 4.2 L8.3 15.7 M14.6 14.2 L20.5 19.8 M8.3 8.3 L12.1 11.8" to LINE) }
    /** Вставить. */
    val Paste: ImageVector by lazy { icon("Paste", "M7.2 4.4 H16.8 a2.4 2.4 0 0 1 2.4 2.4 V19.1 a2.4 2.4 0 0 1 -2.4 2.4 H7.2 a2.4 2.4 0 0 1 -2.4 -2.4 V6.8 a2.4 2.4 0 0 1 2.4 -2.4 Z" to SOFT, "M8.4 4.4 H6.9 A2.1 2.1 0 0 0 4.8 6.5 V19.4 A2.1 2.1 0 0 0 6.9 21.5 H17.1 A2.1 2.1 0 0 0 19.2 19.4 V6.5 A2.1 2.1 0 0 0 17.1 4.4 H15.6 M9.9 2.5 H14.1 a1.3 1.3 0 0 1 1.3 1.3 V5 a1.3 1.3 0 0 1 -1.3 1.3 H9.9 a1.3 1.3 0 0 1 -1.3 -1.3 V3.8 a1.3 1.3 0 0 1 1.3 -1.3 Z" to LINE) }
    /** Удалить. */
    val Trash: ImageVector by lazy { icon("Trash", "M6.2 7 L7.15 19.15 A2 2 0 0 0 9.14 21 H14.86 A2 2 0 0 0 16.85 19.15 L17.8 7 Z" to SOFT, "M6.2 7 L7.15 19.15 A2 2 0 0 0 9.14 21 H14.86 A2 2 0 0 0 16.85 19.15 L17.8 7 Z M3.8 7 H20.2 M9.4 7 V4.9 A1.4 1.4 0 0 1 10.8 3.5 H13.2 A1.4 1.4 0 0 1 14.6 4.9 V7 M10.1 11 V16.8 M13.9 11 V16.8" to LINE) }
    /** Восстановить. */
    val Restore: ImageVector by lazy { icon("Restore", "M3.4 12 a8.6 8.6 0 1 0 17.2 0 a8.6 8.6 0 1 0 -17.2 0 Z" to SOFT, "M3.4 12 a8.6 8.6 0 1 0 2.52 -6.08 L3.4 8.4 M3.4 3.6 V8.4 H8.2 M12 7.8 V12 L14.8 13.6" to LINE) }
    /** Переименовать. */
    val Edit: ImageVector by lazy { icon("Edit", "M16.3 3.9 a2.2 2.2 0 0 1 3.11 3.11 L8.4 18.02 L3.9 19.6 L5.48 15.1 Z" to SOFT, "M16.3 3.9 a2.2 2.2 0 0 1 3.11 3.11 L8.4 18.02 L3.9 19.6 L5.48 15.1 Z M14.3 5.9 L17.6 9.2 M12.5 20 H20" to LINE) }
    /** Поделиться. */
    val Share: ImageVector by lazy { icon("Share", "M15 5.6 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z M3.8 12 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z M15 18.4 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z" to SOFT, "M15 5.6 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z M3.8 12 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z M15 18.4 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z M8.7 10.7 L15.3 6.9 M8.7 13.3 L15.3 17.1" to LINE) }
    /** Свойства. */
    val Info: ImageVector by lazy { icon("Info", "M3 12 a9 9 0 1 0 18 0 a9 9 0 1 0 -18 0 Z" to SOFT, "M3 12 a9 9 0 1 0 18 0 a9 9 0 1 0 -18 0 Z M12 11 V16.6" to LINE, "M10.85 7.7 a1.15 1.15 0 1 0 2.3 0 a1.15 1.15 0 1 0 -2.3 0 Z" to SOLID) }
    /** Внимание. */
    val Warning: ImageVector by lazy { icon("Warning", "M10.27 4.3 L2.75 17.4 A2 2 0 0 0 4.48 20.4 H19.52 A2 2 0 0 0 21.25 17.4 L13.73 4.3 A2 2 0 0 0 10.27 4.3 Z" to SOFT, "M10.27 4.3 L2.75 17.4 A2 2 0 0 0 4.48 20.4 H19.52 A2 2 0 0 0 21.25 17.4 L13.73 4.3 A2 2 0 0 0 10.27 4.3 Z M12 9.4 V13.6" to LINE, "M10.85 16.9 a1.15 1.15 0 1 0 2.3 0 a1.15 1.15 0 1 0 -2.3 0 Z" to SOLID) }
    /** Сжать. */
    val Archive: ImageVector by lazy { icon("Archive", "M4.6 4 H19.4 a1.6 1.6 0 0 1 1.6 1.6 V7 a1.6 1.6 0 0 1 -1.6 1.6 H4.6 a1.6 1.6 0 0 1 -1.6 -1.6 V5.6 a1.6 1.6 0 0 1 1.6 -1.6 Z" to SOFT, "M4.6 8.6 H19.4 V18 A2 2 0 0 1 17.4 20 H6.6 A2 2 0 0 1 4.6 18 Z" to SOFT, "M4.6 4 H19.4 a1.6 1.6 0 0 1 1.6 1.6 V7 a1.6 1.6 0 0 1 -1.6 1.6 H4.6 a1.6 1.6 0 0 1 -1.6 -1.6 V5.6 a1.6 1.6 0 0 1 1.6 -1.6 Z M4.6 8.6 V18 A2 2 0 0 0 6.6 20 H17.4 A2 2 0 0 0 19.4 18 V8.6 M10 12.6 H14" to LINE) }
    /** Распаковать. */
    val Extract: ImageVector by lazy { icon("Extract", "M4.6 4 H19.4 a1.6 1.6 0 0 1 1.6 1.6 V7 a1.6 1.6 0 0 1 -1.6 1.6 H4.6 a1.6 1.6 0 0 1 -1.6 -1.6 V5.6 a1.6 1.6 0 0 1 1.6 -1.6 Z" to SOFT, "M4.6 4 H19.4 a1.6 1.6 0 0 1 1.6 1.6 V7 a1.6 1.6 0 0 1 -1.6 1.6 H4.6 a1.6 1.6 0 0 1 -1.6 -1.6 V5.6 a1.6 1.6 0 0 1 1.6 -1.6 Z M4.6 8.6 V18 A2 2 0 0 0 6.6 20 H17.4 A2 2 0 0 0 19.4 18 V8.6 M12 17.6 V11.6 M9.4 14.1 L12 11.5 L14.6 14.1" to LINE) }
    /** Вкладка. */
    val Tab: ImageVector by lazy { icon("Tab", "M5.5 4.5 H11.6 V9.6 H3 V7 A2.5 2.5 0 0 1 5.5 4.5 Z" to SOFT, "M5.5 4.5 H18.5 a2.5 2.5 0 0 1 2.5 2.5 V17 a2.5 2.5 0 0 1 -2.5 2.5 H5.5 a2.5 2.5 0 0 1 -2.5 -2.5 V7 a2.5 2.5 0 0 1 2.5 -2.5 Z M3 9.6 H21 M11.6 4.5 V9.6" to LINE) }
    /** Разделить окно. */
    val Split: ImageVector by lazy { icon("Split", "M6 4 H12 V20 H6 A2.5 2.5 0 0 1 3.5 17.5 V6.5 A2.5 2.5 0 0 1 6 4 Z" to SOFT, "M6 4 H18 a2.5 2.5 0 0 1 2.5 2.5 V17.5 a2.5 2.5 0 0 1 -2.5 2.5 H6 a2.5 2.5 0 0 1 -2.5 -2.5 V6.5 a2.5 2.5 0 0 1 2.5 -2.5 Z M12 4 V20" to LINE) }
    /** В другую панель. */
    val ToPane: ImageVector by lazy { icon("ToPane", "M15.8 4 H18.3 a2.2 2.2 0 0 1 2.2 2.2 V17.8 a2.2 2.2 0 0 1 -2.2 2.2 H15.8 a2.2 2.2 0 0 1 -2.2 -2.2 V6.2 a2.2 2.2 0 0 1 2.2 -2.2 Z" to SOFT, "M15.8 4 H18.3 a2.2 2.2 0 0 1 2.2 2.2 V17.8 a2.2 2.2 0 0 1 -2.2 2.2 H15.8 a2.2 2.2 0 0 1 -2.2 -2.2 V6.2 a2.2 2.2 0 0 1 2.2 -2.2 Z M3.5 12 H10.4 M7.4 8.6 L10.8 12 L7.4 15.4" to LINE) }
    /** Плитка. */
    val Grid: ImageVector by lazy { icon("Grid", "M6 4 H9 a2 2 0 0 1 2 2 V9 a2 2 0 0 1 -2 2 H6 a2 2 0 0 1 -2 -2 V6 a2 2 0 0 1 2 -2 Z M15 13 H18 a2 2 0 0 1 2 2 V18 a2 2 0 0 1 -2 2 H15 a2 2 0 0 1 -2 -2 V15 a2 2 0 0 1 2 -2 Z" to SOFT, "M6 4 H9 a2 2 0 0 1 2 2 V9 a2 2 0 0 1 -2 2 H6 a2 2 0 0 1 -2 -2 V6 a2 2 0 0 1 2 -2 Z M15 4 H18 a2 2 0 0 1 2 2 V9 a2 2 0 0 1 -2 2 H15 a2 2 0 0 1 -2 -2 V6 a2 2 0 0 1 2 -2 Z M6 13 H9 a2 2 0 0 1 2 2 V18 a2 2 0 0 1 -2 2 H6 a2 2 0 0 1 -2 -2 V15 a2 2 0 0 1 2 -2 Z M15 13 H18 a2 2 0 0 1 2 2 V18 a2 2 0 0 1 -2 2 H15 a2 2 0 0 1 -2 -2 V15 a2 2 0 0 1 2 -2 Z" to LINE) }
    /** Список. */
    val List: ImageVector by lazy { icon("List", "M9.5 6.5 H20 M9.5 12 H20 M9.5 17.5 H20" to LINE, "M3.65 6.5 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID, "M3.65 12 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID, "M3.65 17.5 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID) }
    /** Подробно. */
    val Rows: ImageVector by lazy { icon("Rows", "M5 4.5 H19 a1.5 1.5 0 0 1 1.5 1.5 V7 a1.5 1.5 0 0 1 -1.5 1.5 H5 a1.5 1.5 0 0 1 -1.5 -1.5 V6 a1.5 1.5 0 0 1 1.5 -1.5 Z" to SOFT, "M5 4.5 H19 a1.5 1.5 0 0 1 1.5 1.5 V7 a1.5 1.5 0 0 1 -1.5 1.5 H5 a1.5 1.5 0 0 1 -1.5 -1.5 V6 a1.5 1.5 0 0 1 1.5 -1.5 Z M3.5 12 H20.5 M3.5 16 H20.5 M3.5 20 H14" to LINE) }
    /** Сортировка. */
    val Sort: ImageVector by lazy { icon("Sort", "M4 6 H13 M4 12 H10 M4 18 H7 M17 4 V20 M13.6 16.6 L17 20 L20.4 16.6" to LINE) }
    /** Показать скрытые. */
    val Eye: ImageVector by lazy { icon("Eye", "M2.6 12 C4.8 7.6 8.1 5.6 12 5.6 C15.9 5.6 19.2 7.6 21.4 12 C19.2 16.4 15.9 18.4 12 18.4 C8.1 18.4 4.8 16.4 2.6 12 Z" to SOFT, "M2.6 12 C4.8 7.6 8.1 5.6 12 5.6 C15.9 5.6 19.2 7.6 21.4 12 C19.2 16.4 15.9 18.4 12 18.4 C8.1 18.4 4.8 16.4 2.6 12 Z M8.9 12 a3.1 3.1 0 1 0 6.2 0 a3.1 3.1 0 1 0 -6.2 0 Z" to LINE, "M10.75 12 a1.25 1.25 0 1 0 2.5 0 a1.25 1.25 0 1 0 -2.5 0 Z" to SOLID) }
    /** Скрыть скрытые. */
    val EyeOff: ImageVector by lazy { icon("EyeOff", "M2.6 12 C4.8 7.6 8.1 5.6 12 5.6 C15.9 5.6 19.2 7.6 21.4 12 C19.2 16.4 15.9 18.4 12 18.4 C8.1 18.4 4.8 16.4 2.6 12 Z" to SOFT, "M2.6 12 C4.8 7.6 8.1 5.6 12 5.6 C15.9 5.6 19.2 7.6 21.4 12 C19.2 16.4 15.9 18.4 12 18.4 C8.1 18.4 4.8 16.4 2.6 12 Z M8.9 12 a3.1 3.1 0 1 0 6.2 0 a3.1 3.1 0 1 0 -6.2 0 Z M4 4 L20 20" to LINE) }
    /** Избранное. */
    val Star: ImageVector by lazy { icon("Star", "M12 3.1 L14.41 9.08 L20.84 9.53 L15.9 13.67 L17.47 19.92 L12 16.5 L6.53 19.92 L8.1 13.67 L3.16 9.53 L9.59 9.08 Z" to SOFT, "M12 3.1 L14.41 9.08 L20.84 9.53 L15.9 13.67 L17.47 19.92 L12 16.5 L6.53 19.92 L8.1 13.67 L3.16 9.53 L9.59 9.08 Z" to LINE) }
    /** Память устройства. */
    val Phone: ImageVector by lazy { icon("Phone", "M8.6 2.5 H15.4 a2.6 2.6 0 0 1 2.6 2.6 V18.9 a2.6 2.6 0 0 1 -2.6 2.6 H8.6 a2.6 2.6 0 0 1 -2.6 -2.6 V5.1 a2.6 2.6 0 0 1 2.6 -2.6 Z" to SOFT, "M8.6 2.5 H15.4 a2.6 2.6 0 0 1 2.6 2.6 V18.9 a2.6 2.6 0 0 1 -2.6 2.6 H8.6 a2.6 2.6 0 0 1 -2.6 -2.6 V5.1 a2.6 2.6 0 0 1 2.6 -2.6 Z M10.4 18.4 H13.6" to LINE) }
    /** SD-карта. */
    val SdCard: ImageVector by lazy { icon("SdCard", "M9.2 2.6 H16.9 A2.1 2.1 0 0 1 19 4.7 V19.3 A2.1 2.1 0 0 1 16.9 21.4 H7.1 A2.1 2.1 0 0 1 5 19.3 V6.8 Z" to SOFT, "M9.2 2.6 H16.9 A2.1 2.1 0 0 1 19 4.7 V19.3 A2.1 2.1 0 0 1 16.9 21.4 H7.1 A2.1 2.1 0 0 1 5 19.3 V6.8 Z M10 6.2 V9 M13 6.2 V9 M16 6.2 V9" to LINE) }
    /** USB. */
    val Usb: ImageVector by lazy { icon("Usb", "M12 2.8 V17 M9.6 5.2 L12 2.8 L14.4 5.2 M12 14.2 L7.6 11.4 V8.8 M12 11.6 L16.4 8.8 V7.2 M9.8 19.2 a2.2 2.2 0 1 0 4.4 0 a2.2 2.2 0 1 0 -4.4 0 Z" to LINE, "M6.8 6.6 H8.4 a0.5 0.5 0 0 1 0.5 0.5 V8.7 a0.5 0.5 0 0 1 -0.5 0.5 H6.8 a0.5 0.5 0 0 1 -0.5 -0.5 V7.1 a0.5 0.5 0 0 1 0.5 -0.5 Z" to SOLID, "M15.05 5.9 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID) }
    /** Корень устройства. */
    val Drive: ImageVector by lazy { icon("Drive", "M2.5 12.5 H21.5 V17.4 A2.1 2.1 0 0 1 19.4 19.5 H4.6 A2.1 2.1 0 0 1 2.5 17.4 Z" to SOFT, "M21.5 12.5 H2.5 M5.7 5.6 L2.5 12.5 V17.4 A2.1 2.1 0 0 0 4.6 19.5 H19.4 A2.1 2.1 0 0 0 21.5 17.4 V12.5 L18.3 5.6 A2.1 2.1 0 0 0 16.4 4.5 H7.6 A2.1 2.1 0 0 0 5.7 5.6 Z" to LINE, "M5.5 16 a1.1 1.1 0 1 0 2.2 0 a1.1 1.1 0 1 0 -2.2 0 Z" to SOLID, "M8.9 16 a1.1 1.1 0 1 0 2.2 0 a1.1 1.1 0 1 0 -2.2 0 Z" to SOLID) }
    /** Загрузки. */
    val Download: ImageVector by lazy { icon("Download", "M4.5 14 V18.4 A2.1 2.1 0 0 0 6.6 20.5 H17.4 A2.1 2.1 0 0 0 19.5 18.4 V14 Z" to SOFT, "M12 3.5 V14.5 M7.5 10 L12 14.5 L16.5 10 M4.5 14 V18.4 A2.1 2.1 0 0 0 6.6 20.5 H17.4 A2.1 2.1 0 0 0 19.5 18.4 V14" to LINE) }
    /** Камера. */
    val Camera: ImageVector by lazy { icon("Camera", "M3.5 8.6 A2.1 2.1 0 0 1 5.6 6.5 H7.8 L9.3 4.5 H14.7 L16.2 6.5 H18.4 A2.1 2.1 0 0 1 20.5 8.6 V17.4 A2.1 2.1 0 0 1 18.4 19.5 H5.6 A2.1 2.1 0 0 1 3.5 17.4 Z" to SOFT, "M3.5 8.6 A2.1 2.1 0 0 1 5.6 6.5 H7.8 L9.3 4.5 H14.7 L16.2 6.5 H18.4 A2.1 2.1 0 0 1 20.5 8.6 V17.4 A2.1 2.1 0 0 1 18.4 19.5 H5.6 A2.1 2.1 0 0 1 3.5 17.4 Z M8.4 12.8 a3.6 3.6 0 1 0 7.2 0 a3.6 3.6 0 1 0 -7.2 0 Z" to LINE, "M16.35 9.6 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID) }
    /** Изображения. */
    val Image: ImageVector by lazy { icon("Image", "M6.1 4 H17.9 a2.6 2.6 0 0 1 2.6 2.6 V17.4 a2.6 2.6 0 0 1 -2.6 2.6 H6.1 a2.6 2.6 0 0 1 -2.6 -2.6 V6.6 a2.6 2.6 0 0 1 2.6 -2.6 Z" to SOFT, "M6.1 4 H17.9 a2.6 2.6 0 0 1 2.6 2.6 V17.4 a2.6 2.6 0 0 1 -2.6 2.6 H6.1 a2.6 2.6 0 0 1 -2.6 -2.6 V6.6 a2.6 2.6 0 0 1 2.6 -2.6 Z M3.8 17.2 L8.9 12.1 A1.4 1.4 0 0 1 10.9 12.1 L15.2 16.4 M13.6 14.8 L15.2 13.2 A1.4 1.4 0 0 1 17.2 13.2 L20.2 16.2" to LINE, "M13.7 8.8 a1.7 1.7 0 1 0 3.4 0 a1.7 1.7 0 1 0 -3.4 0 Z" to SOLID) }
    /** Видео. */
    val Video: ImageVector by lazy { icon("Video", "M6 5 H18 a3 3 0 0 1 3 3 V16 a3 3 0 0 1 -3 3 H6 a3 3 0 0 1 -3 -3 V8 a3 3 0 0 1 3 -3 Z" to SOFT, "M6 5 H18 a3 3 0 0 1 3 3 V16 a3 3 0 0 1 -3 3 H6 a3 3 0 0 1 -3 -3 V8 a3 3 0 0 1 3 -3 Z" to LINE, "M10 9.2 V14.8 A0.6 0.6 0 0 0 10.9 15.3 L15.4 12.5 A0.6 0.6 0 0 0 15.4 11.5 L10.9 8.7 A0.6 0.6 0 0 0 10 9.2 Z" to SOLID) }
    /** Аудио. */
    val Music: ImageVector by lazy { icon("Music", "M9 17.6 V5.6 L20 3.6 V15.6" to LINE, "M3.8 17.6 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z M14.8 15.6 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z" to SOLID) }
    /** Приложения. */
    val Package: ImageVector by lazy { icon("Package", "M12 3 L19.8 7.4 L12 11.8 L4.2 7.4 Z" to SOFT, "M12 3 L19.8 7.4 V16.6 L12 21 L4.2 16.6 V7.4 Z M4.2 7.4 L12 11.8 L19.8 7.4 M12 11.8 V21 M8.1 5.2 L15.9 9.6" to LINE) }
    /** Недавние. */
    val Clock: ImageVector by lazy { icon("Clock", "M3 12 a9 9 0 1 0 18 0 a9 9 0 1 0 -18 0 Z" to SOFT, "M3 12 a9 9 0 1 0 18 0 a9 9 0 1 0 -18 0 Z M12 7.2 V12 L15.4 14" to LINE) }
    /** Выделить всё. */
    val SelectAll: ImageVector by lazy { icon("SelectAll", "M9.3 7.5 H14.7 a1.8 1.8 0 0 1 1.8 1.8 V14.7 a1.8 1.8 0 0 1 -1.8 1.8 H9.3 a1.8 1.8 0 0 1 -1.8 -1.8 V9.3 a1.8 1.8 0 0 1 1.8 -1.8 Z" to SOFT, "M4 7 V5.4 A1.4 1.4 0 0 1 5.4 4 H7 M11 4 H13 M17 4 H18.6 A1.4 1.4 0 0 1 20 5.4 V7 M20 11 V13 M20 17 V18.6 A1.4 1.4 0 0 1 18.6 20 H17 M13 20 H11 M7 20 H5.4 A1.4 1.4 0 0 1 4 18.6 V17 M4 13 V11 M9.4 12.2 L11.2 14 L14.8 10.4" to LINE) }
    /** Обратить выделение. */
    val Invert: ImageVector by lazy { icon("Invert", "M7 4 L3 8 L7 12 M3 8 H17 M17 12 L21 16 L17 20 M21 16 H7" to LINE) }
    /** Настройки. */
    val Settings: ImageVector by lazy { icon("Settings", "M12 4.8 L13.35 2.5 L16.09 3.31 L15.95 5.98 L17.09 6.91 L19.68 6.24 L21.03 8.75 L19.05 10.54 L19.2 12 L21.5 13.35 L20.69 16.09 L18.02 15.95 L17.09 17.09 L17.76 19.68 L15.25 21.03 L13.46 19.05 L12 19.2 L10.65 21.5 L7.91 20.69 L8.05 18.02 L6.91 17.09 L4.32 17.76 L2.97 15.25 L4.95 13.46 L4.8 12 L2.5 10.65 L3.31 7.91 L5.98 8.05 L6.91 6.91 L6.24 4.32 L8.75 2.97 L10.54 4.95 Z" to SOFT, "M12 4.8 L13.35 2.5 L16.09 3.31 L15.95 5.98 L17.09 6.91 L19.68 6.24 L21.03 8.75 L19.05 10.54 L19.2 12 L21.5 13.35 L20.69 16.09 L18.02 15.95 L17.09 17.09 L17.76 19.68 L15.25 21.03 L13.46 19.05 L12 19.2 L10.65 21.5 L7.91 20.69 L8.05 18.02 L6.91 17.09 L4.32 17.76 L2.97 15.25 L4.95 13.46 L4.8 12 L2.5 10.65 L3.31 7.91 L5.98 8.05 L6.91 6.91 L6.24 4.32 L8.75 2.97 L10.54 4.95 Z M9 12 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0 Z" to LINE) }
    /** Анализ. */
    val Chart: ImageVector by lazy { icon("Chart", "M13.5 2.9 A8.6 8.6 0 0 1 21.1 10.5 H13.5 Z" to SOFT, "M20.6 14 A8.8 8.8 0 1 1 10 3.4 V14 Z M13.5 2.9 A8.6 8.6 0 0 1 21.1 10.5 H13.5 Z" to LINE) }
    /** Открыть с помощью. */
    val OpenWith: ImageVector by lazy { icon("OpenWith", "M10 6 H6.1 A2.1 2.1 0 0 0 4 8.1 V17.9 A2.1 2.1 0 0 0 6.1 20 H15.9 A2.1 2.1 0 0 0 18 17.9 V14 Z" to SOFT, "M14 4 H20 V10 M20 4 L11 13 M18 14 V17.9 A2.1 2.1 0 0 1 15.9 20 H6.1 A2.1 2.1 0 0 1 4 17.9 V8.1 A2.1 2.1 0 0 1 6.1 6 H10" to LINE) }
    /** Путь. */
    val Link: ImageVector by lazy { icon("Link", "M10 13.8 a4.2 4.2 0 0 0 6.3 0.45 L19 11.5 a4.2 4.2 0 0 0 -5.94 -5.94 L11.7 6.9 M14 10.2 a4.2 4.2 0 0 0 -6.3 -0.45 L5 12.5 a4.2 4.2 0 0 0 5.94 5.94 L12.3 17.1" to LINE) }
    /** Редактор. */
    val Code: ImageVector by lazy { icon("Code", "M8 7.2 L3.2 12 L8 16.8 M16 7.2 L20.8 12 L16 16.8 M13.6 4.6 L10.4 19.4" to LINE) }
    /** Защищено. */
    val Lock: ImageVector by lazy { icon("Lock", "M7 10.4 H17 a2.4 2.4 0 0 1 2.4 2.4 V18.6 a2.4 2.4 0 0 1 -2.4 2.4 H7 a2.4 2.4 0 0 1 -2.4 -2.4 V12.8 a2.4 2.4 0 0 1 2.4 -2.4 Z" to SOFT, "M7 10.4 H17 a2.4 2.4 0 0 1 2.4 2.4 V18.6 a2.4 2.4 0 0 1 -2.4 2.4 H7 a2.4 2.4 0 0 1 -2.4 -2.4 V12.8 a2.4 2.4 0 0 1 2.4 -2.4 Z M8 10.4 V7.4 a4 4 0 0 1 8 0 V10.4" to LINE, "M10.5 15.4 a1.5 1.5 0 1 0 3 0 a1.5 1.5 0 1 0 -3 0 Z" to SOLID) }
    /** Shizuku. */
    val Shield: ImageVector by lazy { icon("Shield", "M12 3.2 L19.2 6.1 V11.4 C19.2 15.9 16.3 19.3 12 20.8 C7.7 19.3 4.8 15.9 4.8 11.4 V6.1 Z" to SOFT, "M12 3.2 L19.2 6.1 V11.4 C19.2 15.9 16.3 19.3 12 20.8 C7.7 19.3 4.8 15.9 4.8 11.4 V6.1 Z M8.8 12 L11 14.2 L15.3 9.9" to LINE) }
    /** Ярлык. */
    val Pin: ImageVector by lazy { icon("Pin", "M9 4 H15 L14.2 9.4 L17.6 12.6 A1 1 0 0 1 16.9 14.4 H7.1 A1 1 0 0 1 6.4 12.6 L9.8 9.4 Z" to SOFT, "M9 4 H15 L14.2 9.4 L17.6 12.6 A1 1 0 0 1 16.9 14.4 H7.1 A1 1 0 0 1 6.4 12.6 L9.8 9.4 Z M12 14.4 V20.6 M7.8 4 H16.2" to LINE) }
    /** Сеть. */
    val Server: ImageVector by lazy { icon("Server", "M5.2 3.5 H18.8 a2.2 2.2 0 0 1 2.2 2.2 V8.3 a2.2 2.2 0 0 1 -2.2 2.2 H5.2 a2.2 2.2 0 0 1 -2.2 -2.2 V5.7 a2.2 2.2 0 0 1 2.2 -2.2 Z M5.2 13.5 H18.8 a2.2 2.2 0 0 1 2.2 2.2 V18.3 a2.2 2.2 0 0 1 -2.2 2.2 H5.2 a2.2 2.2 0 0 1 -2.2 -2.2 V15.7 a2.2 2.2 0 0 1 2.2 -2.2 Z" to SOFT, "M5.2 3.5 H18.8 a2.2 2.2 0 0 1 2.2 2.2 V8.3 a2.2 2.2 0 0 1 -2.2 2.2 H5.2 a2.2 2.2 0 0 1 -2.2 -2.2 V5.7 a2.2 2.2 0 0 1 2.2 -2.2 Z M5.2 13.5 H18.8 a2.2 2.2 0 0 1 2.2 2.2 V18.3 a2.2 2.2 0 0 1 -2.2 2.2 H5.2 a2.2 2.2 0 0 1 -2.2 -2.2 V15.7 a2.2 2.2 0 0 1 2.2 -2.2 Z M11.5 7 H17.5 M11.5 17 H17.5" to LINE, "M5.75 7 a1.15 1.15 0 1 0 2.3 0 a1.15 1.15 0 1 0 -2.3 0 Z" to SOLID, "M5.75 17 a1.15 1.15 0 1 0 2.3 0 a1.15 1.15 0 1 0 -2.3 0 Z" to SOLID) }
    /** Найти в сети. */
    val Radar: ImageVector by lazy { icon("Radar", "M3.4 12 a8.6 8.6 0 1 0 17.2 0 a8.6 8.6 0 1 0 -17.2 0 Z" to SOFT, "M3.4 12 a8.6 8.6 0 1 0 17.2 0 a8.6 8.6 0 1 0 -17.2 0 Z M7.6 12 a4.4 4.4 0 1 0 8.8 0 a4.4 4.4 0 1 0 -8.8 0 Z M12 12 L18.08 5.92" to LINE, "M10.7 12 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0 Z" to SOLID, "M15 15.5 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0 Z" to SOLID) }
    /** Контрольные суммы. */
    val Hash: ImageVector by lazy { icon("Hash", "M5 9 H19 M5 15 H19 M10 4 L8 20 M16 4 L14 20" to LINE) }
    /** Показать в папке. */
    val Locate: ImageVector by lazy { icon("Locate", "M4.8 12 a7.2 7.2 0 1 0 14.4 0 a7.2 7.2 0 1 0 -14.4 0 Z" to SOFT, "M4.8 12 a7.2 7.2 0 1 0 14.4 0 a7.2 7.2 0 1 0 -14.4 0 Z M12 2.5 V4.8 M12 19.2 V21.5 M2.5 12 H4.8 M19.2 12 H21.5" to LINE, "M9.4 12 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z" to SOLID) }
    /** Текст. */
    val Text: ImageVector by lazy { icon("Text", "M4.5 7.2 V5 H19.5 V7.2 M12 5 V19 M9 19 H15" to LINE) }
    /** Перенос строк. */
    val Wrap: ImageVector by lazy { icon("Wrap", "M4 6 H20 M4 12 H16.6 a3.2 3.2 0 0 1 0 6.4 H12.6 M14.6 16.4 L12.6 18.4 L14.6 20.4 M4 18.4 H9" to LINE) }
    /** Сохранить. */
    val Save: ImageVector by lazy { icon("Save", "M5.1 3.5 H15.6 L20.5 8.4 V18.9 A1.6 1.6 0 0 1 18.9 20.5 H5.1 A1.6 1.6 0 0 1 3.5 18.9 V5.1 A1.6 1.6 0 0 1 5.1 3.5 Z" to SOFT, "M5.1 3.5 H15.6 L20.5 8.4 V18.9 A1.6 1.6 0 0 1 18.9 20.5 H5.1 A1.6 1.6 0 0 1 3.5 18.9 V5.1 A1.6 1.6 0 0 1 5.1 3.5 Z M7.6 3.5 V7.6 H14.4 V3.5 M7.6 20.5 V14.6 A1 1 0 0 1 8.6 13.6 H15.4 A1 1 0 0 1 16.4 14.6 V20.5" to LINE) }
    /** Клавиши. */
    val Keyboard: ImageVector by lazy { icon("Keyboard", "M5.2 5.8 H18.8 a2.4 2.4 0 0 1 2.4 2.4 V15.8 a2.4 2.4 0 0 1 -2.4 2.4 H5.2 a2.4 2.4 0 0 1 -2.4 -2.4 V8.2 a2.4 2.4 0 0 1 2.4 -2.4 Z" to SOFT, "M5.2 5.8 H18.8 a2.4 2.4 0 0 1 2.4 2.4 V15.8 a2.4 2.4 0 0 1 -2.4 2.4 H5.2 a2.4 2.4 0 0 1 -2.4 -2.4 V8.2 a2.4 2.4 0 0 1 2.4 -2.4 Z M9.4 14.4 H14.6" to LINE, "M5.65 9.8 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID, "M9.25 9.8 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID, "M12.85 9.8 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID, "M16.45 9.8 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID, "M5.65 14.4 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID, "M16.45 14.4 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID) }
    /** Светлая тема. */
    val Sun: ImageVector by lazy { icon("Sun", "M7.7 12 a4.3 4.3 0 1 0 8.6 0 a4.3 4.3 0 1 0 -8.6 0 Z" to SOFT, "M7.7 12 a4.3 4.3 0 1 0 8.6 0 a4.3 4.3 0 1 0 -8.6 0 Z M12 2.6 V4.4 M12 19.6 V21.4 M2.6 12 H4.4 M19.6 12 H21.4 M5.35 5.35 L6.62 6.62 M17.38 17.38 L18.65 18.65 M5.35 18.65 L6.62 17.38 M17.38 6.62 L18.65 5.35" to LINE) }
    /** Тёмная тема. */
    val Moon: ImageVector by lazy { icon("Moon", "M20.6 14.6 A8.6 8.6 0 1 1 9.4 3.4 A6.8 6.8 0 0 0 20.6 14.6 Z" to SOFT, "M20.6 14.6 A8.6 8.6 0 1 1 9.4 3.4 A6.8 6.8 0 0 0 20.6 14.6 Z" to LINE, "M17.4 3.3 Q17.82 4.78 19.3 5.2 Q17.82 5.62 17.4 7.1 Q16.98 5.62 15.5 5.2 Q16.98 4.78 17.4 3.3 Z" to SOLID) }
    /** Воспроизвести. */
    val Play: ImageVector by lazy { icon("Play", "M8.2 5.6 V18.4 A1 1 0 0 0 9.7 19.26 L19.9 12.86 A1 1 0 0 0 19.9 11.14 L9.7 4.74 A1 1 0 0 0 8.2 5.6 Z" to SOLID) }
    /** Следующий. */
    val SkipNext: ImageVector by lazy { icon("SkipNext", "M5.6 6.3 V17.7 A1 1 0 0 0 7.1 18.56 L15.5 13.3 A1.5 1.5 0 0 0 15.5 10.7 L7.1 5.44 A1 1 0 0 0 5.6 6.3 Z" to SOLID, "M18.6 5.6 V18.4" to LINE) }
    /** Предыдущий. */
    val SkipPrev: ImageVector by lazy { icon("SkipPrev", "M18.4 6.3 V17.7 A1 1 0 0 1 16.9 18.56 L8.5 13.3 A1.5 1.5 0 0 1 8.5 10.7 L16.9 5.44 A1 1 0 0 1 18.4 6.3 Z" to SOLID, "M5.4 5.6 V18.4" to LINE) }
    /** Пауза. */
    val Pause: ImageVector by lazy { icon("Pause", "M7.5 4.8 H8.7 a1.5 1.5 0 0 1 1.5 1.5 V17.7 a1.5 1.5 0 0 1 -1.5 1.5 H7.5 a1.5 1.5 0 0 1 -1.5 -1.5 V6.3 a1.5 1.5 0 0 1 1.5 -1.5 Z M15.3 4.8 H16.5 a1.5 1.5 0 0 1 1.5 1.5 V17.7 a1.5 1.5 0 0 1 -1.5 1.5 H15.3 a1.5 1.5 0 0 1 -1.5 -1.5 V6.3 a1.5 1.5 0 0 1 1.5 -1.5 Z" to SOFT, "M7.5 4.8 H8.7 a1.5 1.5 0 0 1 1.5 1.5 V17.7 a1.5 1.5 0 0 1 -1.5 1.5 H7.5 a1.5 1.5 0 0 1 -1.5 -1.5 V6.3 a1.5 1.5 0 0 1 1.5 -1.5 Z M15.3 4.8 H16.5 a1.5 1.5 0 0 1 1.5 1.5 V17.7 a1.5 1.5 0 0 1 -1.5 1.5 H15.3 a1.5 1.5 0 0 1 -1.5 -1.5 V6.3 a1.5 1.5 0 0 1 1.5 -1.5 Z" to LINE) }
    /** Искры. */
    val Sparkles: ImageVector by lazy { icon("Sparkles", "M10 5.8 Q11.58 11.42 17.2 13 Q11.58 14.58 10 20.2 Q8.42 14.58 2.8 13 Q8.42 11.42 10 5.8 Z" to SOFT, "M10 5.8 Q11.58 11.42 17.2 13 Q11.58 14.58 10 20.2 Q8.42 14.58 2.8 13 Q8.42 11.42 10 5.8 Z" to LINE, "M18 2.8 Q18.57 4.83 20.6 5.4 Q18.57 5.97 18 8 Q17.43 5.97 15.4 5.4 Q17.43 4.83 18 2.8 Z" to SOLID, "M18.6 16.1 Q18.97 17.43 20.3 17.8 Q18.97 18.17 18.6 19.5 Q18.23 18.17 16.9 17.8 Q18.23 17.43 18.6 16.1 Z" to SOLID) }
    /** Оформление. */
    val Palette: ImageVector by lazy { icon("Palette", "M12 3 A9 9 0 0 0 12 21 A2 2 0 0 0 13.6 17.8 A2 2 0 0 1 15.2 14.6 H17.6 A3.4 3.4 0 0 0 21 11.2 C21 6.6 17 3 12 3 Z" to SOFT, "M12 3 A9 9 0 0 0 12 21 A2 2 0 0 0 13.6 17.8 A2 2 0 0 1 15.2 14.6 H17.6 A3.4 3.4 0 0 0 21 11.2 C21 6.6 17 3 12 3 Z" to LINE, "M6.25 11.4 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID, "M8.85 7.4 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID, "M13.45 7.4 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID, "M16.05 10.8 a1.35 1.35 0 1 0 2.7 0 a1.35 1.35 0 1 0 -2.7 0 Z" to SOLID) }
}

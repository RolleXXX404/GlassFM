package app.glassfm.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/*
 * Значки Glass FM: двухтоновые — линия 1.85 со скруглёнными концами и мягкая заливка
 * главной формы (24% того же цвета); мелкие детали — сплошные. 24×24.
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
            SOFT -> b.addPath(pathData = addPathNodes(d), fill = SolidColor(Color.Black), fillAlpha = 0.24f)
            else -> b.addPath(
                pathData = addPathNodes(d),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.85f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
    }
    return b.build()
}

object GlassIcons {
    /** Места. */
    val Menu: ImageVector by lazy { icon("Menu", "M6 4 H9 V20 H6 Q3 20 3 17 V7 Q3 4 6 4 Z" to SOFT, "M6.5 3.5 H17.5 a4 4 0 0 1 4 4 V16.5 a4 4 0 0 1 -4 4 H6.5 a4 4 0 0 1 -4 -4 V7.5 a4 4 0 0 1 4 -4 Z M9 4 V20 M5.5 8 H6 M5.5 12 H6" to LINE) }
    /** Назад. */
    val Back: ImageVector by lazy { icon("Back", "M20 12 H4 M11 5 L4 12 L11 19" to LINE) }
    /** Вперёд. */
    val Forward: ImageVector by lazy { icon("Forward", "M4 12 H20 M13 5 L20 12 L13 19" to LINE) }
    /** На уровень выше. */
    val Up: ImageVector by lazy { icon("Up", "M12 20 V4 M5 11 L12 4 L19 11" to LINE) }
    /** Дальше. */
    val Chevron: ImageVector by lazy { icon("Chevron", "M9.5 6.8 L14.7 12 L9.5 17.2" to LINE) }
    /** Развернуть. */
    val Expand: ImageVector by lazy { icon("Expand", "M6 9 L12 15 L18 9" to LINE) }
    /** Свернуть. */
    val Collapse: ImageVector by lazy { icon("Collapse", "M6 15 L12 9 L18 15" to LINE) }
    /** Закрыть. */
    val Close: ImageVector by lazy { icon("Close", "M6 6 L18 18 M6 18 L18 6" to LINE) }
    /** Готово. */
    val Done: ImageVector by lazy { icon("Done", "M4.4 12.3 L9.6 17.5 L20 6.8" to LINE) }
    /** Ещё. */
    val More: ImageVector by lazy { icon("More", "M3.15 12 a1.85 1.85 0 1 0 3.7 0 a1.85 1.85 0 1 0 -3.7 0 Z" to SOLID, "M10.15 12 a1.85 1.85 0 1 0 3.7 0 a1.85 1.85 0 1 0 -3.7 0 Z" to SOLID, "M17.15 12 a1.85 1.85 0 1 0 3.7 0 a1.85 1.85 0 1 0 -3.7 0 Z" to SOLID) }
    /** Создать. */
    val Plus: ImageVector by lazy { icon("Plus", "M12 4 V20 M4 12 H20" to LINE) }
    /** Поиск. */
    val Search: ImageVector by lazy { icon("Search", "M3.05 10.4 a7.35 7.35 0 1 0 14.7 0 a7.35 7.35 0 1 0 -14.7 0 Z" to SOFT, "M3.05 10.4 a7.35 7.35 0 1 0 14.7 0 a7.35 7.35 0 1 0 -14.7 0 Z M15.8 15.8 L21 21" to LINE, "M6.9 10.1 Q7 8.1 9 7.2" to LINE) }
    /** Фильтр. */
    val Filter: ImageVector by lazy { icon("Filter", "M3 5 H21 L14.1 13 V18.1 L9.9 20.5 V13 Z" to SOFT, "M3 5 H21 L14.1 13 V18.1 L9.9 20.5 V13 Z M7 9 H17" to LINE) }
    /** Обновить. */
    val Refresh: ImageVector by lazy { icon("Refresh", "M20.5 8.7 A9 9 0 0 0 4 8 M20.5 3.5 V8.7 H15.3 M3.5 15.3 A9 9 0 0 0 20 16 M3.5 20.5 V15.3 H8.7" to LINE) }
    /** Отменить. */
    val Undo: ImageVector by lazy { icon("Undo", "M9 4.5 L3.5 10 L9 15.5 M4.5 10 H14 Q20.5 10 20.5 16.5 V19" to LINE) }
    /** Повторить. */
    val Redo: ImageVector by lazy { icon("Redo", "M15 4.5 L20.5 10 L15 15.5 M19.5 10 H10 Q3.5 10 3.5 16.5 V19" to LINE) }
    /** Папка. */
    val Folder: ImageVector by lazy { icon("Folder", "M2.5 11 H10 Q11.5 11 12.7 10 H21.5 V16.5 Q21.5 20 18 20 H6 Q2.5 20 2.5 16.5 Z" to SOFT, "M2.5 8 Q2.5 4.2 6.3 4.2 H9 Q10.5 4.2 11.5 5.6 L12.6 7 H18 Q21.5 7 21.5 10.5 V16.5 Q21.5 20 18 20 H6 Q2.5 20 2.5 16.5 Z M3 11 H10 Q11.5 11 12.7 10 H21" to LINE) }
    /** Новая папка. */
    val FolderPlus: ImageVector by lazy { icon("FolderPlus", "M2.5 11 H10 Q11.5 11 12.7 10 H21.5 V16.5 Q21.5 20 18 20 H6 Q2.5 20 2.5 16.5 Z" to SOFT, "M2.5 8 Q2.5 4.2 6.3 4.2 H9 Q10.5 4.2 11.5 5.6 L12.6 7 H18 Q21.5 7 21.5 10.5 V16.5 Q21.5 20 18 20 H6 Q2.5 20 2.5 16.5 Z M12 10 V16.5 M8.75 13.25 H15.25" to LINE) }
    /** Файл. */
    val File: ImageVector by lazy { icon("File", "M5 6.5 Q5 2.5 9 2.5 H14.3 L20 8.2 V17.5 Q20 21.5 16 21.5 H9 Q5 21.5 5 17.5 Z" to SOFT, "M14 3 V6 Q14 8.5 16.5 8.5 H19.5 Z" to SOLID, "M5 6.5 Q5 2.5 9 2.5 H14.3 L20 8.2 V17.5 Q20 21.5 16 21.5 H9 Q5 21.5 5 17.5 Z M14 3 V6 Q14 8.5 16.5 8.5 H19.5 " to LINE) }
    /** Новый файл. */
    val FilePlus: ImageVector by lazy { icon("FilePlus", "M5 6.5 Q5 2.5 9 2.5 H14.3 L20 8.2 V17.5 Q20 21.5 16 21.5 H9 Q5 21.5 5 17.5 Z" to SOFT, "M14 3 V6 Q14 8.5 16.5 8.5 H19.5 Z" to SOLID, "M5 6.5 Q5 2.5 9 2.5 H14.3 L20 8.2 V17.5 Q20 21.5 16 21.5 H9 Q5 21.5 5 17.5 Z M14 3 V6 Q14 8.5 16.5 8.5 H19.5 M12.5 11 V17.5 M9.25 14.25 H15.75" to LINE) }
    /** Документ. */
    val Document: ImageVector by lazy { icon("Document", "M5 6.5 Q5 2.5 9 2.5 H14.3 L20 8.2 V17.5 Q20 21.5 16 21.5 H9 Q5 21.5 5 17.5 Z" to SOFT, "M14 3 V6 Q14 8.5 16.5 8.5 H19.5 Z" to SOLID, "M5 6.5 Q5 2.5 9 2.5 H14.3 L20 8.2 V17.5 Q20 21.5 16 21.5 H9 Q5 21.5 5 17.5 Z M14 3 V6 Q14 8.5 16.5 8.5 H19.5 M9 12.4 H16 M9 16.3 H13.5" to LINE) }
    /** Копировать. */
    val Copy: ImageVector by lazy { icon("Copy", "M11.6 8 H17.7 a3.6 3.6 0 0 1 3.6 3.6 V17.7 a3.6 3.6 0 0 1 -3.6 3.6 H11.6 a3.6 3.6 0 0 1 -3.6 -3.6 V11.6 a3.6 3.6 0 0 1 3.6 -3.6 Z" to SOFT, "M11.6 8 H17.7 a3.6 3.6 0 0 1 3.6 3.6 V17.7 a3.6 3.6 0 0 1 -3.6 3.6 H11.6 a3.6 3.6 0 0 1 -3.6 -3.6 V11.6 a3.6 3.6 0 0 1 3.6 -3.6 Z M5 15.5 Q2.7 15.1 2.7 12 V6.3 Q2.7 2.7 6.3 2.7 H12 Q15.1 2.7 15.5 5" to LINE) }
    /** Вырезать. */
    val Cut: ImageVector by lazy { icon("Cut", "M2.9 6 a3.1 3.1 0 1 0 6.2 0 a3.1 3.1 0 1 0 -6.2 0 Z M2.9 18 a3.1 3.1 0 1 0 6.2 0 a3.1 3.1 0 1 0 -6.2 0 Z" to SOFT, "M2.9 6 a3.1 3.1 0 1 0 6.2 0 a3.1 3.1 0 1 0 -6.2 0 Z M2.9 18 a3.1 3.1 0 1 0 6.2 0 a3.1 3.1 0 1 0 -6.2 0 Z M8.5 16.1 L21 4 M8.5 7.9 L12.7 12 M16 15 L21 20" to LINE) }
    /** Вставить. */
    val Paste: ImageVector by lazy { icon("Paste", "M10 2.5 H14 a2 2 0 0 1 2 2 V5.3 a2 2 0 0 1 -2 2 H10 a2 2 0 0 1 -2 -2 V4.5 a2 2 0 0 1 2 -2 Z" to SOFT, "M10 2.5 H14 a2 2 0 0 1 2 2 V5.3 a2 2 0 0 1 -2 2 H10 a2 2 0 0 1 -2 -2 V4.5 a2 2 0 0 1 2 -2 Z M8 4.6 H7 Q4.2 4.6 4.2 8 V18 Q4.2 21.5 7.7 21.5 H16.3 Q19.8 21.5 19.8 18 V8 Q19.8 4.6 16 4.6 M9 12 H15 M9 16 H13" to LINE) }
    /** Удалить. */
    val Trash: ImageVector by lazy { icon("Trash", "M5.1 6.8 L6 18 Q6.2 21 9.1 21 H14.9 Q17.8 21 18 18 L18.9 6.8 Z" to SOFT, "M5.1 6.8 L6 18 Q6.2 21 9.1 21 H14.9 Q17.8 21 18 18 L18.9 6.8 Z M3 6.8 H21 M8.6 6 V5 Q8.6 2.8 10.8 2.8 H13.2 Q15.4 2.8 15.4 5 V6 M10 11 V16.5 M14 11 V16.5" to LINE) }
    /** Восстановить. */
    val Restore: ImageVector by lazy { icon("Restore", "M3 12 a9 9 0 1 0 18 0 a9 9 0 1 0 -18 0 Z" to SOFT, "M3 8.8 A9 9 0 1 1 3.5 15.5 M3 3.6 V8.8 H8.3 M12 7 V12 L15.5 14.2" to LINE) }
    /** Переименовать. */
    val Edit: ImageVector by lazy { icon("Edit", "M4 15.4 L15.8 3.6 Q17.8 1.6 20 3.8 Q22.2 6 20.2 8 L8.4 19.8 L3 21 Z" to SOFT, "M4 15.4 L15.8 3.6 Q17.8 1.6 20 3.8 Q22.2 6 20.2 8 L8.4 19.8 L3 21 Z M13.4 6 L17.7 10.3 M13.5 20.5 H21" to LINE) }
    /** Поделиться. */
    val Share: ImageVector by lazy { icon("Share", "M3.1 12 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M14.9 5.5 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M14.9 18.5 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z" to SOFT, "M3.1 12 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M14.9 5.5 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M14.9 18.5 a2.9 2.9 0 1 0 5.8 0 a2.9 2.9 0 1 0 -5.8 0 Z M8.5 10.5 L15.2 6.8 M8.5 13.5 L15.2 17.2" to LINE) }
    /** Свойства. */
    val Info: ImageVector by lazy { icon("Info", "M2.6 12 a9.4 9.4 0 1 0 18.8 0 a9.4 9.4 0 1 0 -18.8 0 Z" to SOFT, "M2.6 12 a9.4 9.4 0 1 0 18.8 0 a9.4 9.4 0 1 0 -18.8 0 Z M10.5 11 H12 V16.7 M10.3 16.7 H13.7" to LINE, "M10.7 7.4 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0 Z" to SOLID) }
    /** Внимание. */
    val Warning: ImageVector by lazy { icon("Warning", "M9.9 4.3 Q12 0.8 14.1 4.3 L21.5 17.1 Q23.2 20.7 19 20.7 H5 Q0.8 20.7 2.5 17.1 Z" to SOFT, "M9.9 4.3 Q12 0.8 14.1 4.3 L21.5 17.1 Q23.2 20.7 19 20.7 H5 Q0.8 20.7 2.5 17.1 Z M12 9 V13.2" to LINE, "M10.8 17 a1.2 1.2 0 1 0 2.4 0 a1.2 1.2 0 1 0 -2.4 0 Z" to SOLID) }
    /** Сжать. */
    val Archive: ImageVector by lazy { icon("Archive", "M4.6 3.5 H19.4 a1.9 1.9 0 0 1 1.9 1.9 V6.9 a1.9 1.9 0 0 1 -1.9 1.9 H4.6 a1.9 1.9 0 0 1 -1.9 -1.9 V5.4 a1.9 1.9 0 0 1 1.9 -1.9 Z" to SOFT, "M4.6 3.5 H19.4 a1.9 1.9 0 0 1 1.9 1.9 V6.9 a1.9 1.9 0 0 1 -1.9 1.9 H4.6 a1.9 1.9 0 0 1 -1.9 -1.9 V5.4 a1.9 1.9 0 0 1 1.9 -1.9 Z M4.2 9 V17 Q4.2 20.5 7.7 20.5 H16.3 Q19.8 20.5 19.8 17 V9 M9.2 13.2 H14.8" to LINE) }
    /** Распаковать. */
    val Extract: ImageVector by lazy { icon("Extract", "M4.6 3.5 H19.4 a1.9 1.9 0 0 1 1.9 1.9 V6.9 a1.9 1.9 0 0 1 -1.9 1.9 H4.6 a1.9 1.9 0 0 1 -1.9 -1.9 V5.4 a1.9 1.9 0 0 1 1.9 -1.9 Z" to SOFT, "M4.6 3.5 H19.4 a1.9 1.9 0 0 1 1.9 1.9 V6.9 a1.9 1.9 0 0 1 -1.9 1.9 H4.6 a1.9 1.9 0 0 1 -1.9 -1.9 V5.4 a1.9 1.9 0 0 1 1.9 -1.9 Z M4.2 9 V17 Q4.2 20.5 7.7 20.5 H16.3 Q19.8 20.5 19.8 17 V9 M12 17.6 V11.7 M9.4 14.3 L12 11.7 L14.6 14.3" to LINE) }
    /** Вкладка. */
    val Tab: ImageVector by lazy { icon("Tab", "M11 3 H17.8 a3.5 3.5 0 0 1 3.5 3.5 V13.5 a3.5 3.5 0 0 1 -3.5 3.5 H11 a3.5 3.5 0 0 1 -3.5 -3.5 V6.5 a3.5 3.5 0 0 1 3.5 -3.5 Z" to SOFT, "M11 3 H17.8 a3.5 3.5 0 0 1 3.5 3.5 V13.5 a3.5 3.5 0 0 1 -3.5 3.5 H11 a3.5 3.5 0 0 1 -3.5 -3.5 V6.5 a3.5 3.5 0 0 1 3.5 -3.5 Z M3 7.5 V17.3 Q3 21 6.7 21 H16 M11.6 10 H17.2 M14.4 7.2 V12.8" to LINE) }
    /** Разделить окно. */
    val Split: ImageVector by lazy { icon("Split", "M5.7 4 H7.4 a2.7 2.7 0 0 1 2.7 2.7 V17.3 a2.7 2.7 0 0 1 -2.7 2.7 H5.7 a2.7 2.7 0 0 1 -2.7 -2.7 V6.7 a2.7 2.7 0 0 1 2.7 -2.7 Z" to SOFT, "M5.7 4 H7.4 a2.7 2.7 0 0 1 2.7 2.7 V17.3 a2.7 2.7 0 0 1 -2.7 2.7 H5.7 a2.7 2.7 0 0 1 -2.7 -2.7 V6.7 a2.7 2.7 0 0 1 2.7 -2.7 Z M16.6 4 H18.3 a2.7 2.7 0 0 1 2.7 2.7 V17.3 a2.7 2.7 0 0 1 -2.7 2.7 H16.6 a2.7 2.7 0 0 1 -2.7 -2.7 V6.7 a2.7 2.7 0 0 1 2.7 -2.7 Z" to LINE) }
    /** В другую панель. */
    val ToPane: ImageVector by lazy { icon("ToPane", "M16.5 3.5 H19 a2.5 2.5 0 0 1 2.5 2.5 V18 a2.5 2.5 0 0 1 -2.5 2.5 H16.5 a2.5 2.5 0 0 1 -2.5 -2.5 V6 a2.5 2.5 0 0 1 2.5 -2.5 Z" to SOFT, "M16.5 3.5 H19 a2.5 2.5 0 0 1 2.5 2.5 V18 a2.5 2.5 0 0 1 -2.5 2.5 H16.5 a2.5 2.5 0 0 1 -2.5 -2.5 V6 a2.5 2.5 0 0 1 2.5 -2.5 Z M2.5 12 H10.4 M7 8.5 L10.5 12 L7 15.5" to LINE) }
    /** Плитка. */
    val Grid: ImageVector by lazy { icon("Grid", "M5.2 3 H7.8 a2.2 2.2 0 0 1 2.2 2.2 V7.8 a2.2 2.2 0 0 1 -2.2 2.2 H5.2 a2.2 2.2 0 0 1 -2.2 -2.2 V5.2 a2.2 2.2 0 0 1 2.2 -2.2 Z M16.2 14 H18.8 a2.2 2.2 0 0 1 2.2 2.2 V18.8 a2.2 2.2 0 0 1 -2.2 2.2 H16.2 a2.2 2.2 0 0 1 -2.2 -2.2 V16.2 a2.2 2.2 0 0 1 2.2 -2.2 Z" to SOFT, "M5.2 3 H7.8 a2.2 2.2 0 0 1 2.2 2.2 V7.8 a2.2 2.2 0 0 1 -2.2 2.2 H5.2 a2.2 2.2 0 0 1 -2.2 -2.2 V5.2 a2.2 2.2 0 0 1 2.2 -2.2 Z M5.2 14 H7.8 a2.2 2.2 0 0 1 2.2 2.2 V18.8 a2.2 2.2 0 0 1 -2.2 2.2 H5.2 a2.2 2.2 0 0 1 -2.2 -2.2 V16.2 a2.2 2.2 0 0 1 2.2 -2.2 Z M16.2 3 H18.8 a2.2 2.2 0 0 1 2.2 2.2 V7.8 a2.2 2.2 0 0 1 -2.2 2.2 H16.2 a2.2 2.2 0 0 1 -2.2 -2.2 V5.2 a2.2 2.2 0 0 1 2.2 -2.2 Z M16.2 14 H18.8 a2.2 2.2 0 0 1 2.2 2.2 V18.8 a2.2 2.2 0 0 1 -2.2 2.2 H16.2 a2.2 2.2 0 0 1 -2.2 -2.2 V16.2 a2.2 2.2 0 0 1 2.2 -2.2 Z" to LINE) }
    /** Список. */
    val List: ImageVector by lazy { icon("List", "M10 5.5 H21 M10 12 H21 M10 18.5 H18" to LINE, "M4.25 3.65 H5.45 a1.25 1.25 0 0 1 1.25 1.25 V6.1 a1.25 1.25 0 0 1 -1.25 1.25 H4.25 a1.25 1.25 0 0 1 -1.25 -1.25 V4.9 a1.25 1.25 0 0 1 1.25 -1.25 Z" to SOLID, "M4.25 10.15 H5.45 a1.25 1.25 0 0 1 1.25 1.25 V12.6 a1.25 1.25 0 0 1 -1.25 1.25 H4.25 a1.25 1.25 0 0 1 -1.25 -1.25 V11.4 a1.25 1.25 0 0 1 1.25 -1.25 Z" to SOLID, "M4.25 16.65 H5.45 a1.25 1.25 0 0 1 1.25 1.25 V19.1 a1.25 1.25 0 0 1 -1.25 1.25 H4.25 a1.25 1.25 0 0 1 -1.25 -1.25 V17.9 a1.25 1.25 0 0 1 1.25 -1.25 Z" to SOLID) }
    /** Подробно. */
    val Rows: ImageVector by lazy { icon("Rows", "M4.5 4 H19.5 a1.5 1.5 0 0 1 1.5 1.5 V6.5 a1.5 1.5 0 0 1 -1.5 1.5 H4.5 a1.5 1.5 0 0 1 -1.5 -1.5 V5.5 a1.5 1.5 0 0 1 1.5 -1.5 Z" to SOFT, "M4.5 4 H19.5 a1.5 1.5 0 0 1 1.5 1.5 V6.5 a1.5 1.5 0 0 1 -1.5 1.5 H4.5 a1.5 1.5 0 0 1 -1.5 -1.5 V5.5 a1.5 1.5 0 0 1 1.5 -1.5 Z M3 12 H13 M17.5 12 H21 M3 16 H13 M17.5 16 H21 M3 20 H13 M17.5 20 H21" to LINE) }
    /** Сортировка. */
    val Sort: ImageVector by lazy { icon("Sort", "M3 5 H12 M3 11 H10 M3 17 H7 M17.5 4 V20 M13.5 16 L17.5 20 L21.5 16" to LINE) }
    /** Показать скрытые. */
    val Eye: ImageVector by lazy { icon("Eye", "M2 12 Q6 5.3 12 5.3 Q18 5.3 22 12 Q18 18.7 12 18.7 Q6 18.7 2 12 Z" to SOFT, "M2 12 Q6 5.3 12 5.3 Q18 5.3 22 12 Q18 18.7 12 18.7 Q6 18.7 2 12 Z" to LINE, "M8.6 12 a3.4 3.4 0 1 0 6.8 0 a3.4 3.4 0 1 0 -6.8 0 Z" to SOLID) }
    /** Скрыть скрытые. */
    val EyeOff: ImageVector by lazy { icon("EyeOff", "M2 12 Q6 5.3 12 5.3 Q18 5.3 22 12 Q18 18.7 12 18.7 Q6 18.7 2 12 Z" to SOFT, "M3 3 L21 21 M6.2 7 Q3.6 8.6 2 12 Q6 19 12 19 Q14.5 19 16.5 18 M10.5 5.2 Q17.6 4.3 22 12 Q21.2 14 19.6 15.4 M9.6 9.6 A3.4 3.4 0 0 0 14.4 14.4" to LINE) }
    /** Избранное. */
    val Star: ImageVector by lazy { icon("Star", "M12 2.4 L15.12 8.41 L21.8 9.52 L17.04 14.34 L18.05 21.03 L12 18 L5.95 21.03 L6.96 14.34 L2.2 9.52 L8.88 8.41 Z" to SOFT, "M12 2.4 L15.12 8.41 L21.8 9.52 L17.04 14.34 L18.05 21.03 L12 18 L5.95 21.03 L6.96 14.34 L2.2 9.52 L8.88 8.41 Z" to LINE) }
    /** Память устройства. */
    val Phone: ImageVector by lazy { icon("Phone", "M9.2 2.3 H14.8 a3.5 3.5 0 0 1 3.5 3.5 V18.2 a3.5 3.5 0 0 1 -3.5 3.5 H9.2 a3.5 3.5 0 0 1 -3.5 -3.5 V5.8 a3.5 3.5 0 0 1 3.5 -3.5 Z" to SOFT, "M9.2 2.3 H14.8 a3.5 3.5 0 0 1 3.5 3.5 V18.2 a3.5 3.5 0 0 1 -3.5 3.5 H9.2 a3.5 3.5 0 0 1 -3.5 -3.5 V5.8 a3.5 3.5 0 0 1 3.5 -3.5 Z M10 18.3 H14 M10.6 3 H13.4" to LINE) }
    /** SD-карта. */
    val SdCard: ImageVector by lazy { icon("SdCard", "M4.7 8 L10 2.7 H16.2 Q19.3 2.7 19.3 5.8 V18.2 Q19.3 21.3 16.2 21.3 H7.8 Q4.7 21.3 4.7 18.2 Z" to SOFT, "M4.7 8 L10 2.7 H16.2 Q19.3 2.7 19.3 5.8 V18.2 Q19.3 21.3 16.2 21.3 H7.8 Q4.7 21.3 4.7 18.2 Z M9.3 8 V10 M12.4 6.2 V10 M15.5 6.2 V10 M9.3 17.1 H14.7" to LINE) }
    /** USB. */
    val Usb: ImageVector by lazy { icon("Usb", "M12 3 V17 M9.3 5.7 L12 3 L14.7 5.7 M12 14 L6 10.5 V7.7 M12 11.3 L18 8 V6.1" to LINE, "M9.4 19 a2.6 2.6 0 1 0 5.2 0 a2.6 2.6 0 1 0 -5.2 0 Z" to SOLID, "M4.95 5.1 H7.05 a0.75 0.75 0 0 1 0.75 0.75 V7.95 a0.75 0.75 0 0 1 -0.75 0.75 H4.95 a0.75 0.75 0 0 1 -0.75 -0.75 V5.85 a0.75 0.75 0 0 1 0.75 -0.75 Z" to SOLID, "M16.1 5.4 a1.9 1.9 0 1 0 3.8 0 a1.9 1.9 0 1 0 -3.8 0 Z" to SOLID) }
    /** Диск. */
    val Drive: ImageVector by lazy { icon("Drive", "M5.4 11.5 H18.6 a3.2 3.2 0 0 1 3.2 3.2 V16.5 a3.2 3.2 0 0 1 -3.2 3.2 H5.4 a3.2 3.2 0 0 1 -3.2 -3.2 V14.7 a3.2 3.2 0 0 1 3.2 -3.2 Z" to SOFT, "M5.4 11.5 H18.6 a3.2 3.2 0 0 1 3.2 3.2 V16.5 a3.2 3.2 0 0 1 -3.2 3.2 H5.4 a3.2 3.2 0 0 1 -3.2 -3.2 V14.7 a3.2 3.2 0 0 1 3.2 -3.2 Z M2.5 13 L5.4 6.5 Q6.3 4.3 8.5 4.3 H15.5 Q17.7 4.3 18.6 6.5 L21.5 13 M12.5 15.5 H17.3" to LINE, "M5.65 15.5 a1.15 1.15 0 1 0 2.3 0 a1.15 1.15 0 1 0 -2.3 0 Z" to SOLID) }
    /** Загрузки. */
    val Download: ImageVector by lazy { icon("Download", "M5.5 14.5 H18.5 a2.5 2.5 0 0 1 2.5 2.5 V18 a2.5 2.5 0 0 1 -2.5 2.5 H5.5 a2.5 2.5 0 0 1 -2.5 -2.5 V17 a2.5 2.5 0 0 1 2.5 -2.5 Z" to SOFT, "M12 3 V15 M7 10 L12 15 L17 10 M3 14.5 V17 Q3 20.5 6.5 20.5 H17.5 Q21 20.5 21 17 V14.5" to LINE) }
    /** Камера. */
    val Camera: ImageVector by lazy { icon("Camera", "M3 10 Q3 6.6 6.4 6.6 H7.7 L9.4 4 H14.6 L16.3 6.6 H17.6 Q21 6.6 21 10 V16.4 Q21 20 17.4 20 H6.6 Q3 20 3 16.4 Z" to SOFT, "M3 10 Q3 6.6 6.4 6.6 H7.7 L9.4 4 H14.6 L16.3 6.6 H17.6 Q21 6.6 21 10 V16.4 Q21 20 17.4 20 H6.6 Q3 20 3 16.4 Z M8.2 12.8 a3.8 3.8 0 1 0 7.6 0 a3.8 3.8 0 1 0 -7.6 0 Z" to LINE, "M16.85 9.8 a0.95 0.95 0 1 0 1.9 0 a0.95 0.95 0 1 0 -1.9 0 Z" to SOLID) }
    /** Изображения. */
    val Image: ImageVector by lazy { icon("Image", "M6.5 3.5 H17.5 a4 4 0 0 1 4 4 V16.5 a4 4 0 0 1 -4 4 H6.5 a4 4 0 0 1 -4 -4 V7.5 a4 4 0 0 1 4 -4 Z" to SOFT, "M6.5 3.5 H17.5 a4 4 0 0 1 4 4 V16.5 a4 4 0 0 1 -4 4 H6.5 a4 4 0 0 1 -4 -4 V7.5 a4 4 0 0 1 4 -4 Z M3.5 18 L8 12.9 Q9.5 11.3 11.1 13 L15.5 17.4 M14.3 16 L16.7 13.3 Q18 11.9 19.4 13.3 L21.4 15.6" to LINE, "M13.7 8.7 a1.9 1.9 0 1 0 3.8 0 a1.9 1.9 0 1 0 -3.8 0 Z" to SOLID) }
    /** Видео. */
    val Video: ImageVector by lazy { icon("Video", "M6.5 4.2 H17.5 a4.2 4.2 0 0 1 4.2 4.2 V15.6 a4.2 4.2 0 0 1 -4.2 4.2 H6.5 a4.2 4.2 0 0 1 -4.2 -4.2 V8.4 a4.2 4.2 0 0 1 4.2 -4.2 Z" to SOFT, "M6.5 4.2 H17.5 a4.2 4.2 0 0 1 4.2 4.2 V15.6 a4.2 4.2 0 0 1 -4.2 4.2 H6.5 a4.2 4.2 0 0 1 -4.2 -4.2 V8.4 a4.2 4.2 0 0 1 4.2 -4.2 Z" to LINE, "M9.5 9.1 Q9.5 8 10.6 8.6 L15.6 11.4 Q16.5 12 15.6 12.6 L10.6 15.4 Q9.5 16 9.5 14.9 Z" to SOLID) }
    /** Аудио. */
    val Music: ImageVector by lazy { icon("Music", "M9 5 L20 3 V7 L9 9 Z" to SOFT, "M9 18 V5.5 L20 3.2 V16 M9 9 L20 6.7" to LINE, "M3.1 17.7 a3.2 3.2 0 1 0 6.4 0 a3.2 3.2 0 1 0 -6.4 0 Z" to SOLID, "M14.1 15.7 a3.2 3.2 0 1 0 6.4 0 a3.2 3.2 0 1 0 -6.4 0 Z" to SOLID) }
    /** Приложения. */
    val Package: ImageVector by lazy { icon("Package", "M12 12 L20.5 7.2 V16.8 L12 21.5 Z" to SOFT, "M12 2.5 L20.5 7.2 V16.8 L12 21.5 L3.5 16.8 V7.2 Z M3.5 7.2 L12 12 L20.5 7.2 M12 12 V21.5 M7.75 4.8 L16.25 9.6 V13" to LINE) }
    /** Недавние. */
    val Clock: ImageVector by lazy { icon("Clock", "M2.6 12 a9.4 9.4 0 1 0 18.8 0 a9.4 9.4 0 1 0 -18.8 0 Z" to SOFT, "M2.6 12 a9.4 9.4 0 1 0 18.8 0 a9.4 9.4 0 1 0 -18.8 0 Z M12 6.5 V12 L16.5 14.4" to LINE) }
    /** Выделить всё. */
    val SelectAll: ImageVector by lazy { icon("SelectAll", "M7 3 H17 a4 4 0 0 1 4 4 V17 a4 4 0 0 1 -4 4 H7 a4 4 0 0 1 -4 -4 V7 a4 4 0 0 1 4 -4 Z" to SOFT, "M3 8 V6.5 Q3 3 6.5 3 H8 M16 3 H17.5 Q21 3 21 6.5 V8 M21 16 V17.5 Q21 21 17.5 21 H16 M8 21 H6.5 Q3 21 3 17.5 V16 M7.5 12 L10.5 15 L16.5 9" to LINE) }
    /** Обратить выделение. */
    val Invert: ImageVector by lazy { icon("Invert", "M3 7.5 H20.5 L16 3 M21 16.5 H3.5 L8 21 M3 7.5 L8 12.5 M21 16.5 L16 11.5" to LINE) }
    /** Настройки. */
    val Settings: ImageVector by lazy { icon("Settings", "M12 4.6 L13.56 2.43 L16.21 3.26 L16.24 5.94 L17.79 7.39 L20.46 7.25 L21.46 9.84 L19.39 11.54 L19.21 13.65 L20.99 15.65 L19.58 18.05 L16.97 17.48 L15.21 18.67 L14.75 21.3 L12 21.7 L10.81 19.3 L8.79 18.67 L6.44 19.95 L4.42 18.05 L5.55 15.62 L4.79 13.65 L2.32 12.61 L2.54 9.84 L5.14 9.21 L6.21 7.39 L5.49 4.81 L7.79 3.26 L9.9 4.9 Z" to SOFT, "M12 4.6 L13.56 2.43 L16.21 3.26 L16.24 5.94 L17.79 7.39 L20.46 7.25 L21.46 9.84 L19.39 11.54 L19.21 13.65 L20.99 15.65 L19.58 18.05 L16.97 17.48 L15.21 18.67 L14.75 21.3 L12 21.7 L10.81 19.3 L8.79 18.67 L6.44 19.95 L4.42 18.05 L5.55 15.62 L4.79 13.65 L2.32 12.61 L2.54 9.84 L5.14 9.21 L6.21 7.39 L5.49 4.81 L7.79 3.26 L9.9 4.9 Z M8.7 12 a3.3 3.3 0 1 0 6.6 0 a3.3 3.3 0 1 0 -6.6 0 Z" to LINE) }
    /** Анализ. */
    val Chart: ImageVector by lazy { icon("Chart", "M13.8 2.8 Q20.9 3.1 21.2 10.2 H13.8 Z" to SOFT, "M13.8 2.8 Q20.9 3.1 21.2 10.2 H13.8 Z M20.6 13.7 A9 9 0 1 1 10.3 3.4 V13.7 Z" to LINE) }
    /** Открыть с помощью. */
    val OpenWith: ImageVector by lazy { icon("OpenWith", "M6.8 6 H14.2 a3.8 3.8 0 0 1 3.8 3.8 V17.2 a3.8 3.8 0 0 1 -3.8 3.8 H6.8 a3.8 3.8 0 0 1 -3.8 -3.8 V9.8 a3.8 3.8 0 0 1 3.8 -3.8 Z" to SOFT, "M13.5 3 H21 V10.5 M21 3 L10.5 13.5 M18 14 V17 Q18 21 14 21 H7 Q3 21 3 17 V10 Q3 6 7 6 H10" to LINE) }
    /** Путь. */
    val Link: ImageVector by lazy { icon("Link", "M10 6.6 L12 4.6 A5.3 5.3 0 0 1 19.5 12.1 L16.2 15.4 Q13.4 18.1 10.2 15.5 M14 17.4 L12 19.4 A5.3 5.3 0 0 1 4.5 11.9 L7.8 8.6 Q10.6 5.9 13.8 8.5" to LINE) }
    /** Код. */
    val Code: ImageVector by lazy { icon("Code", "M7 7.3 L2.3 12 L7 16.7 M17 7.3 L21.7 12 L17 16.7 M14.1 4 L9.9 20" to LINE) }
    /** Защищено. */
    val Lock: ImageVector by lazy { icon("Lock", "M7.4 10 H16.6 a3.4 3.4 0 0 1 3.4 3.4 V17.8 a3.4 3.4 0 0 1 -3.4 3.4 H7.4 a3.4 3.4 0 0 1 -3.4 -3.4 V13.4 a3.4 3.4 0 0 1 3.4 -3.4 Z" to SOFT, "M7.4 10 H16.6 a3.4 3.4 0 0 1 3.4 3.4 V17.8 a3.4 3.4 0 0 1 -3.4 3.4 H7.4 a3.4 3.4 0 0 1 -3.4 -3.4 V13.4 a3.4 3.4 0 0 1 3.4 -3.4 Z M7.6 10 V7.3 A4.4 4.4 0 0 1 16.4 7.3 V10 M12 14.4 V17.2" to LINE, "M10.5 14.5 a1.5 1.5 0 1 0 3 0 a1.5 1.5 0 1 0 -3 0 Z" to SOLID) }
    /** Доступ. */
    val Shield: ImageVector by lazy { icon("Shield", "M12 2.4 Q15.6 5 20.1 5.4 V10.5 Q20 18 12 21.6 Q4 18 3.9 10.5 V5.4 Q8.4 5 12 2.4 Z" to SOFT, "M12 2.4 Q15.6 5 20.1 5.4 V10.5 Q20 18 12 21.6 Q4 18 3.9 10.5 V5.4 Q8.4 5 12 2.4 Z M8.5 12 L11 14.5 L16 9.5" to LINE) }
    /** Ярлык. */
    val Pin: ImageVector by lazy { icon("Pin", "M7.5 3.5 H16.5 L15.8 10 L19 13.4 V15 H5 V13.4 L8.2 10 Z" to SOFT, "M7.5 3.5 H16.5 L15.8 10 L19 13.4 V15 H5 V13.4 L8.2 10 Z M12 15 V21 M6.6 3.5 H17.4" to LINE) }
    /** Сеть. */
    val Server: ImageVector by lazy { icon("Server", "M5.5 3 H18.5 a3 3 0 0 1 3 3 V7.2 a3 3 0 0 1 -3 3 H5.5 a3 3 0 0 1 -3 -3 V6 a3 3 0 0 1 3 -3 Z M5.5 13.8 H18.5 a3 3 0 0 1 3 3 V18 a3 3 0 0 1 -3 3 H5.5 a3 3 0 0 1 -3 -3 V16.8 a3 3 0 0 1 3 -3 Z" to SOFT, "M5.5 3 H18.5 a3 3 0 0 1 3 3 V7.2 a3 3 0 0 1 -3 3 H5.5 a3 3 0 0 1 -3 -3 V6 a3 3 0 0 1 3 -3 Z M5.5 13.8 H18.5 a3 3 0 0 1 3 3 V18 a3 3 0 0 1 -3 3 H5.5 a3 3 0 0 1 -3 -3 V16.8 a3 3 0 0 1 3 -3 Z M12 6.6 H17 M12 17.4 H17" to LINE, "M5.7 6.6 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0 Z" to SOLID, "M5.7 17.4 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0 Z" to SOLID) }
    /** Найти в сети. */
    val Radar: ImageVector by lazy { icon("Radar", "M12 12 V2.5 A9.5 9.5 0 0 1 19 5.5 Z" to SOFT, "M2.5 12 a9.5 9.5 0 1 0 19 0 a9.5 9.5 0 1 0 -19 0 Z M16.7 13.7 A5 5 0 1 1 10.1 7.4 M12 12 L18.7 5.3" to LINE, "M10.35 12 a1.65 1.65 0 1 0 3.3 0 a1.65 1.65 0 1 0 -3.3 0 Z" to SOLID) }
    /** Контрольные суммы. */
    val Hash: ImageVector by lazy { icon("Hash", "M4 8 H21 M3 16 H20 M10 3 L7 21 M17 3 L14 21" to LINE) }
    /** Показать в папке. */
    val Locate: ImageVector by lazy { icon("Locate", "M4.3 12 a7.7 7.7 0 1 0 15.4 0 a7.7 7.7 0 1 0 -15.4 0 Z" to SOFT, "M4.3 12 a7.7 7.7 0 1 0 15.4 0 a7.7 7.7 0 1 0 -15.4 0 Z M12 2 V5 M12 19 V22 M2 12 H5 M19 12 H22" to LINE, "M9.2 12 a2.8 2.8 0 1 0 5.6 0 a2.8 2.8 0 1 0 -5.6 0 Z" to SOLID) }
    /** Текст. */
    val Text: ImageVector by lazy { icon("Text", "M4 8 V4.5 H20 V8 M12 5 V19.5 M8.7 19.5 H15.3" to LINE) }
    /** Перенос строк. */
    val Wrap: ImageVector by lazy { icon("Wrap", "M3 5 H21 M3 11 H17 A3.5 3.5 0 0 1 17 18 H11 L14 15 M11 18 L14 21 M3 17 H6" to LINE) }
    /** Сохранить. */
    val Save: ImageVector by lazy { icon("Save", "M3.3 6.6 Q3.3 3.3 6.6 3.3 H15.8 L20.7 8.2 V17.4 Q20.7 20.7 17.4 20.7 H6.6 Q3.3 20.7 3.3 17.4 Z" to SOFT, "M3.3 6.6 Q3.3 3.3 6.6 3.3 H15.8 L20.7 8.2 V17.4 Q20.7 20.7 17.4 20.7 H6.6 Q3.3 20.7 3.3 17.4 Z M8 3.5 V9 H15.5 V3.5 M7.6 20.5 V16 Q7.6 13.7 10 13.7 H14 Q16.4 13.7 16.4 16 V20.5" to LINE) }
    /** Клавиши. */
    val Keyboard: ImageVector by lazy { icon("Keyboard", "M5.8 4.7 H18.2 a3.7 3.7 0 0 1 3.7 3.7 V15.6 a3.7 3.7 0 0 1 -3.7 3.7 H5.8 a3.7 3.7 0 0 1 -3.7 -3.7 V8.4 a3.7 3.7 0 0 1 3.7 -3.7 Z" to SOFT, "M5.8 4.7 H18.2 a3.7 3.7 0 0 1 3.7 3.7 V15.6 a3.7 3.7 0 0 1 -3.7 3.7 H5.8 a3.7 3.7 0 0 1 -3.7 -3.7 V8.4 a3.7 3.7 0 0 1 3.7 -3.7 Z M8.2 15.5 H15.8" to LINE, "M5.1 8.7 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID, "M5.1 12 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID, "M9.1 8.7 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID, "M9.1 12 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID, "M13.1 8.7 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID, "M13.1 12 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID, "M17.1 8.7 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID, "M17.1 12 a0.9 0.9 0 1 0 1.8 0 a0.9 0.9 0 1 0 -1.8 0 Z" to SOLID) }
    /** Светлая тема. */
    val Sun: ImageVector by lazy { icon("Sun", "M7.5 12 a4.5 4.5 0 1 0 9 0 a4.5 4.5 0 1 0 -9 0 Z" to SOFT, "M7.5 12 a4.5 4.5 0 1 0 9 0 a4.5 4.5 0 1 0 -9 0 Z M12 2 V3.4 M12 20.6 V22 M2 12 H3.4 M20.6 12 H22 M5 5 L6.1 6.1 M17.9 17.9 L19 19 M5 19 L6.1 17.9 M17.9 6.1 L19 5" to LINE) }
    /** Тёмная тема. */
    val Moon: ImageVector by lazy { icon("Moon", "M20.8 14.2 A9 9 0 1 1 9.8 3.2 A7.2 7.2 0 0 0 20.8 14.2 Z" to SOFT, "M20.8 14.2 A9 9 0 1 1 9.8 3.2 A7.2 7.2 0 0 0 20.8 14.2 Z" to LINE, "M16.9 3 Q17.6 5.5 20.1 6.2 Q17.6 6.9 16.9 9.4 Q16.2 6.9 13.7 6.2 Q16.2 5.5 16.9 3 Z" to SOLID) }
    /** Воспроизвести. */
    val Play: ImageVector by lazy { icon("Play", "M7 5.9 Q7 3.2 9.5 4.6 L20 10.6 Q22.2 12 20 13.4 L9.5 19.4 Q7 20.8 7 18.1 Z" to SOLID) }
    /** Следующий. */
    val SkipNext: ImageVector by lazy { icon("SkipNext", "M4 6 Q4 3.5 6 4.9 L14.9 10.7 Q16.9 12 14.9 13.3 L6 19.1 Q4 20.5 4 18 Z" to SOLID, "M18.9 4.3 H18.9 a1.3 1.3 0 0 1 1.3 1.3 V18.4 a1.3 1.3 0 0 1 -1.3 1.3 H18.9 a1.3 1.3 0 0 1 -1.3 -1.3 V5.6 a1.3 1.3 0 0 1 1.3 -1.3 Z" to SOLID) }
    /** Предыдущий. */
    val SkipPrev: ImageVector by lazy { icon("SkipPrev", "M20 6 Q20 3.5 18 4.9 L9.1 10.7 Q7.1 12 9.1 13.3 L18 19.1 Q20 20.5 20 18 Z" to SOLID, "M5.1 4.3 H5.1 a1.3 1.3 0 0 1 1.3 1.3 V18.4 a1.3 1.3 0 0 1 -1.3 1.3 H5.1 a1.3 1.3 0 0 1 -1.3 -1.3 V5.6 a1.3 1.3 0 0 1 1.3 -1.3 Z" to SOLID) }
    /** Пауза. */
    val Pause: ImageVector by lazy { icon("Pause", "M7.3 4 H8.4 a1.9 1.9 0 0 1 1.9 1.9 V18.1 a1.9 1.9 0 0 1 -1.9 1.9 H7.3 a1.9 1.9 0 0 1 -1.9 -1.9 V5.9 a1.9 1.9 0 0 1 1.9 -1.9 Z M15.6 4 H16.7 a1.9 1.9 0 0 1 1.9 1.9 V18.1 a1.9 1.9 0 0 1 -1.9 1.9 H15.6 a1.9 1.9 0 0 1 -1.9 -1.9 V5.9 a1.9 1.9 0 0 1 1.9 -1.9 Z" to SOLID) }
    /** Блик. */
    val Sparkles: ImageVector by lazy { icon("Sparkles", "M10 4.3 Q11.47 12.03 19.2 13.5 Q11.47 14.97 10 22.7 Q8.53 14.97 0.8 13.5 Q8.53 12.03 10 4.3 Z" to SOLID, "M18.3 1.1 Q19.29 4.61 22.8 5.6 Q19.29 6.59 18.3 10.1 Q17.31 6.59 13.8 5.6 Q17.31 4.61 18.3 1.1 Z" to SOLID) }
    /** Оформление. */
    val Palette: ImageVector by lazy { icon("Palette", "M11.6 21.3 A9.3 9.3 0 1 1 21.3 12 Q21 15.8 17.5 15.8 H14 Q11.6 15.8 13.1 18.4 Q14.4 21.3 11.6 21.3 Z" to SOFT, "M11.6 21.3 A9.3 9.3 0 1 1 21.3 12 Q21 15.8 17.5 15.8 H14 Q11.6 15.8 13.1 18.4 Q14.4 21.3 11.6 21.3 Z" to LINE, "M5.55 11.8 a1.45 1.45 0 1 0 2.9 0 a1.45 1.45 0 1 0 -2.9 0 Z" to SOLID, "M8.85 7.6 a1.45 1.45 0 1 0 2.9 0 a1.45 1.45 0 1 0 -2.9 0 Z" to SOLID, "M13.95 8.1 a1.45 1.45 0 1 0 2.9 0 a1.45 1.45 0 1 0 -2.9 0 Z" to SOLID, "M16.4 12 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0 Z" to SOLID) }
    /** Операции. */
    val Transfer: ImageVector by lazy { icon("Transfer", "M7 20 V4 M3 8 L7 4 L11 8 M17 4 V20 M13 16 L17 20 L21 16" to LINE) }
    /** Аудиодорожка. */
    val Wave: ImageVector by lazy { icon("Wave", "M3.6 9 H3.6 a1.2 1.2 0 0 1 1.2 1.2 V13.8 a1.2 1.2 0 0 1 -1.2 1.2 H3.6 a1.2 1.2 0 0 1 -1.2 -1.2 V10.2 a1.2 1.2 0 0 1 1.2 -1.2 Z" to SOLID, "M7.8 5.5 H7.8 a1.2 1.2 0 0 1 1.2 1.2 V17.3 a1.2 1.2 0 0 1 -1.2 1.2 H7.8 a1.2 1.2 0 0 1 -1.2 -1.2 V6.7 a1.2 1.2 0 0 1 1.2 -1.2 Z" to SOLID, "M12 2 H12 a1.2 1.2 0 0 1 1.2 1.2 V20.8 a1.2 1.2 0 0 1 -1.2 1.2 H12 a1.2 1.2 0 0 1 -1.2 -1.2 V3.2 a1.2 1.2 0 0 1 1.2 -1.2 Z" to SOLID, "M16.2 7 H16.2 a1.2 1.2 0 0 1 1.2 1.2 V15.8 a1.2 1.2 0 0 1 -1.2 1.2 H16.2 a1.2 1.2 0 0 1 -1.2 -1.2 V8.2 a1.2 1.2 0 0 1 1.2 -1.2 Z" to SOLID, "M20.4 9 H20.4 a1.2 1.2 0 0 1 1.2 1.2 V13.8 a1.2 1.2 0 0 1 -1.2 1.2 H20.4 a1.2 1.2 0 0 1 -1.2 -1.2 V10.2 a1.2 1.2 0 0 1 1.2 -1.2 Z" to SOLID) }
    /** Текстовый файл. */
    val TextFile: ImageVector by lazy { icon("TextFile", "M5 6 H19 M5 10.5 H16 M5 15 H19 M5 19.5 H12" to LINE) }
    /** Таблица. */
    val Table: ImageVector by lazy { icon("Table", "M6.5 3.5 H17.5 a4 4 0 0 1 4 4 V16.5 a4 4 0 0 1 -4 4 H6.5 a4 4 0 0 1 -4 -4 V7.5 a4 4 0 0 1 4 -4 Z" to SOFT, "M6.5 3.5 H17.5 a4 4 0 0 1 4 4 V16.5 a4 4 0 0 1 -4 4 H6.5 a4 4 0 0 1 -4 -4 V7.5 a4 4 0 0 1 4 -4 Z M3 9 H21 M3 14.6 H21 M9.2 9 V20" to LINE) }
    /** Wi-Fi. */
    val Wifi: ImageVector by lazy { icon("Wifi", "M2 8 Q12 -0.5 22 8 M5.4 12 Q12 6.4 18.6 12 M8.7 16 Q12 13.1 15.3 16" to LINE, "M10.4 19.5 a1.6 1.6 0 1 0 3.2 0 a1.6 1.6 0 1 0 -3.2 0 Z" to SOLID) }
    /** Домой. */
    val Home: ImageVector by lazy { icon("Home", "M3.5 10 L12 2.5 L20.5 10 V17.5 Q20.5 21 17 21 H7 Q3.5 21 3.5 17.5 Z" to SOFT, "M3.5 10 L12 2.5 L20.5 10 V17.5 Q20.5 21 17 21 H7 Q3.5 21 3.5 17.5 Z M10 20.5 V14.5 H14 V20.5" to LINE) }
}

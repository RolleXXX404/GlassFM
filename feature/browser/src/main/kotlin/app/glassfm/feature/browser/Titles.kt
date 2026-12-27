package app.glassfm.feature.browser

import app.glassfm.core.model.Crumb
import app.glassfm.core.model.DateFilter
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Location
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SizeFilter
import app.glassfm.core.model.breadcrumbs
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.formatDate
import app.glassfm.core.model.objectsLabel

/** Заголовок места для вкладки и панели. */
fun Location.title(roots: Map<String, String>): String = when (this) {
    is Location.Folder -> roots[path] ?: if (path == "/") "Корень" else Paths.name(path)
    is Location.Search -> if (query.text.isBlank()) "Поиск" else "Поиск: «${query.text.trim()}»"
    Location.Recent -> "Недавние"
    is Location.Category -> category.label
    is Location.Review -> kind.label
    Location.Trash -> "Корзина"
    is Location.Archive -> if (inner.isEmpty()) Paths.name(archivePath) else inner.substringAfterLast('/')
}

/** Крошки для мест с путём; у подборок — одна крошка с названием. */
fun Location.crumbs(roots: Map<String, String>): List<Crumb> = when (this) {
    is Location.Folder -> breadcrumbs(path, roots)
    is Location.Archive -> {
        val head = breadcrumbs(archivePath, roots)
        var acc = ""
        head + inner.split('/').filter { it.isNotEmpty() }.map { seg ->
            acc = if (acc.isEmpty()) seg else "$acc/$seg"
            Crumb(seg, "$archivePath!/$acc")
        }
    }
    is Location.Search -> breadcrumbs(root, roots) + Crumb(title(roots), "")
    else -> listOf(Crumb(title(roots), ""))
}

/** Описание фильтров поиска одной строкой: «Видео · больше 1 ГБ · за неделю». */
fun Location.Search.filtersLabel(): String? = listOfNotNull(
    query.category?.label,
    query.size.takeIf { it != SizeFilter.ANY }?.label?.lowercase(),
    query.modified.takeIf { it != DateFilter.ANY }?.label?.lowercase(),
    "в содержимом".takeIf { query.contents },
).joinToString(" · ").ifEmpty { null }

/** Подписи корней (томов) для экранов: «Память устройства» вместо «0». */
val LocalRoots = androidx.compose.runtime.staticCompositionLocalOf { emptyMap<String, String>() }

/** Папка по-человечески: корень тома — его подписью. */
fun folderLabel(path: String, roots: Map<String, String>): String = roots[path] ?: Paths.name(path)

/** Вторая строка объекта в списке — зависит от места. */
fun subtitleOf(item: FileItem, location: Location, showFolderCounts: Boolean = true, roots: Map<String, String> = emptyMap()): String {
    val trash = item.trash
    if (trash != null) {
        val from = trash.originalPath.takeIf { it.isNotEmpty() }?.let { Paths.parent(it) }?.let { folderLabel(it, roots) } ?: "?"
        return "из «$from» · ${formatDate(trash.deletedMs)}"
    }
    val main = when {
        item.isDirectory -> if (showFolderCounts && item.childCount >= 0) objectsLabel(item.childCount.toLong()) else null
        else -> item.displaySize()
    }
    val date = formatDate(item.modifiedMs)
    val where = when (location) {
        is Location.Search, Location.Recent, is Location.Category, is Location.Review -> Paths.parent(item.path)?.let { folderLabel(it, roots) }
        else -> null
    }
    return listOfNotNull(main, date, where?.let { "в «$it»" }).joinToString(" · ")
}

internal fun FileItem.displaySize(compact: Boolean = false): String = when {
    sizeKnown && sizeBytes >= 0L -> formatBytes(sizeBytes)
    compact -> "—"
    else -> "Размер неизвестен"
}

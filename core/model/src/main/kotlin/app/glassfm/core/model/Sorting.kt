package app.glassfm.core.model

enum class SortKey(val label: String) {
    NAME("Имя"),
    SIZE("Размер"),
    MODIFIED("Дата изменения"),
    TYPE("Тип"),
}

data class SortSpec(
    val key: SortKey = SortKey.NAME,
    val descending: Boolean = false,
    /** Папки всегда сверху, независимо от направления сортировки (как в Dolphin и Проводнике). */
    val foldersFirst: Boolean = true,
)

/**
 * «Естественный» порядок: "фото2" < "фото10", без учёта регистра.
 * Числа сравниваются по значению; при равенстве — короче запись с ведущими нулями раньше.
 * Без выделения памяти: при сортировке папки на сто тысяч файлов сравнений — миллионы.
 */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                // Значащие цифры: без ведущих нулей.
                var za = si
                while (za < i - 1 && a[za] == '0') za++
                var zb = sj
                while (zb < j - 1 && b[zb] == '0') zb++
                val la = i - za
                val lb = j - zb
                if (la != lb) return la - lb
                for (k in 0 until la) {
                    val d = a[za + k] - b[zb + k]
                    if (d != 0) return d
                }
                val zeros = (i - si) - (j - sj)
                if (zeros != 0) return zeros
            } else {
                val la = ca.lowercaseChar()
                val lb = cb.lowercaseChar()
                if (la != lb) return la.compareTo(lb)
                i++
                j++
            }
        }
        val rest = (a.length - i) - (b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }
}

fun SortSpec.comparator(): Comparator<FileItem> {
    val byName = Comparator<FileItem> { x, y -> NaturalOrder.compare(x.name, y.name) }
    val base: Comparator<FileItem> = when (key) {
        SortKey.NAME -> byName
        // Папки «весят» столько, сколько в них объектов — так сортирует Dolphin.
        SortKey.SIZE -> compareBy<FileItem> { if (it.isDirectory) it.childCount.toLong() else it.sizeBytes }.then(byName)
        SortKey.MODIFIED -> compareBy<FileItem> { it.modifiedMs }.then(byName)
        SortKey.TYPE -> compareBy<FileItem> { it.extension }.then(byName)
    }
    val directed = if (descending) base.reversed() else base
    return if (foldersFirst) compareByDescending<FileItem> { it.isDirectory }.then(directed) else directed
}

/** Что увидит человек: без скрытых (если не просили), отфильтровано по подстроке, отсортировано. */
fun arrange(items: List<FileItem>, sort: SortSpec, showHidden: Boolean, filter: String = ""): List<FileItem> {
    val needle = filter.trim().lowercase()
    return items.asSequence()
        .filter { showHidden || !it.isHidden }
        .filter { needle.isEmpty() || it.name.lowercase().contains(needle) }
        .sortedWith(sort.comparator())
        .toList()
}

enum class ViewMode(val label: String) {
    LIST("Список"),
    COMPACT("Подробно"),
    GRID("Плитка"),
}

data class ViewPrefs(
    val mode: ViewMode = ViewMode.LIST,
    val sort: SortSpec = SortSpec(),
    val showHidden: Boolean = false,
    val thumbnails: Boolean = true,
)

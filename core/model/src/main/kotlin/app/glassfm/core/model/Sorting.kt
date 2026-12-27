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
    private fun digit(code: Int): Int = when {
        code in 48..57 -> code - 48
        code < 128 -> -1
        else -> Character.digit(code, 10)
    }

    private fun digitAt(s: String, index: Int) = if (index < s.length) digit(s.codePointAt(index)) else -1

    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a.codePointAt(i)
            val cb = b.codePointAt(j)
            var da = digit(ca)
            var db = digit(cb)
            if (da >= 0 && db >= 0) {
                var zeros = 0
                while (da == 0) {
                    zeros++
                    i += Character.charCount(a.codePointAt(i))
                    da = digitAt(a, i)
                }
                while (db == 0) {
                    zeros--
                    j += Character.charCount(b.codePointAt(j))
                    db = digitAt(b, j)
                }
                // Сначала длина значащей части в цифрах, затем первая разная цифра.
                // Число может быть длиннее Long, а цифра — занимать два Char.
                var difference = 0
                while (da >= 0 && db >= 0) {
                    if (difference == 0) difference = da - db
                    i += Character.charCount(a.codePointAt(i))
                    j += Character.charCount(b.codePointAt(j))
                    da = digitAt(a, i)
                    db = digitAt(b, j)
                }
                if (da >= 0) return 1
                if (db >= 0) return -1
                if (difference != 0) return difference
                if (zeros != 0) return zeros
            } else {
                // Все алфавиты используют одно место чисел в порядке символов.
                // Иначе сравнения числа, буквы и цифры другого алфавита образуют цикл.
                val la = if (da >= 0) '0'.code else Character.toLowerCase(ca)
                val lb = if (db >= 0) '0'.code else Character.toLowerCase(cb)
                if (la != lb) return la.compareTo(lb)
                i += Character.charCount(ca)
                j += Character.charCount(cb)
            }
        }
        val rest = (a.length - i) - (b.length - j)
        return if (rest != 0) rest else a.compareTo(b)
    }
}

private fun FileItem.sortSize() = if (isDirectory) childCount.toLong() else sizeBytes

fun SortSpec.comparator(): Comparator<FileItem> = Comparator { left, right ->
    if (foldersFirst && left.isDirectory != right.isDirectory) {
        return@Comparator if (left.isDirectory) -1 else 1
    }
    val a = if (descending) right else left
    val b = if (descending) left else right
    // Прямые сравнения чисел не создают объектов Long на каждую пару.
    val byKey = when (key) {
        SortKey.NAME -> 0
        SortKey.SIZE -> a.sortSize().compareTo(b.sortSize())
        SortKey.MODIFIED -> a.modifiedMs.compareTo(b.modifiedMs)
        SortKey.TYPE -> a.extension.compareTo(b.extension)
    }
    if (byKey != 0) return@Comparator byKey
    val byName = NaturalOrder.compare(a.name, b.name)
    if (byName != 0) byName else a.path.compareTo(b.path)
}

/** У ASCII и кириллицы регистр меняется посимвольно. Для прочих алфавитов
 * сохраняем контекст и расширения Unicode, например İ → i с точкой. */
private fun String.containsLowercase(needle: String): Boolean {
    for (c in this) {
        if (c.code >= 128 && c !in '\u0400'..'\u04ff') return lowercase().contains(needle)
    }
    val first = needle[0]
    for (i in 0..length - needle.length) {
        if (this[i].lowercaseChar() != first) continue
        var n = 1
        while (n < needle.length && this[i + n].lowercaseChar() == needle[n]) n++
        if (n == needle.length) return true
    }
    return false
}

/** null сохраняет порядок источника (недавние файлы, корзина). Входной список не изменяем. */
fun arrange(items: List<FileItem>, sort: SortSpec?, showHidden: Boolean, filter: String = ""): List<FileItem> {
    val needle = filter.trim().lowercase()
    if (sort == null && showHidden && needle.isEmpty()) return items
    val visible = if (needle.isEmpty()) ArrayList<FileItem>(items.size) else ArrayList()
    for (item in items) {
        if (!showHidden && item.isHidden) continue
        if (needle.isNotEmpty() && !item.name.containsLowercase(needle)) continue
        visible.add(item)
    }
    if (sort != null && visible.size > 1) visible.sortWith(sort.comparator())
    return visible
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

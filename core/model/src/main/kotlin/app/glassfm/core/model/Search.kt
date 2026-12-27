package app.glassfm.core.model

private const val MB = 1024L * 1024

enum class SizeFilter(val label: String, val min: Long?, val max: Long?) {
    ANY("Любой размер", null, null),
    SMALL("До 1 МБ", null, MB - 1),
    MEDIUM("1–100 МБ", MB, 100 * MB - 1),
    LARGE("100 МБ – 1 ГБ", 100 * MB, 1024 * MB),
    HUGE("Больше 1 ГБ", 1024 * MB + 1, null),
}

enum class DateFilter(val label: String, val days: Int?) {
    ANY("Когда угодно", null),
    TODAY("За сутки", 1),
    WEEK("За неделю", 7),
    MONTH("За месяц", 30),
    YEAR("За год", 365),
}

/**
 * Запрос поиска. Имя должно содержать все слова [text] (без учёта регистра); слово
 * со звёздочкой или вопросом — маска на всё имя ("*.pdf"). Пустой текст допустим,
 * если задан хотя бы один фильтр («все видео за неделю»).
 */
data class SearchQuery(
    val text: String,
    val category: FileCategory? = null,
    val size: SizeFilter = SizeFilter.ANY,
    val modified: DateFilter = DateFilter.ANY,
    /** Искать текст и внутри файлов (текстовых, до 16 МБ). */
    val contents: Boolean = false,
    val includeHidden: Boolean = false,
) {
    val hasFilters: Boolean get() = category != null || size != SizeFilter.ANY || modified != DateFilter.ANY
    val isRunnable: Boolean get() = text.isNotBlank() || hasFilters

    fun modifiedAfterMs(now: Long): Long? = modified.days?.let { now - it * 86_400_000L }

    /** Дата отсечения фиксируется один раз на обход. Папка, не прошедшая
     * фильтр, всё равно может содержать подходящие файлы. */
    fun acceptsMetadata(
        name: String, isDirectory: Boolean, bytes: Long, modifiedMs: Long, after: Long?, sizeKnown: Boolean = true,
    ): Boolean {
        if (after != null && (modifiedMs <= 0 || modifiedMs < after)) return false
        if (isDirectory) return category == null && size == SizeFilter.ANY
        if (size != SizeFilter.ANY) {
            if (!sizeKnown || bytes < 0) return false
            if (size.min != null && bytes < size.min) return false
            if (size.max != null && bytes > size.max) return false
        }
        return category == null || FileCategory.fromExtension(extensionOf(name)) == category
    }
}

/** Сопоставление имени с запросом — тот же алгоритм, что в Rust-ядре (search.rs). */
object NameMatcher {
    fun tokens(text: String): List<String> =
        text.lowercase().split(' ', '\t', '\r', '\n', '\u00a0', '\u202f').filter { it.isNotBlank() }

    fun matches(name: String, tokens: List<String>): Boolean {
        if (tokens.isEmpty()) return true
        val lower = name.lowercase()
        return tokens.all { t -> if ('*' in t || '?' in t) glob(lower, t) else lower.contains(t) }
    }

    /** Маска со * и ? по всему имени. */
    fun glob(name: String, pattern: String): Boolean {
        var n = 0
        var p = 0
        var star = -1
        var mark = 0
        while (n < name.length) {
            when {
                p < pattern.length && pattern[p] == '*' -> { star = p++; mark = n }
                p < pattern.length && (pattern[p] == '?' || pattern.codePointAt(p) == name.codePointAt(n)) -> {
                    n += Character.charCount(name.codePointAt(n))
                    p += Character.charCount(pattern.codePointAt(p))
                }
                star >= 0 -> {
                    p = star + 1
                    mark += Character.charCount(name.codePointAt(mark))
                    n = mark
                }
                else -> return false
            }
        }
        while (p < pattern.length && pattern[p] == '*') p++
        return p == pattern.length
    }
}

package app.glassfm.core.model

/** Подборки для ручной проверки. Возраст считаем по изменению, размер — в двоичных мегабайтах. */
enum class ReviewKind(val label: String, val hint: String, val ageDays: Int?) {
    LARGE("Крупные файлы", "от 100 МБ", null),
    DOWNLOADS("Старые загрузки", "старше 30 дней", 30),
    SCREENSHOTS("Снимки экрана", "старше 4 недель", 28);

    fun beforeMs(now: Long): Long? = ageDays?.let { now - it * 86_400_000L }

    /** Проверяем реальные метаданные перед показом. Индекс может ещё помнить старый файл. */
    fun matches(item: FileItem, relativeFolder: String, now: Long): Boolean {
        if (item.isDirectory || item.isSymlink || item.isHidden || item.trash != null ||
            !item.path.startsWith('/') || "/." in item.path || item.name != Paths.name(item.path) ||
            item.path.contains("/Android/data/", ignoreCase = true) || item.path.contains("/Android/obb/", ignoreCase = true)
        ) return false
        if (this == LARGE) return item.sizeKnown && item.sizeBytes >= LARGE_BYTES
        val before = beforeMs(now) ?: return false
        if (item.modifiedMs <= 0 || item.modifiedMs >= before) return false
        val folder = relativeFolder.trimEnd('/')
        if (folder.isBlank() || folder.startsWith('/') || !item.path.endsWith("/$folder/${item.name}")) return false
        return when (this) {
            DOWNLOADS -> folder.substringBefore('/').let { it.equals("Download", true) || it.equals("Downloads", true) }
            SCREENSHOTS -> item.category == FileCategory.IMAGES && screenshotFolders.any { prefix ->
                folder.equals(prefix, true) || folder.startsWith("$prefix/", ignoreCase = true)
            }
            LARGE -> false
        }
    }

    companion object {
        const val LARGE_BYTES = 100L * 1024 * 1024
        val screenshotFolders = listOf("Pictures/Screenshots", "DCIM/Screenshots", "Screenshots", "Pictures/Снимки экрана", "DCIM/Снимки экрана")
    }
}

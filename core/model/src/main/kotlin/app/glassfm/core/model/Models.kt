package app.glassfm.core.model

data class FileItem(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val isHidden: Boolean = name.startsWith('.'),
    val isSymlink: Boolean = false,
    /** Для папок: число объектов внутри, если посчитано; -1 — неизвестно. */
    val childCount: Int = -1,
    /** Только у объектов корзины: откуда удалён и когда. */
    val trash: TrashInfo? = null,
    /** Сервер может не сообщить размер. В этом случае sizeBytes равен нулю для отображения. */
    val sizeKnown: Boolean = true,
) {
    // У неизменяемого имени расширение одно. При сортировке по типу оно нужно много раз,
    // при простом листинге невыведенные на экран строки обходятся без его вычисления.
    @Volatile private var cachedExtension: String? = null
    val extension: String
        get() = if (isDirectory) "" else cachedExtension ?: extensionOf(name).also { cachedExtension = it }
    val category: FileCategory get() = if (isDirectory) FileCategory.OTHER else FileCategory.fromExtension(extension)
}

fun extensionOf(name: String): String {
    val dot = name.lastIndexOf('.')
    return if (dot <= 0 || dot == name.lastIndex) "" else name.substring(dot + 1).lowercase()
}

data class TrashInfo(val originalPath: String, val deletedMs: Long)

/** Порядок и списки расширений ДОЛЖНЫ совпадать с native/fmnative/src/category.rs (проверяет FileCategoryTest). */
enum class FileCategory(val label: String, val extensions: Set<String>) {
    IMAGES("Изображения", setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg", "raw", "dng", "tif", "tiff", "avif", "ico")),
    VIDEO("Видео", setOf("mp4", "mkv", "avi", "mov", "webm", "3gp", "flv", "wmv", "m4v", "ts", "mpg", "mpeg", "vob")),
    AUDIO("Аудио", setOf("mp3", "flac", "wav", "ogg", "m4a", "aac", "opus", "wma", "mid", "amr", "ape", "aiff", "m4b")),
    DOCUMENTS(
        "Документы",
        setOf(
            "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "rtf", "odt", "ods", "odp",
            "csv", "epub", "fb2", "djvu", "mobi", "azw3",
        ),
    ),
    ARCHIVES("Архивы", setOf("zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz", "lz4", "lzma", "cab", "iso")),
    APPS("Приложения", setOf("apk", "xapk", "apks", "aab", "apkm")),
    OTHER("Прочее", emptySet());

    companion object {
        private val byExtension: Map<String, FileCategory> = entries.flatMap { c -> c.extensions.map { it to c } }.toMap()

        fun fromExtension(ext: String): FileCategory = byExtension[ext.lowercase()] ?: OTHER
    }
}

enum class VolumeKind { INTERNAL, SD_CARD, USB, ROOT }

data class StorageVolume(
    val path: String,
    val totalBytes: Long,
    val freeBytes: Long,
    val label: String = "",
    val kind: VolumeKind = VolumeKind.INTERNAL,
) {
    val usedBytes: Long get() = (totalBytes - freeBytes).coerceAtLeast(0)
}

/** Строка отчёта о занятом месте: папка или файл с размером. */
data class SizedEntry(
    val path: String,
    val name: String,
    val isDirectory: Boolean,
    val bytes: Long,
    val files: Long,
    val modifiedMs: Long,
)

data class StorageAnalysis(
    val root: String,
    val fileCount: Long,
    val dirCount: Long,
    val bytesByCategory: Map<FileCategory, Long>,
    /** Прямые потомки корня, по убыванию размера. */
    val children: List<SizedEntry> = emptyList(),
    /** Самые крупные файлы во всём дереве, по убыванию. */
    val largestFiles: List<SizedEntry> = emptyList(),
    /** "Rust" или "Kotlin" — какой движок посчитал */
    val engine: String,
) {
    val scannedBytes: Long get() = bytesByCategory.values.sum()
}

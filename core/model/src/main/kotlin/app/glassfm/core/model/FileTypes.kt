package app.glassfm.core.model

/** Тип файла по-человечески и MIME — без Android (MimeTypeMap дополняет это в приложении). */
object FileTypes {
    private val text = setOf(
        "txt", "md", "markdown", "log", "json", "xml", "csv", "tsv", "ini", "conf", "cfg", "yml", "yaml", "toml", "properties",
        "kt", "kts", "java", "rs", "py", "js", "mjs", "ts", "tsx", "jsx", "html", "htm", "css", "scss", "sh", "bash", "zsh", "bat", "cmd", "ps1",
        "c", "h", "cpp", "hpp", "cc", "cs", "go", "rb", "php", "pl", "lua", "swift", "dart", "sql", "gradle", "pro", "cmake", "mk",
        "srt", "ass", "ssa", "vtt", "nfo", "tex", "diff", "patch", "gitignore", "editorconfig", "env", "rc", "lst", "m3u", "m3u8", "cue",
    )

    private val mime = mapOf(
        "txt" to "text/plain", "md" to "text/markdown", "log" to "text/plain", "csv" to "text/csv", "json" to "application/json",
        "xml" to "text/xml", "html" to "text/html", "htm" to "text/html",
        "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "png" to "image/png", "gif" to "image/gif", "webp" to "image/webp",
        "heic" to "image/heic", "heif" to "image/heif", "bmp" to "image/bmp", "svg" to "image/svg+xml", "avif" to "image/avif",
        "mp4" to "video/mp4", "mkv" to "video/x-matroska", "webm" to "video/webm", "3gp" to "video/3gpp", "mov" to "video/quicktime", "avi" to "video/x-msvideo",
        "mp3" to "audio/mpeg", "flac" to "audio/flac", "wav" to "audio/wav", "ogg" to "audio/ogg", "m4a" to "audio/mp4", "aac" to "audio/aac", "opus" to "audio/opus",
        "pdf" to "application/pdf", "doc" to "application/msword", "docx" to "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
        "xls" to "application/vnd.ms-excel", "xlsx" to "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
        "ppt" to "application/vnd.ms-powerpoint", "pptx" to "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        "odt" to "application/vnd.oasis.opendocument.text", "ods" to "application/vnd.oasis.opendocument.spreadsheet",
        "epub" to "application/epub+zip", "fb2" to "application/x-fictionbook+xml", "djvu" to "image/vnd.djvu", "rtf" to "application/rtf",
        "zip" to "application/zip", "rar" to "application/vnd.rar", "7z" to "application/x-7z-compressed", "tar" to "application/x-tar",
        "gz" to "application/gzip", "apk" to "application/vnd.android.package-archive",
    )

    private val images = setOf("jpg", "jpeg", "jpe", "jfif", "png", "webp", "gif", "bmp", "heic", "heif", "avif", "dng", "ico", "wbmp")
    private val videos = setOf("mp4", "m4v", "mkv", "webm", "3gp", "3g2", "mov", "ts", "m2ts", "mts")
    private val sounds = setOf("mp3", "m4a", "m4b", "aac", "flac", "ogg", "oga", "opus", "wav", "amr", "awb", "mid", "midi", "mka", "3ga")

    /**
     * Что умеет встроенный просмотр (то, что декодирует сам Android: ImageDecoder, MediaPlayer,
     * PdfRenderer); null — открыть в другом приложении. SVG, TIFF, AVI сюда не входят.
     */
    fun viewKind(name: String): ViewKind? = when (extensionOf(name)) {
        in images -> ViewKind.IMAGE
        in videos -> ViewKind.VIDEO
        in sounds -> ViewKind.AUDIO
        "pdf" -> ViewKind.PDF
        else -> null
    }

    fun isText(name: String): Boolean = extensionOf(name) in text || (name.startsWith('.') && '.' !in name.substring(1))

    /** MIME по расширению; null — неизвестно (дополнит MimeTypeMap). */
    fun mimeOf(name: String): String? = mime[extensionOf(name)] ?: if (isText(name)) "text/plain" else null

    fun describe(item: FileItem): String {
        if (item.isDirectory) return if (item.isSymlink) "Ссылка на папку" else "Папка"
        val ext = item.extension
        val upper = ext.uppercase()
        val kind = when (item.category) {
            FileCategory.IMAGES -> "Изображение $upper"
            FileCategory.VIDEO -> "Видео $upper"
            FileCategory.AUDIO -> "Аудио $upper"
            FileCategory.DOCUMENTS -> when (ext) {
                "txt" -> "Текстовый документ"
                "pdf" -> "Документ PDF"
                "doc", "docx", "odt", "rtf" -> "Документ Word ($upper)"
                "xls", "xlsx", "ods", "csv" -> "Таблица $upper"
                "ppt", "pptx", "odp" -> "Презентация $upper"
                else -> "Документ $upper"
            }
            FileCategory.ARCHIVES -> "Архив $upper"
            FileCategory.APPS -> "Приложение Android ($upper)"
            FileCategory.OTHER -> when {
                isText(item.name) -> if (ext.isEmpty()) "Текстовый файл" else "Текст $upper"
                ext.isEmpty() -> "Файл"
                else -> "Файл $upper"
            }
        }
        return if (item.isSymlink) "$kind (ссылка)" else kind
    }
}

/** Чем показывает встроенный просмотр. */
enum class ViewKind { IMAGE, VIDEO, AUDIO, PDF }

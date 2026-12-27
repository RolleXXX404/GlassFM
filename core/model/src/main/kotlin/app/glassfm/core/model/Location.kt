package app.glassfm.core.model

/** Что показывает панель: папка, результаты поиска, подборка или содержимое архива. */
sealed interface Location {
    /** Ключ для истории и запоминания прокрутки. */
    val key: String

    data class Folder(val path: String) : Location {
        override val key get() = "folder:$path"
    }

    data class Search(val root: String, val query: SearchQuery) : Location {
        override val key get() = "search:$root:${query.hashCode()}"
    }

    data object Recent : Location {
        override val key get() = "recent"
    }

    data class Category(val category: FileCategory) : Location {
        override val key get() = "category:${category.name}"
    }

    data class Review(val kind: ReviewKind) : Location {
        override val key get() = "review:${kind.name}"
    }

    data object Trash : Location {
        override val key get() = "trash"
    }

    /** Содержимое архива как папка; [inner] — путь внутри архива без начального '/'. */
    data class Archive(val archivePath: String, val inner: String = "") : Location {
        override val key get() = "archive:$archivePath!/$inner"
    }
}

/** Папка, к которой относится место: для поиска — где ищем, для архива — где он лежит. */
val Location.folderPath: String?
    get() = when (this) {
        is Location.Folder -> path
        is Location.Search -> root
        is Location.Archive -> Paths.parent(archivePath)
        else -> null
    }

/** В месте можно создавать и вставлять объекты. */
val Location.isWritable: Boolean get() = this is Location.Folder

/** Путь объекта внутри архива: "архив.zip!/папка/файл". */
object ArchivePaths {
    const val SEPARATOR = "!/"
    fun of(archive: String, inner: String) = archive + SEPARATOR + inner
    fun split(path: String): Pair<String, String>? {
        val i = path.indexOf(SEPARATOR)
        return if (i < 0) null else path.substring(0, i) to path.substring(i + SEPARATOR.length)
    }
}

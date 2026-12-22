package app.glassfm.core.nativebridge

import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.StorageAnalysis
import java.io.IOException

/** Разбор ответов Rust-ядра (формат — native/fmnative/src/meta.rs). */
object NativePayload {
    private fun malformed(): Nothing = throw IOException("Некорректный ответ файлового ядра — обновите папку")

    /** Один курсор на весь ответ. Список записей и подстроки числовых полей не создаются. */
    private class Reader(private val text: String) {
        private var pos = 0
        private var end = -1

        init {
            if (text.startsWith('!')) throw IOException(text.substring(1))
        }

        fun next(): Boolean {
            if (end >= text.lastIndex) return false
            pos = end + 1
            end = text.indexOf('\u0000', pos).let { if (it < 0) text.length else it }
            if (pos == end || end == text.lastIndex) malformed()
            return true
        }

        fun tag(): String {
            val slash = text.indexOf('/', pos)
            if (slash <= pos || slash >= end || slash - pos > 2) malformed()
            val tag = text.substring(pos, slash)
            pos = slash + 1
            return tag
        }

        /** Число накапливаем со знаком минус, чтобы вместить и Long.MIN_VALUE. */
        fun number(min: Long = 0, last: Boolean = false): Long {
            if (pos >= end) malformed()
            val negative = text[pos] == '-'
            if (negative) pos++
            val first = pos
            var value = 0L
            val bound = if (negative) Long.MIN_VALUE else -Long.MAX_VALUE
            while (pos < end && text[pos] != '/') {
                val digit = text[pos++] - '0'
                if (digit !in 0..9 || value < bound / 10) malformed()
                value *= 10
                if (value < bound + digit) malformed()
                value -= digit
            }
            if (first == pos || last != (pos == end)) malformed()
            if (!last) pos++
            val result = if (negative) value else -value
            if (result < min) malformed()
            return result
        }

        fun name(): String = text.substring(pos, end).also {
            if (!Names.isSafeEntryName(it)) malformed()
        }

        /** У пути поиска и крупнейшего файла внутри последнего поля допустимы '/'. */
        fun path(prefix: String?): String {
            val path = text.substring(pos, end)
            if (prefix != null && !path.startsWith(prefix)) malformed()
            var start = prefix?.length ?: if (path.startsWith('/')) 1 else 0
            while (true) {
                val slash = path.indexOf('/', start).let { if (it == -1) path.length else it }
                val length = slash - start
                if (length == 0 || (length == 1 && path[start] == '.') ||
                    (length == 2 && path.startsWith("..", start))
                ) malformed()
                if (slash == path.length) return path
                start = slash + 1
            }
        }
    }

    /** Листинг: flags/size/mtime/count/name. */
    fun list(dir: String, payload: String): List<FileItem> = items(payload, dir, null)

    /** Поиск: flags/size/mtime/path. */
    fun search(payload: String, root: String? = null): List<FileItem> = items(payload, null, root)

    private fun items(payload: String, directory: String?, root: String?): List<FileItem> {
        val records = Reader(payload)
        val out = ArrayList<FileItem>()
        val prefix = root?.let { it.trimEnd('/') + "/" }
        while (records.next()) {
            val flags = records.tag()
            if (flags != "-" && flags != "d" && flags != "l" && flags != "dl") malformed()
            val size = records.number()
            val modified = records.number(Long.MIN_VALUE)
            val path: String
            val name: String
            val count: Int
            if (directory != null) {
                val children = records.number(-1)
                if (children > Int.MAX_VALUE) malformed()
                count = children.toInt()
                name = records.name()
                path = Paths.join(directory, name)
            } else {
                count = -1
                path = records.path(prefix)
                name = Paths.name(path)
            }
            out += FileItem(
                path, name, 'd' in flags, size, modified, isSymlink = 'l' in flags, childCount = count,
            )
        }
        return out
    }

    /** Анализ: S/files/dirs/c0..c6, затем C/flags/bytes/files/mtime/name и T/bytes/mtime/path. */
    fun scan(root: String, payload: String): StorageAnalysis {
        val records = Reader(payload)
        if (!records.next() || records.tag() != "S") malformed()
        val files = records.number()
        val dirs = records.number()
        val bytes = LongArray(FileCategory.entries.size)
        var total = 0L
        for (i in bytes.indices) {
            val size = records.number(last = i == bytes.lastIndex)
            if (size > Long.MAX_VALUE - total) malformed()
            bytes[i] = size
            total += size
        }
        val children = ArrayList<SizedEntry>()
        val top = ArrayList<SizedEntry>()
        val prefix = root.trimEnd('/') + "/"
        while (records.next()) {
            when (records.tag()) {
                "C" -> {
                    val flags = records.tag()
                    if (flags != "d" && flags != "-") malformed()
                    val length = records.number()
                    val count = records.number()
                    val modified = records.number(Long.MIN_VALUE)
                    val name = records.name()
                    children += SizedEntry(Paths.join(root, name), name, flags == "d", length, count, modified)
                }
                "T" -> {
                    val length = records.number()
                    val modified = records.number(Long.MIN_VALUE)
                    val path = records.path(prefix)
                    top += SizedEntry(path, Paths.name(path), false, length, 1, modified)
                }
                else -> malformed()
            }
        }
        return StorageAnalysis(
            root = root,
            fileCount = files,
            dirCount = dirs,
            bytesByCategory = FileCategory.entries.associateWith { bytes[it.ordinal] },
            children = children,
            largestFiles = top,
            engine = "Rust",
        )
    }
}

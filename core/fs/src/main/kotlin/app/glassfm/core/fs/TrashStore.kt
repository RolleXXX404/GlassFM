package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.TrashInfo
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Корзина по образцу freedesktop.org (её же ведёт Dolphin): в корне каждого тома папка
 * [DIR] с подпапками files/ (сами объекты) и info/ (откуда и когда, файлы .trashinfo).
 * Удаление в корзину — переименование в пределах тома, поэтому мгновенно даже для гигабайтов.
 * В папке лежит .nomedia — галерея не показывает удалённые снимки.
 */
class TrashStore(
    private val resolver: VfsResolver,
    /** Корни томов, где искать корзины при показе. */
    private val roots: () -> List<String>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private fun vfs(path: String) = resolver.vfsFor(path)

    fun trashDir(root: String) = Paths.join(root, DIR)
    private fun filesDir(root: String) = Paths.join(trashDir(root), "files")
    private fun infoDir(root: String) = Paths.join(trashDir(root), "info")

    fun isInTrash(path: String): Boolean = "/$DIR/" in path

    fun moveToTrash(item: FileItem): TrashedEntry {
        val v = vfs(item.path)
        val root = v.trashRoot(item.path) ?: throw TrashUnavailableException("Для этого места корзины нет")
        if (Paths.isSameOrInside(item.path, trashDir(root))) throw TrashUnavailableException("Объект уже в корзине")
        ensureLayout(v, root)
        val files = filesDir(root)
        val info = infoDir(root)
        // Файл .trashinfo создаётся первым и служит «замком» имени: два удаления не займут одно место.
        // Попыток — конечное число: на носителе «только для чтения» любое имя «занято», и цикл
        // без предела крутился бы вечно.
        var name = item.name
        var infoPath = ""
        var reserved = false
        for (n in 1..MAX_NAME_ATTEMPTS) {
            infoPath = Paths.join(info, "$name.trashinfo")
            if (v.stat(Paths.join(files, name)) == null) {
                try {
                    v.createFile(infoPath)
                    reserved = true
                    break
                } catch (e: IOException) {
                    // Имя занято — следующее; иначе (нет доступа, нет места) корзины здесь нет.
                    if (v.stat(infoPath) == null) throw TrashUnavailableException(e.humanMessage())
                }
            }
            name = Names.numbered(item.name, n, item.isDirectory)
        }
        if (!reserved) throw TrashUnavailableException("Не удалось подобрать имя в корзине")
        try {
            v.openWrite(infoPath).use { it.write(infoText(item.path, clock()).toByteArray()) }
            val trashed = Paths.join(files, name)
            v.rename(item.path, trashed)
            return TrashedEntry(item.path, trashed)
        } catch (e: IOException) {
            runCatching { v.delete(infoPath) }
            throw TrashUnavailableException(e.humanMessage())
        }
    }

    private fun ensureLayout(v: Vfs, root: String) {
        val dir = trashDir(root)
        for (p in listOf(dir, filesDir(root), infoDir(root))) {
            if (v.stat(p) == null) runCatching { v.mkdir(p) }
        }
        val nomedia = Paths.join(dir, ".nomedia")
        if (v.stat(nomedia) == null) runCatching { v.createFile(nomedia) }
    }

    /** Все объекты всех корзин, новые сверху. Записи без объекта убираются. */
    fun list(): List<FileItem> = roots().distinct().flatMap { listRoot(it) }.sortedByDescending { it.trash?.deletedMs ?: 0 }

    private fun listRoot(root: String): List<FileItem> {
        val files = filesDir(root)
        val v = vfs(files)
        if (v.stat(files) == null) return emptyList()
        val entries = try {
            v.list(files)
        } catch (_: IOException) {
            return emptyList()
        }
        dropOrphanInfos(v, root, entries.map { it.name }.toSet())
        return entries.map { entry ->
            val info = readInfo(v, Paths.join(infoDir(root), entry.name + ".trashinfo"))
            entry.copy(
                name = info?.let { Paths.name(it.originalPath) } ?: entry.name,
                isHidden = false,
                trash = info ?: TrashInfo(originalPath = "", deletedMs = entry.modifiedMs),
            )
        }
    }

    /**
     * Записи без объекта остаются, если сорвалась уборка после восстановления или удаления. Они
     * безвредны, но занимают имена. Свежие не трогаем: запись создаётся раньше, чем объект
     * переезжает в корзину, и это может быть удаление, идущее прямо сейчас.
     */
    private fun dropOrphanInfos(v: Vfs, root: String, present: Set<String>) {
        val dir = infoDir(root)
        val infos = try {
            v.list(dir)
        } catch (_: IOException) {
            return
        }
        // Время файла — настоящее, поэтому и сравниваем с настоящим, а не с [clock] (его подменяют тесты).
        val border = System.currentTimeMillis() - ORPHAN_AGE_MS
        for (info in infos) {
            if (!info.name.endsWith(".trashinfo") || info.name.removeSuffix(".trashinfo") in present) continue
            if (info.modifiedMs in 1 until border) runCatching { v.delete(info.path) }
        }
    }

    fun infoFor(trashedPath: String): TrashInfo? {
        val (root, name) = split(trashedPath) ?: return null
        return readInfo(vfs(trashedPath), Paths.join(infoDir(root), "$name.trashinfo"))
    }

    /**
     * Можно ли вернуть объект корзины на [original]: только в пределах того же тома, что и сама
     * корзина. Записи .trashinfo лежат в общем хранилище — чужое приложение могло подложить путь
     * в Android/data или на другой том, а восстановление идёт с правами Glass FM (и Shizuku).
     */
    fun isRestorable(trashedPath: String, original: String): Boolean {
        val (root, _) = split(trashedPath) ?: return false
        return Paths.isInside(original, root) && !Paths.isSameOrInside(original, trashDir(root)) &&
            original.split('/').none { it == ".." || it == "." }
    }

    /** Убрать запись .trashinfo (после восстановления или окончательного удаления). */
    fun forget(trashedPath: String) {
        val (root, name) = split(trashedPath) ?: return
        val info = Paths.join(infoDir(root), "$name.trashinfo")
        val v = vfs(info)
        if (v.stat(info) != null) runCatching { v.delete(info) }
    }

    /** Объекты, пролежавшие дольше [days] дней. */
    fun expired(days: Int): List<FileItem> {
        if (days <= 0) return emptyList()
        val border = clock() - days * 86_400_000L
        return list().filter { (it.trash?.deletedMs ?: Long.MAX_VALUE) < border }
    }

    /** (корень тома, имя в files/) для пути объекта корзины. */
    private fun split(trashedPath: String): Pair<String, String>? {
        val marker = "/$DIR/files/"
        val i = trashedPath.indexOf(marker)
        if (i < 0) return null
        val name = trashedPath.substring(i + marker.length)
        if ('/' in name) return null
        return trashedPath.substring(0, i).ifEmpty { "/" } to name
    }

    private fun readInfo(v: Vfs, infoPath: String): TrashInfo? = try {
        val text = v.openRead(infoPath).use { it.readBytes().decodeToString() }
        parseInfo(text)
    } catch (_: IOException) {
        null
    }

    companion object {
        const val DIR = ".Trash-glassfm"
        private const val MAX_NAME_ATTEMPTS = 1000
        private const val ORPHAN_AGE_MS = 60_000L
        private const val DATE = "yyyy-MM-dd'T'HH:mm:ss"

        fun infoText(originalPath: String, deletedMs: Long): String {
            val encoded = originalPath.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val date = SimpleDateFormat(DATE, Locale.ROOT).format(Date(deletedMs))
            return "[Trash Info]\nPath=$encoded\nDeletionDate=$date\n"
        }

        fun parseInfo(text: String): TrashInfo? {
            var path: String? = null
            var date = 0L
            for (line in text.lineSequence()) {
                when {
                    line.startsWith("Path=") -> path = URLDecoder.decode(line.removePrefix("Path=").replace("+", "%2B"), "UTF-8")
                    line.startsWith("DeletionDate=") -> date = runCatching {
                        SimpleDateFormat(DATE, Locale.ROOT).parse(line.removePrefix("DeletionDate="))!!.time
                    }.getOrDefault(0L)
                }
            }
            return path?.let { TrashInfo(it, date) }
        }
    }
}

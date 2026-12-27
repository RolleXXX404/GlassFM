package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.TrashInfo
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.CharacterCodingException
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale
import java.util.UUID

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

    fun moveToTrash(item: FileItem): TrashedEntry = moveToTrash(item) {}

    internal fun moveToTrash(item: FileItem, beforeMove: () -> Unit): TrashedEntry {
        val v = vfs(item.path)
        val root = v.trashRoot(item.path) ?: throw TrashUnavailableException("Для этого места корзины нет")
        if (Paths.isSameOrInside(item.path, trashDir(root))) throw TrashUnavailableException("Объект уже в корзине")
        val source = FileVersion(item, v)
        val metadata = infoText(item.path, clock()).toByteArray()
        if (metadata.size > MAX_INFO_BYTES) throw IOException("Путь слишком длинный для корзины — сократите его")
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
            // Длинное имя может помещаться само, но не вместе с ".trashinfo".
            // Отображаемое и восстанавливаемое имя всё равно берётся из записи.
            if ("$name.trashinfo".toByteArray().size >= 255) {
                val ext = Names.split(item.name, item.isDirectory).second.takeIf { it.toByteArray().size <= 32 }.orEmpty()
                name = "item-${UUID.randomUUID()}$ext"
            }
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
        val trashed = Paths.join(files, name)
        try {
            v.openWrite(infoPath, metadata.size.toLong()).use { it.write(metadata) }
            val saved = v.openRead(infoPath).use { it.readAtMost(metadata.size + 1) }
            if (!metadata.contentEquals(saved)) throw IOException("Не удалось проверить запись корзины — файл оставлен на месте")
            source.requireUnchanged()
            beforeMove()
        } catch (e: Exception) {
            runCatching { v.delete(infoPath) }
            throw e
        }
        val entry = TrashedEntry(item.path, trashed)
        try {
            v.rename(item.path, trashed)
        } catch (e: IOException) {
            // Потеря ответа не означает отказ. Если исход неясен, сохраняем запись и
            // не предлагаем удалить заново: по прежнему пути уже может быть другой файл.
            val before = v.stat(item.path)
            val after = v.stat(trashed)
            if (before == null && source.matches(after)) return entry
            if (after == null && source.matches(before)) {
                runCatching { v.delete(infoPath) }
                throw TrashUnavailableException(e.humanMessage())
            }
            throw IOException("Не удалось подтвердить перенос — проверьте корзину и исходную папку", e)
        }
        return entry
    }

    private fun ensureLayout(v: Vfs, root: String) {
        val dir = trashDir(root)
        for (p in listOf(dir, filesDir(root), infoDir(root))) {
            if (v.stat(p) == null) runCatching { v.mkdir(p) }
            if (!v.isPlainDirectory(p)) throw TrashUnavailableException("Проверьте папку корзины «$p» — она недоступна или является ссылкой")
        }
        val nomedia = Paths.join(dir, ".nomedia")
        if (v.stat(nomedia) == null) runCatching { v.createFile(nomedia) }
    }

    private fun Vfs.isPlainDirectory(path: String): Boolean = try {
        stat(path)?.let { it.isDirectory && !it.isSymlink } == true
    } catch (_: IOException) {
        false
    }

    /** Все объекты всех корзин, новые сверху. Записи без объекта убираются. */
    fun list(): List<FileItem> = roots().distinct().flatMap { listRoot(it) }.sortedByDescending { it.trash?.deletedMs ?: 0 }

    private fun listRoot(root: String): List<FileItem> {
        val files = filesDir(root)
        val v = vfs(files)
        val entries = try {
            if (!v.isPlainDirectory(trashDir(root)) || !v.isPlainDirectory(files)) return emptyList()
            v.list(files).filter { it.isDirectChildOf(files) }
        } catch (_: IOException) {
            return emptyList()
        }
        val hasInfo = v.isPlainDirectory(infoDir(root))
        if (hasInfo) dropOrphanInfos(v, root, entries.map { it.name }.toSet())
        return entries.map { entry ->
            val info = if (hasInfo) readInfo(v, Paths.join(infoDir(root), entry.name + ".trashinfo")) else null
            entry.copy(
                name = info?.let { Paths.name(it.originalPath) } ?: entry.name,
                isHidden = false,
                // У старого снимка может быть вчерашняя дата удаления. Время файла её не заменяет.
                trash = info ?: TrashInfo(originalPath = "", deletedMs = 0),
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
            if (!info.isDirectChildOf(dir) || info.isDirectory || info.isSymlink) continue
            if (!info.name.endsWith(".trashinfo") || info.name.removeSuffix(".trashinfo") in present) continue
            if (info.modifiedMs !in 1 until border) continue
            if (!Names.isSafeEntryName(info.name.removeSuffix(".trashinfo"))) continue
            // Листинг мог пропустить объект при краткой ошибке или устареть,
            // пока мы читали второй каталог. Его запись нужна для восстановления.
            val objectPath = Paths.join(filesDir(root), info.name.removeSuffix(".trashinfo"))
            try {
                if (!v.isPlainDirectory(filesDir(root)) || !v.isPlainDirectory(dir)) return
                if (v.stat(objectPath) != null || v.stat(info.path) != info) continue
                v.delete(info.path)
            } catch (_: IOException) {
                // Сомнительную запись можно проверить при следующем открытии корзины.
            } catch (_: SecurityException) {
                return
            }
        }
    }

    fun infoFor(trashedPath: String): TrashInfo? {
        val (root, name) = split(trashedPath) ?: return null
        val v = vfs(trashedPath)
        if (!v.isPlainDirectory(trashDir(root)) || !v.isPlainDirectory(filesDir(root)) || !v.isPlainDirectory(infoDir(root))) return null
        return readInfo(v, Paths.join(infoDir(root), "$name.trashinfo"))
    }

    /**
     * Можно ли вернуть объект корзины на [original]: только в пределах того же тома, что и сама
     * корзина. Записи .trashinfo лежат в общем хранилище — чужое приложение могло подложить путь
     * в Android/data или на другой том, а восстановление идёт с правами Glass FM (и Shizuku).
     */
    fun isRestorable(trashedPath: String, original: String): Boolean {
        val (root, _) = split(trashedPath) ?: return false
        if (Paths.isRemote(original) || !Paths.isInside(original, root)) return false
        val names = original.removePrefix(root.trimEnd('/') + "/").split('/')
        if (names.first().equals(DIR, ignoreCase = true) || names.any { !Names.isSafeEntryName(it) }) return false
        // Запись могла быть подменена, а на месте прежней папки могла появиться ссылка.
        var path = root
        for (name in names.dropLast(1)) {
            path = Paths.join(path, name)
            val dir = vfs(path).stat(path) ?: break
            if (!dir.isDirectory || dir.isSymlink) return false
        }
        return true
    }

    /** Убрать запись .trashinfo (после восстановления или окончательного удаления). */
    fun forget(trashedPath: String, expected: TrashInfo? = null) {
        val (root, name) = split(trashedPath) ?: return
        val info = Paths.join(infoDir(root), "$name.trashinfo")
        val v = vfs(info)
        if (!v.isPlainDirectory(trashDir(root)) || !v.isPlainDirectory(infoDir(root)) || !v.isPlainDirectory(filesDir(root))) return
        try {
            if (v.stat(trashedPath) != null) return
            val saved = v.stat(info) ?: return
            if (saved.isDirectory || saved.isSymlink) return
            val record = FileVersion(saved, v)
            fun stillFree(): Boolean =
                v.isPlainDirectory(trashDir(root)) && v.isPlainDirectory(infoDir(root)) && v.isPlainDirectory(filesDir(root)) &&
                    record.matches(v.stat(info)) && v.stat(trashedPath) == null &&
                    (v.localFile(trashedPath) == null || vacant(trashedPath))
            if (expected != null) {
                var now = readInfo(v, info)
                // После восстановления могла сорваться только проверка метаданных.
                // Повторяем одно чтение, если та же запись всё ещё указывает на свободное место.
                if (now == null && record.key != null && stillFree()) now = readInfo(v, info)
                if (now != expected) return
            }
            if (stillFree()) v.delete(info)
        } catch (_: IOException) {
            // При сомнении оставляем запись для обычной проверки осиротевших метаданных.
        } catch (_: SecurityException) {
            return
        }
    }

    /** Проверяем и записи с потерянной датой, которые разрешено удалять только вручную. */
    internal fun sameEntry(item: FileItem): Boolean {
        val expected = item.trash ?: return true
        val (root, _) = split(item.path) ?: return false
        val v = vfs(item.path)
        if (!v.isPlainDirectory(trashDir(root)) || !v.isPlainDirectory(filesDir(root))) return false
        return (infoFor(item.path) ?: TrashInfo("", 0)) == expected
    }

    /** Объекты, пролежавшие дольше [days] дней. */
    fun expired(days: Int): List<FileItem> {
        if (days <= 0) return emptyList()
        val border = clock() - days * 86_400_000L
        return list().filter { entry ->
            val info = entry.trash ?: return@filter false
            info.deletedMs in 1 until border && isRestorable(entry.path, info.originalPath)
        }
    }

    /** Лимит хранения и метаданные могли измениться с момента отбора кандидатов. */
    internal fun stillExpired(entry: FileItem, days: Int): Boolean {
        val info = entry.trash ?: return false
        if (days <= 0 || info.deletedMs !in 1 until clock() - days * 86_400_000L) return false
        return infoFor(entry.path) == info && isRestorable(entry.path, info.originalPath)
    }

    /** (корень тома, имя в files/) для пути объекта корзины. */
    private fun split(trashedPath: String): Pair<String, String>? {
        val marker = "/$DIR/files/"
        val i = trashedPath.indexOf(marker)
        if (i < 0) return null
        val name = trashedPath.substring(i + marker.length)
        if (!Names.isSafeEntryName(name) || Paths.isRemote(trashedPath)) return null
        val root = trashedPath.substring(0, i).ifEmpty { "/" }
        if (vfs(trashedPath).trashRoot(trashedPath) != root && root !in roots()) return null
        return root to name
    }

    private fun readInfo(v: Vfs, infoPath: String): TrashInfo? {
        return try {
            val file = v.stat(infoPath) ?: return null
            if (file.isDirectory || file.isSymlink || file.sizeBytes !in 0L..MAX_INFO_BYTES.toLong()) return null
            val limit = if (file.sizeKnown) file.sizeBytes.toInt() else MAX_INFO_BYTES
            val bytes = v.openRead(infoPath).use { it.readAtMost(limit + 1) }
            if (bytes.size > limit || (file.sizeKnown && bytes.size != limit)) return null
            parseInfo(bytes.decodeToString(throwOnInvalidSequence = true))
        } catch (_: IOException) {
            null
        }
    }

    companion object {
        const val DIR = ".Trash-glassfm"
        private const val MAX_NAME_ATTEMPTS = 1000
        private const val ORPHAN_AGE_MS = 60_000L
        // Путь до 4096 байт даже при тройном расширении %XX оставляет место заголовку и дате.
        private const val MAX_INFO_BYTES = 16 * 1024
        private val dateFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)

        fun infoText(originalPath: String, deletedMs: Long): String {
            val encoded = originalPath.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
            val date = dateFormat.format(Instant.ofEpochMilli(deletedMs).atZone(ZoneId.systemDefault()))
            return "[Trash Info]\nPath=$encoded\nDeletionDate=$date\n"
        }

        fun parseInfo(text: String): TrashInfo? {
            if (text.length > MAX_INFO_BYTES) return null
            val lines = text.lineSequence().iterator()
            if (!lines.hasNext() || lines.next() != "[Trash Info]") return null
            var path: String? = null
            var date: Long? = null
            for (line in lines) {
                when {
                    line.startsWith("Path=") -> {
                        if (path != null) return null
                        path = decodePath(line.removePrefix("Path=")) ?: return null
                    }
                    line.startsWith("DeletionDate=") -> {
                        val value = line.removePrefix("DeletionDate=")
                        if (date != null || value.length != 19) return null
                        date = try {
                            LocalDateTime.parse(value, dateFormat).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        } catch (_: DateTimeException) {
                            return null
                        }
                    }
                }
            }
            return TrashInfo(path ?: return null, date ?: return null)
        }

        /** %XX декодируем в байты. Неверный UTF-8 нельзя незаметно заменить на другой путь. */
        private fun decodePath(value: String): String? {
            val bytes = value.toByteArray()
            var read = 0
            var written = 0
            while (read < bytes.size) {
                var b = bytes[read++]
                if (b == '%'.code.toByte()) {
                    if (bytes.size - read < 2) return null
                    val high = bytes[read++].toInt().toChar().digitToIntOrNull(16) ?: return null
                    val low = bytes[read++].toInt().toChar().digitToIntOrNull(16) ?: return null
                    b = (high * 16 + low).toByte()
                }
                if (b == 0.toByte()) return null
                bytes[written++] = b
            }
            return try {
                bytes.decodeToString(endIndex = written, throwOnInvalidSequence = true).takeIf { it.isNotEmpty() }
            } catch (_: CharacterCodingException) {
                null
            }
        }
    }
}

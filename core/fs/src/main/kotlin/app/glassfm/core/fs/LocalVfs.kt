package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.DirectoryIteratorException
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes

/**
 * java.io заменяет недекодируемые байты символом U+FFFD. При совпадении имён stat,
 * копирование и удаление обратились бы к чужому файлу. В редком случае U+FFFD сверяем
 * имена с путями NIO, где можно отличить настоящий символ от подстановки.
 */
fun File.listLocalNames(): Array<String>? {
    val names = list() ?: return null
    if (names.none { '\uFFFD' in it }) return names
    val checked = ArrayList<String>(names.size)
    val dir = toPath()
    try {
        Files.newDirectoryStream(dir).use { entries ->
            for (child in entries) {
                val name = child.fileName.toString()
                if (dir.resolve(name) != child) throw IOException("В папке есть имя, которое нельзя прочитать в UTF-8")
                checked += name
            }
        }
    } catch (e: DirectoryIteratorException) {
        throw e.cause ?: IOException("Не удалось прочитать папку", e)
    }
    return checked.toTypedArray()
}

/**
 * Обычные файлы через java.io/java.nio. [lister] — быстрый листинг (Rust),
 * [trashRootFor] — где у пути корзина (корень тома).
 */
class LocalVfs(
    private val lister: DirectoryLister? = null,
    private val trashRootFor: (String) -> String? = Volumes::rootOf,
) : Vfs {

    override fun stat(path: String): FileItem? {
        val file = File(path)
        val p = file.toPath()
        return try {
            val attrs = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (attrs.isSymbolicLink) {
                // Ссылка: тип и размер — у цели (в папку по ссылке можно войти); битая — как пустой файл.
                val target = runCatching { Files.readAttributes(p, BasicFileAttributes::class.java) }.getOrNull()
                item(file, target ?: attrs, symlink = true)
            } else {
                item(file, attrs, symlink = false)
            }
        } catch (_: IOException) {
            null
        }
    }

    override fun fileKey(path: String): Any? =
        Files.readAttributes(File(path).toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS).fileKey()

    private fun item(file: File, attrs: BasicFileAttributes, symlink: Boolean) = FileItem(
        path = file.path,
        name = file.name.ifEmpty { file.path },
        isDirectory = attrs.isDirectory,
        sizeBytes = if (attrs.isRegularFile) attrs.size() else 0L,
        modifiedMs = attrs.lastModifiedTime().toMillis(),
        isSymlink = symlink,
    )

    override fun list(path: String): List<FileItem> =
        lister?.list(path, false) ?: localList(path, false) {}

    override suspend fun listForDisplay(path: String, countChildren: Boolean): List<FileItem> {
        val ctx = currentCoroutineContext()
        ctx.ensureActive()
        val fast = lister?.listForDisplay(path, countChildren)
        ctx.ensureActive()
        return fast ?: localList(path, countChildren) { ctx.ensureActive() }
    }

    private inline fun localList(path: String, counts: Boolean, checkpoint: () -> Unit): List<FileItem> {
        val dir = File(path)
        val names = dir.listLocalNames() ?: throw IOException(
            when {
                !dir.exists() -> "Папка не найдена"
                !dir.isDirectory -> "Это не папка"
                else -> "Нет доступа к папке «${dir.name}»"
            }
        )
        return names.mapNotNull { name ->
            checkpoint()
            val item = stat(Paths.join(path, name)) ?: return@mapNotNull null
            if (counts && item.isDirectory) item.copy(childCount = childCount(item.path, checkpoint)) else item
        }
    }

    /** Не храним все имена вложенной папки ради одного числа. */
    private inline fun childCount(path: String, checkpoint: () -> Unit): Int = try {
        Files.newDirectoryStream(File(path).toPath()).use { entries ->
            var n = 0
            for (entry in entries) {
                if (n and 63 == 0) checkpoint()
                if (n == Int.MAX_VALUE) return -1
                n++
            }
            n
        }
    } catch (_: IOException) {
        -1
    } catch (_: DirectoryIteratorException) {
        -1
    } catch (_: SecurityException) {
        -1
    }

    override fun mkdir(path: String) {
        io { Files.createDirectory(File(path).toPath()) }
    }

    override fun createFile(path: String) {
        io { Files.createFile(File(path).toPath()) }
    }

    @Synchronized
    override fun rename(from: String, to: String) {
        val target = File(to)
        // Без перехода по ссылке: битая ссылка на месте цели — тоже «занято», rename(2) молча её заменил бы.
        if (Files.exists(target.toPath(), LinkOption.NOFOLLOW_LINKS)) throw IOException("Уже существует: ${target.name}")
        // File.renameTo — чистый rename(2): между томами он честно падает, и движок переходит
        // к копированию с прогрессом (Files.move скопировал бы молча и без отмены).
        if (!File(from).renameTo(target)) throw IOException("Не удалось переместить «${File(from).name}»")
    }

    /**
     * Публикует готовый обычный файл одним rename, без промежутка, когда имя отсутствует.
     * ATOMIC_MOVE исключает неявное копирование между томами. Запись на носитель после
     * потери питания этим не гарантируется. Для каталогов и ссылок остаётся обычный путь.
     */
    @Synchronized
    internal fun replaceAtomically(replacement: String, target: String): Boolean {
        val from = File(replacement).toPath()
        val to = File(target).toPath()
        val source = Files.readAttributes(from, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        val old = Files.readAttributes(to, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!source.isRegularFile || !old.isRegularFile) return false
        // rename двух жёстких ссылок на один объект вернул бы успех, оставив оба имени.
        if (source.fileKey() != null && source.fileKey() == old.fileKey()) return false
        return try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            true
        } catch (_: AtomicMoveNotSupportedException) {
            false
        } catch (_: FileAlreadyExistsException) {
            false
        } catch (_: UnsupportedOperationException) {
            false
        }
    }

    override fun delete(path: String) {
        io { Files.delete(File(path).toPath()) }
    }

    override fun openRead(path: String): InputStream = try {
        FileInputStream(path)
    } catch (e: FileNotFoundException) {
        throw IOException(openError(path, e), e)
    }

    /** Сравнение дубликатов не должно открывать цель подставленной ссылки. */
    internal fun openRegular(path: String): InputStream =
        Files.newInputStream(File(path).toPath(), java.nio.file.StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)

    internal fun openNew(path: String): OutputStream =
        Files.newOutputStream(File(path).toPath(), java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE)

    override fun openWrite(path: String, size: Long): OutputStream = try {
        FileOutputStream(path)
    } catch (e: FileNotFoundException) {
        throw IOException(openError(path, e), e)
    }

    private fun openError(path: String, e: FileNotFoundException): String {
        val name = File(path).name
        val msg = e.message.orEmpty()
        return when {
            "Permission denied" in msg || "EACCES" in msg -> "Нет доступа к «$name»"
            "No space" in msg || "ENOSPC" in msg -> "Недостаточно места для «$name»"
            "Read-only" in msg || "EROFS" in msg -> "Носитель только для чтения"
            else -> "Не удалось открыть «$name»"
        }
    }

    override fun setModified(path: String, ms: Long) {
        File(path).setLastModified(ms)
    }

    override fun canRename(from: String, to: String): Boolean {
        val a = Volumes.rootOf(from)
        val b = Volumes.rootOf(to)
        // Вне /storage том не определить заранее: пробуем rename, при отказе движок скопирует.
        return if (a != null || b != null) a == b else true
    }

    override fun trashRoot(path: String): String? = trashRootFor(path)

    override fun localFile(path: String): File = File(path)

    override fun freeSpace(path: String): Long? {
        // Ближайшая существующая папка: целевой ещё может не быть.
        var f: File? = File(path)
        while (f != null && !f.exists()) f = f.parentFile
        return f?.usableSpace?.takeIf { it > 0 }
    }

    private inline fun <T> io(block: () -> T): T = try {
        block()
    } catch (e: IOException) {
        throw IOException(e.humanMessage(), e)
    }
}

object Volumes {
    /**
     * Корень тома для путей общего хранилища: /storage/emulated/0, /storage/1A2B-3C4D.
     * null — путь вне общего хранилища (корень устройства, сеть).
     */
    fun rootOf(path: String): String? {
        val end = rootEnd(path)
        return if (end < 0) null else path.substring(0, end)
    }

    /** Читаем один или два сегмента вместо разбиения всего пути при каждом запросе. */
    internal fun rootEnd(path: String): Int {
        if (!path.startsWith("/storage/")) return -1
        val begin = "/storage/".length
        val end = path.indexOf('/', begin).let { if (it < 0) path.length else it }
        if (end == begin || (end == "/storage/self".length && path.startsWith("/storage/self"))) return -1
        if (end != "/storage/emulated".length || !path.startsWith("/storage/emulated")) return end
        val user = end + 1
        if (user >= path.length || path[user] == '/') return -1
        return path.indexOf('/', user).let { if (it < 0) path.length else it }
    }
}

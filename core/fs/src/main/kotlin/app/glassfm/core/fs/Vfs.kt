package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import app.glassfm.core.model.formatBytes
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.StorageAnalysis
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * Файловая система одного вида: локальная (java.io), привилегированная (Shizuku), сетевая.
 * Методы блокирующие — движок зовёт их из Dispatchers.IO. Ошибки — [IOException] с понятным
 * человеку текстом: он показывается как есть.
 */
interface Vfs {
    /** null — объекта нет. */
    fun stat(path: String): FileItem?

    /** Идентификатор объекта для сравнения внутри одной операции. null — Vfs его не предоставляет. */
    fun fileKey(path: String): Any? = null

    /** Движку нужны записи текущего каталога без подсчёта содержимого каждой папки. */
    fun list(path: String): List<FileItem>

    /** Только обозреватель запрашивает счётчики. Вызывается на потоке ввода-вывода. */
    suspend fun listForDisplay(path: String, countChildren: Boolean): List<FileItem> = list(path)

    /** Одна папка; ошибка, если уже есть. */
    fun mkdir(path: String)

    /** Пустой файл; ошибка, если уже есть. */
    fun createFile(path: String)

    /** Переименование/перемещение в пределах одного тома. Цель не должна существовать. */
    fun rename(from: String, to: String)

    /** Файл или пустая папка. */
    fun delete(path: String)

    fun openRead(path: String): InputStream

    /**
     * Создаёт файл или обрезает существующий. [size] ≥ 0 — сколько байтов будет записано, если
     * это известно заранее: сетевые системы шлют его серверу (WebDAV — Content-Length; без него
     * иные серверы, например Яндекс.Диск, запись не принимают). Один метод, а не перегрузка:
     * обёртка над Vfs (by-делегирование) не может перехватить одну форму и пропустить другую.
     */
    fun openWrite(path: String, size: Long = -1): OutputStream

    fun setModified(path: String, ms: Long) {}

    /** Можно ли перенести [from] в [to] переименованием, без копирования (один том). */
    fun canRename(from: String, to: String): Boolean

    /** Корень тома, в котором живёт корзина для [path]; null — корзины здесь нет. */
    fun trashRoot(path: String): String? = null

    /** Объект как обычный файл java.io — для миниатюр, архивов и передачи в другие приложения. */
    fun localFile(path: String): File? = null

    /** Свободно байтов на томе пути; null — неизвестно (сеть, Shizuku). */
    fun freeSpace(path: String): Long? = null

    /** Домашняя папка пользователя на сервере (SFTP, FTP) для пути с тем же сервером; null — нет такой. */
    fun home(path: String): String? = null
}

/** Запись листинга обязана указывать на одно звено именно запрошенного каталога. */
fun FileItem.isDirectChildOf(directory: String): Boolean =
    Names.isSafeEntryName(name) && path == Paths.join(directory, name)

/**
 * Подменяет [target] готовым [replacement] (оба — в одной папке). Где нет атомарной
 * замены, прежний файл отводится в сторону и удаляется только после успешной подмены.
 */
fun Vfs.swapIn(replacement: String, target: String, journal: OperationJournal? = null) {
    if (this is LocalVfs && replaceAtomically(replacement, target)) return
    publishWithBackup(replacement, target, journal, allowFallback = false) { backup ->
        runCatching { delete(backup) }.isSuccess
    }
}

/** Журнал должен пережить и второй сбой при откате. Разрешаем переход к копированию
 * только после успешного возврата прежнего имени. */
internal inline fun Vfs.publishWithBackup(
    replacement: String, target: String, journal: OperationJournal?, allowFallback: Boolean,
    clean: (String) -> Boolean,
): Boolean {
    val backup = backupName(target)
    journal?.beforeBackup(this, target, backup, replacement).use { ticket ->
        rename(target, backup)
        try {
            rename(replacement, target)
        } catch (e: Throwable) {
            try {
                rename(backup, target)
                ticket?.finish()
            } catch (restore: Throwable) {
                e.addSuppressed(restore)
                throw e
            }
            if (allowFallback && e is IOException) return false
            throw e
        }
        if (clean(backup)) ticket?.finish()
        return true
    }
}

private val workIds = AtomicLong(System.nanoTime())

/** У коротких имён оставляем подсказку для ручного восстановления. Длинные
 * не режем посередине: усечённый префикс нельзя принять за исходное имя. */
private fun workingPath(target: String, role: String): String {
    val parent = Paths.parent(target) ?: throw IOException("Нельзя заменить корень хранилища")
    val suffix = ".glassfm-$role-${workIds.incrementAndGet()}"
    val full = ".${Paths.name(target)}$suffix"
    return Paths.join(parent, if (full.toByteArray().size < 255) full else suffix)
}

fun partName(target: String): String = workingPath(target, "part")

internal fun backupName(target: String): String = workingPath(target, "old")

/** Временные файлы Glass FM, оставшиеся после сбоя (их видно с «показывать скрытые»). */
fun isLeftover(name: String): Boolean = name.startsWith('.') && (".glassfm-part-" in name || ".glassfm-old-" in name || name.startsWith(".glassfm-rename-"))

/** Свободного места не хватит: [need] байт, [free] есть. */
class NoSpaceException(need: Long, free: Long) :
    IOException("Недостаточно места: нужно ${formatBytes(need)}, свободно ${formatBytes(free)}")

/** Какая файловая система обслуживает путь. */
fun interface VfsResolver {
    fun vfsFor(path: String): Vfs
    val journal: OperationJournal? get() = null
}

/** Быстрый листинг папки (Rust-ядро). null — не получилось, нужен обычный путь. */
fun interface DirectoryLister {
    fun list(path: String, countChildren: Boolean): List<FileItem>?
    suspend fun listForDisplay(path: String, countChildren: Boolean): List<FileItem>? = list(path, countChildren)
}

/** Аналитика и поиск по дереву. Реализация с Rust-ядром — в :core:nativebridge. */
interface StorageAnalyzer {
    suspend fun analyze(root: String, topFiles: Int = 50): StorageAnalysis

    /** Найденные объекты; не больше [limit]. Отмена корутины прерывает обход. */
    suspend fun search(root: String, query: SearchQuery, limit: Int = 1000): List<FileItem>
}

/** Текст ошибки для человека: исключения java.nio по-русски. */
fun Throwable.humanMessage(): String = when (this) {
    is OutOfMemoryError -> "Не хватило памяти — папка или ответ сервера слишком велики"
    is java.nio.file.NoSuchFileException -> "Не найдено: ${file?.substringAfterLast('/')}"
    is java.nio.file.FileAlreadyExistsException -> "Уже существует: ${file?.substringAfterLast('/')}"
    is java.nio.file.AccessDeniedException -> "Нет доступа: ${file?.substringAfterLast('/')}"
    is java.nio.file.DirectoryNotEmptyException -> "Папка не пуста: ${file?.substringAfterLast('/')}"
    is java.nio.file.NotDirectoryException -> "Не папка: ${file?.substringAfterLast('/')}"
    is java.nio.file.FileSystemException -> reason ?: message ?: "Ошибка файловой системы"
    else -> message ?: javaClass.simpleName
}

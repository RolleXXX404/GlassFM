package app.glassfm.feature.editor

import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.partName
import app.glassfm.core.fs.readAtMost
import app.glassfm.core.fs.swapIn
import app.glassfm.core.model.FileItem
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest

/** Чтение и запись файла редактора — отдельно от модели экрана, чтобы проверять тестами. */
class EditorFiles(private val resolver: VfsResolver) {
    /** Ключ обнаруживает замену файла, отпечаток — правку на месте при той же дате и длине. */
    data class Stamp(
        val modifiedMs: Long,
        val size: Long,
        val key: Any?,
        val symlink: Boolean,
        val fingerprint: String? = null,
    )

    class Loaded(val bytes: ByteArray, val stamp: Stamp)

    fun load(path: String, limit: Long): Loaded {
        val v = resolver.vfsFor(path)
        val item = v.stat(path) ?: throw IOException("Файл не найден")
        val tooBig = IOException("Файл слишком большой для просмотра (больше ${limit / 1024 / 1024} МБ)")
        val bound = minOf(limit, Int.MAX_VALUE - 1L)
        if (bound < 0 || item.sizeBytes > bound) throw tooBig
        val before = stampOf(v, item)
        // Не больше предела, даже если файл растёт прямо сейчас (журнал).
        val bytes = v.openRead(path).use { it.readAtMost(bound.toInt() + 1) }
        if (bytes.size > bound) throw tooBig
        if ((item.sizeKnown && bytes.size.toLong() != item.sizeBytes) || v.stamp(path) != before) {
            throw IOException("Файл изменился или прочитан не целиком — откройте его заново")
        }
        return Loaded(bytes, before.withBytes(bytes))
    }

    /** Версия для показа вопроса о замене. Нет файла — можно подтвердить только создание. */
    fun version(path: String): Stamp? = resolver.vfsFor(path).versionOf(path)

    /**
     * Записывает [bytes], если текущий файл соответствует [expected]. При конфликте
     * возвращает null. Разрешение на перезапись — это новая проверенная версия.
     */
    fun save(path: String, bytes: ByteArray, expected: Stamp?): Stamp? {
        val v = resolver.vfsFor(path)
        val current = v.stat(path)
        if (current?.isDirectory == true) throw IOException("На месте файла папка — проверьте путь")
        val before = current?.let { stampOf(v, it) }
        if (before != expected?.copy(fingerprint = null)) return null
        // Публикуем готовую копию на месте цели, сохраняя саму ссылку.
        // Когда путь к цели неизвестен, прямая запись могла бы оборваться после обрезки.
        val target = if (current?.isSymlink == true) {
            v.localFile(path)?.canonicalPath
                ?: throw IOException("Для сохранения откройте сам файл по пути, на который указывает ссылка")
        } else path
        val dest = if (target == path) v else resolver.vfsFor(target)
        if (!replace(dest, target, bytes, before != null) { v.versionOf(path) == expected }) return null
        return v.stamp(path)?.withBytes(bytes) ?: throw IOException("Файл исчез сразу после сохранения")
    }

    /**
     * Сначала полная копия рядом под скрытым именем, потом подмена: ни сбой посреди записи,
     * ни нехватка места не оставляют файл обрезанным, а старый удаляется только после успеха.
     */
    private fun replace(v: Vfs, path: String, bytes: ByteArray, exists: Boolean, unchanged: () -> Boolean): Boolean {
        val temp = partName(path)
        var saved = false
        try {
            v.openWrite(temp, bytes.size.toLong()).use { it.write(bytes) }
            val written = v.stat(temp)
            val complete = if (written != null && written.sizeKnown) {
                !written.isDirectory && !written.isSymlink && written.sizeBytes == bytes.size.toLong()
            } else {
                v.openRead(temp).use { it.readAtMost(bytes.size + 1).contentEquals(bytes) }
            }
            if (!complete) throw IOException("Записан неполный файл — проверьте носитель и повторите")
            keepPermissions(v, path, temp)
            if (!unchanged()) return false
            if (exists) v.swapIn(temp, path, resolver.journal) else v.rename(temp, path)
            saved = true
            return true
        } finally {
            if (!saved) runCatching { v.delete(temp) }
        }
    }

    /** Права (исполняемый скрипт останется исполняемым) — где их видно через java.nio. */
    private fun keepPermissions(v: Vfs, from: String, to: String) {
        val a = v.localFile(from)?.toPath() ?: return
        val b = v.localFile(to)?.toPath() ?: return
        runCatching { Files.setPosixFilePermissions(b, Files.getPosixFilePermissions(a)) }
    }

    private fun Vfs.stamp(path: String) = stat(path)?.let { stampOf(this, it) }

    private fun stampOf(v: Vfs, item: FileItem): Stamp {
        val key = v.fileKey(item.path)
        val target = if (item.isSymlink) v.localFile(item.path)?.canonicalPath else null
        val identity = if (target == null) key else key to (target to resolver.vfsFor(target).fileKey(target))
        return Stamp(item.modifiedMs, if (item.sizeKnown) item.sizeBytes else -1, identity, item.isSymlink)
    }

    private fun Stamp.withBytes(bytes: ByteArray): Stamp =
        if (bytes.size > EDIT_LIMIT) this else copy(fingerprint = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString())

    /** Читаем один раз перед публикацией. На томах с грубым временем изменения
     * и на серверах без ключей одних метаданных недостаточно. */
    private fun Vfs.versionOf(path: String): Stamp? {
        val item = stat(path) ?: return null
        if (item.isDirectory) throw IOException("На месте файла папка — проверьте путь")
        val before = stampOf(this, item)
        if (before.size > EDIT_LIMIT) return before
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        var count = 0L
        openRead(path).use { input ->
            while (count <= EDIT_LIMIT) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), EDIT_LIMIT - count + 1).toInt())
                if (n < 0) break
                if (n == 0) throw IOException("Чтение остановилось — проверьте носитель и повторите")
                count += n
                digest.update(buffer, 0, n)
            }
        }
        if ((item.sizeKnown && count != item.sizeBytes) || stamp(path) != before) {
            throw IOException("Файл изменился или прочитан не целиком — проверьте его и повторите")
        }
        return if (count > EDIT_LIMIT) before else before.copy(fingerprint = digest.digest().toHexString())
    }

    companion object {
        const val EDIT_LIMIT = 2L * 1024 * 1024
    }
}

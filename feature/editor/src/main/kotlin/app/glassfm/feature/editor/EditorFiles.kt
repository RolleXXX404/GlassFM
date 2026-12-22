package app.glassfm.feature.editor

import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.partName
import app.glassfm.core.fs.readAtMost
import app.glassfm.core.fs.swapIn
import app.glassfm.core.model.FileItem
import java.io.IOException
import java.nio.file.Files

/** Чтение и запись файла редактора — отдельно от модели экрана, чтобы проверять тестами. */
class EditorFiles(private val resolver: VfsResolver) {
    /** Ключ замечает и замену файла другим с тем же размером и временем. */
    data class Stamp(val modifiedMs: Long, val size: Long, val key: Any? = null)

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
        return Loaded(bytes, before)
    }

    /**
     * Записывает [bytes]. null — файл изменили снаружи после [expected], а [overwrite] не
     * разрешён (ничего не записано); иначе — штамп сохранённого файла.
     */
    fun save(path: String, bytes: ByteArray, expected: Stamp?, overwrite: Boolean): Stamp? {
        val v = resolver.vfsFor(path)
        val current = v.stat(path)
        val before = current?.let { stampOf(v, it) }
        if (!overwrite && expected != null && before != expected) return null
        if (current?.isDirectory == true) throw IOException("На месте файла папка — проверьте путь")
        val local = v.localFile(path)
        if (current?.isSymlink == true && local == null) {
            // Сетевая ссылка без доступного пути цели. Прямая запись сохраняет ссылку.
            v.openWrite(path, bytes.size.toLong()).use { it.write(bytes) }
        } else {
            // Ссылка: пишем в её цель — подмена превратила бы ссылку в отдельный файл.
            val target = if (current?.isSymlink == true && local != null) local.canonicalPath else path
            val dest = if (target == path) v else resolver.vfsFor(target)
            // Подтверждение относится к версии перед записью. За время записи могла прийти ещё одна правка.
            if (!replace(dest, target, bytes, before != null) { v.stamp(path) == before }) return null
        }
        return v.stamp(path) ?: throw IOException("Файл исчез сразу после сохранения")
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
            if (exists) v.swapIn(temp, path) else v.rename(temp, path)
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
        val identity = if (target == null) key else key to resolver.vfsFor(target).fileKey(target)
        return Stamp(item.modifiedMs, if (item.sizeKnown) item.sizeBytes else -1, identity)
    }
}

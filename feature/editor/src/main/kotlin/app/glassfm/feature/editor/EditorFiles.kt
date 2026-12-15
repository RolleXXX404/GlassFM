package app.glassfm.feature.editor

import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.partName
import app.glassfm.core.fs.swapIn
import app.glassfm.core.model.FileItem
import java.io.IOException
import java.nio.file.Files

/** Чтение и запись файла редактора — отдельно от модели экрана, чтобы проверять тестами. */
class EditorFiles(private val resolver: VfsResolver) {
    /** Время изменения и размер, каким файл открыли или сохранили: по ним видно чужие правки. */
    data class Stamp(val modifiedMs: Long, val size: Long)

    class Loaded(val bytes: ByteArray, val stamp: Stamp)

    fun load(path: String, limit: Long): Loaded {
        val v = resolver.vfsFor(path)
        val item = v.stat(path) ?: throw IOException("Файл не найден")
        val tooBig = IOException("Файл слишком большой для просмотра (больше ${limit / 1024 / 1024} МБ)")
        if (item.sizeBytes > limit) throw tooBig
        // Не больше предела, даже если файл растёт прямо сейчас (журнал).
        val bytes = v.openRead(path).use { it.readNBytes(limit.toInt() + 1) }
        if (bytes.size > limit) throw tooBig
        return Loaded(bytes, stampOf(item))
    }

    /**
     * Записывает [bytes]. null — файл изменили снаружи после [expected], а [overwrite] не
     * разрешён (ничего не записано); иначе — штамп сохранённого файла.
     */
    fun save(path: String, bytes: ByteArray, expected: Stamp?, overwrite: Boolean): Stamp? {
        val v = resolver.vfsFor(path)
        val current = v.stat(path)
        if (!overwrite && current != null && expected != null && stampOf(current) != expected) return null
        val local = v.localFile(path)
        when {
            // Ссылка: пишем в её цель — подмена превратила бы ссылку в отдельный файл.
            current?.isSymlink == true && local != null -> local.canonicalPath.let { target -> replace(resolver.vfsFor(target), target, bytes) }
            current?.isSymlink == true -> v.openWrite(path).use { it.write(bytes) }
            else -> replace(v, path, bytes)
        }
        return v.stat(path)?.let(::stampOf) ?: throw IOException("Файл исчез сразу после сохранения")
    }

    /**
     * Сначала полная копия рядом под скрытым именем, потом подмена: ни сбой посреди записи,
     * ни нехватка места не оставляют файл обрезанным, а старый удаляется только после успеха.
     */
    private fun replace(v: Vfs, path: String, bytes: ByteArray) {
        val temp = partName(path)
        try {
            v.openWrite(temp).use { it.write(bytes) }
            keepPermissions(v, path, temp)
            if (v.stat(path) != null) v.swapIn(temp, path) else v.rename(temp, path)
        } catch (e: Exception) {
            runCatching { v.delete(temp) }
            throw e
        }
    }

    /** Права (исполняемый скрипт останется исполняемым) — где их видно через java.nio. */
    private fun keepPermissions(v: Vfs, from: String, to: String) {
        val a = v.localFile(from)?.toPath() ?: return
        val b = v.localFile(to)?.toPath() ?: return
        runCatching { Files.setPosixFilePermissions(b, Files.getPosixFilePermissions(a)) }
    }

    private fun stampOf(item: FileItem) = Stamp(item.modifiedMs, item.sizeBytes)
}

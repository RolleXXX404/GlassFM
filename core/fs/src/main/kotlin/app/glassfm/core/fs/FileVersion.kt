package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import java.io.IOException
import java.security.MessageDigest

/**
 * Снимок перед долгим чтением или вопросом о замене. Ключ отличает локальный объект
 * от другого с теми же размером и временем. На остальных Vfs доступны только метаданные.
 * Между проверкой и изменением всё ещё возможна гонка с другим процессом.
 */
class FileVersion(internal val item: FileItem, internal val vfs: Vfs) {
    internal val key = vfs.fileKey(item.path)

    fun requireUnchanged() = checkVersion(afterChildren = false)

    /** Без длины или даты не выдаём старую копию по совпадению имени. */
    fun cacheKey(): String? {
        if (!item.sizeKnown || item.modifiedMs <= 0) return null
        val identity = "${item.sizeBytes}\n${item.modifiedMs}\n${key ?: ""}\n${item.path}"
        return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).toHexString()
    }

    /** У опустевшей папки меняется время. Сверяем ключ и отдельно проверяем пустоту:
     * некоторые серверы исполняют DELETE каталога рекурсивно. */
    internal fun deleteIfUnchanged(keepNonEmpty: Boolean = false) {
        checkVersion(afterChildren = item.isDirectory)
        if (item.isDirectory && vfs.list(item.path).isNotEmpty()) {
            if (keepNonEmpty) return
            throw IOException("В «${item.name}» появились новые объекты — исходная папка сохранена")
        }
        vfs.delete(item.path)
    }

    /** После переименования сравниваем объект под новым именем, если ответ сервиса потерян. */
    internal fun matches(now: FileItem?, afterChildren: Boolean = false): Boolean =
        now != null && now.isDirectory == item.isDirectory && now.isSymlink == item.isSymlink &&
            now.sizeKnown == item.sizeKnown && now.sizeBytes == item.sizeBytes &&
            (afterChildren || now.modifiedMs == item.modifiedMs) &&
            (key == null || vfs.fileKey(now.path) == key)

    private fun checkVersion(afterChildren: Boolean) {
        if (!matches(vfs.stat(item.path), afterChildren)) {
            throw IOException("«${item.name}» изменён во время операции — проверьте файлы и повторите")
        }
    }
}

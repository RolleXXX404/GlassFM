package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import java.io.IOException

/**
 * Снимок перед долгим чтением или вопросом о замене. Ключ отличает локальный объект
 * от другого с теми же размером и временем. На остальных Vfs доступны только метаданные.
 * Между проверкой и изменением всё ещё возможна гонка с другим процессом.
 */
internal class FileVersion(val item: FileItem, val vfs: Vfs) {
    private val key = vfs.fileKey(item.path)

    fun requireUnchanged() {
        val now = vfs.stat(item.path)
        if (now == null || now.isDirectory != item.isDirectory || now.isSymlink != item.isSymlink ||
            now.sizeKnown != item.sizeKnown || now.sizeBytes != item.sizeBytes || now.modifiedMs != item.modifiedMs ||
            (key != null && vfs.fileKey(item.path) != key)
        ) {
            throw IOException("«${item.name}» изменён во время операции — проверьте файлы и повторите")
        }
    }
}

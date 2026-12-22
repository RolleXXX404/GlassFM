package app.glassfm.core.nativebridge

import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.StorageAnalysis
import java.io.IOException

/** Разбор ответов Rust-ядра (формат — native/fmnative/src/meta.rs). */
object NativePayload {
    private fun records(payload: String): List<String> {
        if (payload.startsWith('!')) throw IOException(payload.substring(1))
        return if (payload.isEmpty()) emptyList() else payload.split('\u0000')
    }

    /** Листинг: flags/size/mtime/count/name. */
    fun list(dir: String, payload: String): List<FileItem> = records(payload).mapNotNull { r ->
        val f = r.split('/', limit = 5)
        if (f.size < 5) return@mapNotNull null
        val name = f[4]
        FileItem(
            path = Paths.join(dir, name),
            name = name,
            isDirectory = 'd' in f[0],
            sizeBytes = f[1].toLongOrNull() ?: 0,
            modifiedMs = f[2].toLongOrNull() ?: 0,
            isSymlink = 'l' in f[0],
            childCount = f[3].toIntOrNull() ?: -1,
        )
    }

    /** Поиск: flags/size/mtime/path. */
    fun search(payload: String): List<FileItem> = records(payload).mapNotNull { r ->
        val f = r.split('/', limit = 4)
        if (f.size < 4) return@mapNotNull null
        val path = f[3]
        FileItem(
            path = path,
            name = Paths.name(path),
            isDirectory = 'd' in f[0],
            isSymlink = 'l' in f[0],
            sizeBytes = f[1].toLongOrNull() ?: 0,
            modifiedMs = f[2].toLongOrNull() ?: 0,
        )
    }

    /** Анализ: S/files/dirs/c0..c6, затем C/flags/bytes/files/mtime/name и T/bytes/mtime/path. */
    fun scan(root: String, payload: String): StorageAnalysis {
        var files = 0L
        var dirs = 0L
        val bytes = LongArray(FileCategory.entries.size)
        val children = ArrayList<SizedEntry>()
        val top = ArrayList<SizedEntry>()
        for (r in records(payload)) {
            when (r.firstOrNull()) {
                'S' -> {
                    val f = r.split('/')
                    files = f.getOrNull(1)?.toLongOrNull() ?: 0
                    dirs = f.getOrNull(2)?.toLongOrNull() ?: 0
                    for (i in bytes.indices) bytes[i] = f.getOrNull(3 + i)?.toLongOrNull() ?: 0
                }
                'C' -> {
                    val f = r.split('/', limit = 6)
                    if (f.size == 6) children += SizedEntry(
                        path = Paths.join(root, f[5]),
                        name = f[5],
                        isDirectory = f[1] == "d",
                        bytes = f[2].toLongOrNull() ?: 0,
                        files = f[3].toLongOrNull() ?: 0,
                        modifiedMs = f[4].toLongOrNull() ?: 0,
                    )
                }
                'T' -> {
                    val f = r.split('/', limit = 4)
                    if (f.size == 4) top += SizedEntry(
                        path = f[3],
                        name = Paths.name(f[3]),
                        isDirectory = false,
                        bytes = f[1].toLongOrNull() ?: 0,
                        files = 1,
                        modifiedMs = f[2].toLongOrNull() ?: 0,
                    )
                }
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

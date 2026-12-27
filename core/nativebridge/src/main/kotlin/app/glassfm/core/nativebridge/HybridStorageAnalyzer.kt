package app.glassfm.core.nativebridge

import app.glassfm.core.fs.DirectoryLister
import app.glassfm.core.fs.StorageAnalyzer
import app.glassfm.core.fs.listLocalNames
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.NameMatcher
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.StorageAnalysis
import app.glassfm.core.model.extensionOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicLong

// Листинг, поиск и анализ используют один реестр отмены. Токен 0 оставлен обычным операциям.
private val tokens = AtomicLong(1)

/**
 * Нативный обход в отдельном потоке: при отмене корутины ядро получает сигнал и выходит
 * при следующей проверке файла или блока данных.
 */
private suspend fun <T> native(
    decode: (String) -> T,
    block: (token: Long) -> String?,
): T = coroutineScope {
    val token = tokens.getAndIncrement()
    val work = async(Dispatchers.IO) {
        val payload = block(token)
        currentCoroutineContext().ensureActive()
        decode(payload ?: throw IOException("Ядро не вернуло результат обхода"))
    }
    try {
        work.await()
    } catch (e: CancellationException) {
        NativeBridge.nativeCancel(token)
        // await может отмениться как до старта async, так и при разборе ответа.
        // Убираем сигнал только после завершения задачи, чтобы не потерять раннюю отмену.
        work.invokeOnCompletion { NativeBridge.nativeForget(token) }
        throw e
    }
}

/** Листинг через Rust; если библиотеки нет или путь сетевой — null, и LocalVfs читает сам. */
class NativeLister : DirectoryLister {
    override fun list(path: String, countChildren: Boolean): List<FileItem>? {
        if (!NativeBridge.isLoaded || Paths.isRemote(path)) return null
        val payload = NativeBridge.nativeList(path, countChildren, 0) ?: return null
        return NativePayload.list(path, payload)
    }

    override suspend fun listForDisplay(path: String, countChildren: Boolean): List<FileItem>? {
        if (!NativeBridge.isLoaded || Paths.isRemote(path)) return null
        return native({ NativePayload.list(path, it) }) { token -> NativeBridge.nativeList(path, countChildren, token) }
    }
}

/** Rust, если .so загружена; иначе тот же алгоритм на Kotlin (приложение работает и без нативки). */
class HybridStorageAnalyzer : StorageAnalyzer {
    private companion object {
        /** Как в scan.rs, больший размер, более свежая дата, затем путь по UTF-16. */
        fun rank(bytes: Long, modified: Long, path: String, other: SizedEntry): Int {
            if (bytes != other.bytes) return other.bytes.compareTo(bytes)
            if (modified != other.modifiedMs) return other.modifiedMs.compareTo(modified)
            return path.compareTo(other.path)
        }
    }

    private class ScanChild(val name: String, val directory: Boolean, val modified: Long) {
        var bytes = 0L
        var files = 0L
    }

    override suspend fun analyze(root: String, topFiles: Int): StorageAnalysis =
        if (NativeBridge.isLoaded) {
            native({ NativePayload.scan(root, it) }) { token -> NativeBridge.nativeScan(root, topFiles, token) }
        } else {
            withContext(Dispatchers.IO) { kotlinScan(root, topFiles) }
        }

    override suspend fun search(root: String, query: SearchQuery, limit: Int): List<FileItem> {
        if (!query.isRunnable || limit <= 0) return emptyList()
        val now = System.currentTimeMillis()
        if (!NativeBridge.isLoaded) return withContext(Dispatchers.IO) { kotlinSearch(root, query, limit, now) }
        var flags = 0
        if (query.contents) flags = flags or NativeBridge.FLAG_CONTENTS
        if (query.includeHidden) flags = flags or NativeBridge.FLAG_HIDDEN
        return native({ NativePayload.search(it, root) }) { token ->
            NativeBridge.nativeSearch(
                root = root,
                text = query.text,
                flags = flags,
                category = query.category?.ordinal ?: -1,
                minSize = query.size.min ?: -1,
                maxSize = query.size.max ?: -1,
                modifiedAfterMs = query.modifiedAfterMs(now) ?: 0,
                limit = limit,
                token = token,
            )
        }
    }

    private fun children(dir: File, root: File): Array<String>? {
        val entries = dir.listLocalNames()
        if (entries == null && dir == root) {
            throw IOException(when {
                !dir.exists() -> "Папка не найдена"
                !dir.isDirectory -> "Это не папка"
                else -> "Нет доступа к папке"
            })
        }
        return entries
    }

    // internal: debugcli сверяет с ними нативное ядро (исходники моста он компилирует у себя).
    internal suspend fun kotlinScan(root: String, topN: Int): StorageAnalysis {
        val bytes = LongArray(FileCategory.entries.size)
        var files = 0L
        var dirs = 0L
        val children = ArrayList<ScanChild>()
        val bestFirst = Comparator<SizedEntry> { a, b -> rank(a.bytes, a.modifiedMs, a.path, b) }
        val top = PriorityQueue(bestFirst.reversed())
        val stack = ArrayDeque<Pair<File, ScanChild?>>()
        val context = currentCoroutineContext()
        val start = File(root)
        stack.add(start to null)
        while (stack.isNotEmpty()) {
            context.ensureActive()
            val (dir, owner) = stack.removeLast()
            val list = children(dir, start) ?: continue
            dirs++
            for (name in list) {
                context.ensureActive()
                val f = File(dir, name)
                val attrs = runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull() ?: continue
                if (attrs.isSymbolicLink) continue
                val slot = owner ?: ScanChild(name, attrs.isDirectory, attrs.lastModifiedTime().toMillis()).also(children::add)
                if (attrs.isDirectory) {
                    stack.add(f to slot)
                } else if (attrs.isRegularFile) {
                    val len = attrs.size()
                    files++
                    bytes[FileCategory.fromExtension(extensionOf(name)).ordinal] += len
                    slot.bytes += len
                    slot.files++
                    if (topN <= 0) continue
                    if (top.size == topN && len < top.element().bytes) continue
                    val modified = attrs.lastModifiedTime().toMillis()
                    if (top.size == topN) {
                        if (rank(len, modified, f.path, top.element()) >= 0) continue
                        top.poll()
                    }
                    top += SizedEntry(f.path, name, false, len, 1, modified)
                }
            }
        }
        context.ensureActive()
        children.sortWith { a, b -> if (a.bytes == b.bytes) a.name.compareTo(b.name) else b.bytes.compareTo(a.bytes) }
        return StorageAnalysis(
            root = root,
            fileCount = files,
            dirCount = dirs,
            bytesByCategory = FileCategory.entries.associateWith { bytes[it.ordinal] },
            children = children.map { child ->
                SizedEntry(Paths.join(root, child.name), child.name, child.directory, child.bytes, child.files, child.modified)
            },
            largestFiles = top.sortedWith(bestFirst),
            engine = "Kotlin",
        )
    }

    internal suspend fun kotlinSearch(root: String, q: SearchQuery, limit: Int, now: Long): List<FileItem> {
        if (!q.isRunnable || limit <= 0) return emptyList()
        val tokens = NameMatcher.tokens(q.text)
        val content = if (q.contents && q.text.isNotBlank()) ContentMatcher(q.text) else null
        val after = q.modifiedAfterMs(now)
        val fileFilters = q.category != null || q.size.min != null || q.size.max != null
        val out = ArrayList<FileItem>()
        val stack = ArrayDeque<File>()
        val start = File(root)
        val context = currentCoroutineContext()
        stack.add(start)
        while (stack.isNotEmpty() && out.size < limit) {
            context.ensureActive()
            val dir = stack.removeLast()
            val children = children(dir, start) ?: continue
            for (name in children) {
                context.ensureActive()
                if (!q.includeHidden && name.startsWith('.')) continue
                val f = File(dir, name)
                val attrs = runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull() ?: continue
                val isDir = attrs.isDirectory
                val size = if (attrs.isRegularFile) attrs.size() else 0
                val mtime = attrs.lastModifiedTime().toMillis()
                val passes = (after == null || mtime >= after) && (!fileFilters || (!isDir &&
                    (q.category == null || FileCategory.fromExtension(extensionOf(name)) == q.category) &&
                    (q.size.min == null || size >= q.size.min!!) && (q.size.max == null || size <= q.size.max!!)))
                if (isDir && !attrs.isSymbolicLink) stack.add(f)
                if (!passes) continue
                if (!NameMatcher.matches(name, tokens)) {
                    if (content == null || !attrs.isRegularFile) continue
                    val category = q.category ?: FileCategory.fromExtension(extensionOf(name))
                    if (!mayContainText(category) || !content.matches(f.toPath(), attrs, context)) continue
                }
                out += FileItem(f.path, name, isDir, size, mtime, isSymlink = attrs.isSymbolicLink)
                if (out.size >= limit) break
            }
        }
        context.ensureActive()
        return out
    }

    private fun mayContainText(category: FileCategory): Boolean =
        category == FileCategory.DOCUMENTS || category == FileCategory.OTHER
}

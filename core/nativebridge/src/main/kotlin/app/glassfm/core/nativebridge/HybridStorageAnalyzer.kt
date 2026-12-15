package app.glassfm.core.nativebridge

import app.glassfm.core.fs.DirectoryLister
import app.glassfm.core.fs.StorageAnalyzer
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.NameMatcher
import app.glassfm.core.model.Paths
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizedEntry
import app.glassfm.core.model.StorageAnalysis
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.util.PriorityQueue
import java.util.concurrent.atomic.AtomicLong

/** Листинг через Rust; если библиотеки нет или путь сетевой — null, и LocalVfs читает сам. */
class NativeLister : DirectoryLister {
    override fun list(path: String, countChildren: Boolean): List<FileItem>? {
        if (!NativeBridge.isLoaded || Paths.isRemote(path)) return null
        val payload = NativeBridge.nativeList(path, countChildren) ?: return null
        return NativePayload.list(path, payload)
    }
}

/** Rust, если .so загружена; иначе тот же алгоритм на Kotlin (приложение работает и без нативки). */
class HybridStorageAnalyzer : StorageAnalyzer {
    private val tokens = AtomicLong(1)

    /**
     * Нативный обход в отдельном потоке: при отмене корутины ядро получает сигнал и выходит
     * через несколько сотен записей, а не дочитывает всё дерево.
     */
    private suspend fun <T> native(block: (token: Long) -> T): T = coroutineScope {
        val token = tokens.getAndIncrement()
        val work = async(Dispatchers.IO) { block(token) }
        try {
            work.await()
        } catch (e: CancellationException) {
            NativeBridge.nativeCancel(token)
            throw e
        }
    }

    override suspend fun analyze(root: String, topFiles: Int): StorageAnalysis =
        if (NativeBridge.isLoaded) {
            native { token -> NativePayload.scan(root, NativeBridge.nativeScan(root, topFiles, token).orEmpty()) }
        } else {
            withContext(Dispatchers.IO) { kotlinScan(root, topFiles) }
        }

    override suspend fun search(root: String, query: SearchQuery, limit: Int): List<FileItem> {
        if (!query.isRunnable) return emptyList()
        val now = System.currentTimeMillis()
        if (!NativeBridge.isLoaded) return withContext(Dispatchers.IO) { kotlinSearch(root, query, limit, now) }
        var flags = 0
        if (query.contents) flags = flags or NativeBridge.FLAG_CONTENTS
        if (query.includeHidden) flags = flags or NativeBridge.FLAG_HIDDEN
        return native { token ->
            val payload = NativeBridge.nativeSearch(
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
            NativePayload.search(payload.orEmpty())
        }
    }

    // internal: debugcli сверяет с ними нативное ядро (исходники моста он компилирует у себя).
    internal suspend fun kotlinScan(root: String, topN: Int): StorageAnalysis {
        val bytes = LongArray(FileCategory.entries.size)
        var files = 0L
        var dirs = 0L
        val children = LinkedHashMap<String, LongArray>()
        val childMeta = HashMap<String, Pair<Boolean, Long>>()
        val top = PriorityQueue<SizedEntry>(compareBy { it.bytes })
        val stack = ArrayDeque<Pair<File, String?>>()
        stack.add(File(root) to null)
        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val (dir, owner) = stack.removeLast()
            val list = dir.listFiles() ?: continue
            dirs++
            for (f in list) {
                val attrs = runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull() ?: continue
                if (attrs.isSymbolicLink) continue
                val slot = owner ?: f.name.also {
                    children[it] = LongArray(2)
                    childMeta[it] = attrs.isDirectory to attrs.lastModifiedTime().toMillis()
                }
                if (attrs.isDirectory) {
                    stack.add(f to slot)
                } else if (attrs.isRegularFile) {
                    val len = attrs.size()
                    files++
                    bytes[FileCategory.fromExtension(f.extension).ordinal] += len
                    children.getValue(slot).let { it[0] += len; it[1]++ }
                    if (topN > 0) {
                        top += SizedEntry(f.path, f.name, false, len, 1, attrs.lastModifiedTime().toMillis())
                        if (top.size > topN) top.poll()
                    }
                }
            }
        }
        return StorageAnalysis(
            root = root,
            fileCount = files,
            dirCount = dirs,
            bytesByCategory = FileCategory.entries.associateWith { bytes[it.ordinal] },
            children = children.map { (name, v) ->
                val (isDir, mtime) = childMeta.getValue(name)
                SizedEntry(Paths.join(root, name), name, isDir, v[0], v[1], mtime)
            }.sortedByDescending { it.bytes },
            largestFiles = top.sortedByDescending { it.bytes },
            engine = "Kotlin",
        )
    }

    internal suspend fun kotlinSearch(root: String, q: SearchQuery, limit: Int, now: Long): List<FileItem> {
        val tokens = NameMatcher.tokens(q.text)
        val after = q.modifiedAfterMs(now)
        val fileFilters = q.category != null || q.size.min != null || q.size.max != null
        val out = ArrayList<FileItem>()
        val stack = ArrayDeque<File>()
        stack.add(File(root))
        while (stack.isNotEmpty() && out.size < limit) {
            currentCoroutineContext().ensureActive()
            val children = stack.removeLast().listFiles() ?: continue
            for (f in children) {
                if (!q.includeHidden && f.name.startsWith('.')) continue
                val attrs = runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS) }.getOrNull() ?: continue
                val isDir = attrs.isDirectory
                val size = if (attrs.isRegularFile) attrs.size() else 0
                val mtime = attrs.lastModifiedTime().toMillis()
                val passes = (after == null || mtime >= after) && (!fileFilters || (!isDir &&
                    (q.category == null || FileCategory.fromExtension(f.extension) == q.category) &&
                    (q.size.min == null || size >= q.size.min!!) && (q.size.max == null || size <= q.size.max!!)))
                if (passes && NameMatcher.matches(f.name, tokens)) {
                    out += FileItem(f.path, f.name, isDir, size, mtime)
                    if (out.size >= limit) break
                }
                if (isDir && !attrs.isSymbolicLink) stack.add(f)
            }
        }
        return out
    }
}

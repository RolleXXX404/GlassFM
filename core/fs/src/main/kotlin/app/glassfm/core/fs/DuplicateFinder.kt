package app.glassfm.core.fs

import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Совпадение имени не участвует в сравнении. Первый файл сохраняется при любой выборке. */
data class DuplicateGroup(val keep: FileItem, val copies: List<FileItem>)

data class DuplicateProgress(val files: Int = 0, val compared: Int = 0, val readBytes: Long = 0)

class DuplicateReport internal constructor(
    val root: String,
    val groups: List<DuplicateGroup>,
    val duplicateBytes: Long,
    val progress: DuplicateProgress,
    val skipped: Int,
    val truncated: Boolean,
    internal val checks: Map<String, CopyCheck>,
)

internal class CopyCheck(val keep: FileVersion, val copy: FileVersion, val digest: String)

private const val BLOCK = 64 * 1024
private const val PROBE = 8 * 1024

private fun String.excludedFromReview() =
    "/." in this || endsWith("/Android/data", true) || endsWith("/Android/obb", true) ||
        contains("/Android/data/", true) || contains("/Android/obb/", true)

/** Идём от известного корня тома. Прямой вход из адресной строки тоже проверяется. */
private fun Vfs.requireLocalFolder(path: String) {
    val root = trashRoot(path) ?: throw IOException("Выберите папку в общей памяти или на карте")
    if (!path.startsWith('/') || path.excludedFromReview() || !Paths.isSameOrInside(path, root)) {
        throw IOException("Выберите обычную папку вне скрытых и служебных каталогов")
    }
    var folder = path
    while (true) {
        val dir = stat(folder)
        if (dir == null || !dir.isDirectory || dir.isSymlink || dir.path != folder) {
            throw IOException("Папка недоступна или является ссылкой")
        }
        if (folder == root) return
        if (!Names.isSafeEntryName(Paths.name(folder))) throw IOException("Проверьте путь папки")
        folder = Paths.parent(folder) ?: throw IOException("Проверьте путь папки")
    }
}

private fun FileVersion.requireRegular() {
    val folder = Paths.parent(item.path) ?: throw IOException("Проверьте папку файла")
    vfs.requireLocalFolder(folder)
    requireUnchanged()
}

private fun Vfs.openCandidate(path: String) =
    if (this is LocalVfs) openRegular(path) else openRead(path)

/** Чтение ограничено известным размером. Короткие чтения допустимы, преждевременный конец — нет. */
private fun InputStream.block(buffer: ByteArray, count: Int) {
    var offset = 0
    while (offset < count) {
        val n = read(buffer, offset, count - offset)
        if (n <= 0 || n > count - offset) throw IOException("Не удалось прочитать файл целиком")
        offset += n
    }
}

/**
 * Подборка по размеру, для крупных файлов — ещё и по началу. Кандидаты с разными
 * префиксами не приходится читать до конца. Индекс существует только во время запроса.
 */
internal class DuplicateFinder(
    private val vfs: Vfs,
    private val budget: Long = (Runtime.getRuntime().maxMemory() / 12).coerceIn(2L shl 20, 32L shl 20),
    private val maxCopies: Int = 2000,
) {
    private val buffer = ByteArray(BLOCK)
    private val sha = MessageDigest.getInstance("SHA-256")
    private var files = 0
    private var compared = 0
    private var bytes = 0L
    private var skipped = 0
    private var truncated = false
    private var lastProgress = 0L

    private fun progress() = DuplicateProgress(files, compared, bytes)

    private fun emit(callback: (DuplicateProgress) -> Unit) {
        val now = System.nanoTime()
        if (now - lastProgress < 150_000_000L) return
        lastProgress = now
        callback(progress())
    }

    private suspend fun collect(root: String, onProgress: (DuplicateProgress) -> Unit): MutableList<FileItem> {
        val ctx = currentCoroutineContext()
        val rows = ArrayList<FileItem>()
        val pending = ArrayDeque<String>()
        pending.add(root)
        var remaining = budget
        while (pending.isNotEmpty()) {
            ctx.ensureActive()
            val path = pending.removeLast()
            val entries = try {
                vfs.requireLocalFolder(path)
                vfs.listForDisplay(path, countChildren = false)
            } catch (e: IOException) {
                if (path == root) throw e
                skipped++
                continue
            } catch (e: SecurityException) {
                if (path == root) throw e
                skipped++
                continue
            }
            for (item in entries) {
                ctx.ensureActive()
                if (!item.isDirectChildOf(path) || item.isHidden || item.isSymlink ||
                    item.path.excludedFromReview() || item.trash != null
                ) continue
                if (!item.isDirectory && (!item.sizeKnown || item.sizeBytes <= 0L)) continue
                remaining -= 256L + 2L * (item.path.length + item.name.length)
                if (remaining < 0) {
                    truncated = true
                    return rows
                }
                if (item.isDirectory) pending.add(item.path) else {
                    rows.add(item)
                    files++
                    if (files % 128 == 0) emit(onProgress)
                }
            }
        }
        return rows
    }

    private suspend fun fingerprint(version: FileVersion, size: Long, onProgress: (DuplicateProgress) -> Unit): String {
        val ctx = currentCoroutineContext()
        version.requireRegular()
        sha.reset()
        version.vfs.openCandidate(version.item.path).use { input ->
            var left = size
            while (left > 0) {
                ctx.ensureActive()
                val count = minOf(left, BLOCK.toLong()).toInt()
                input.block(buffer, count)
                sha.update(buffer, 0, count)
                left -= count
                bytes = addByteCount(bytes, count.toLong())
                emit(onProgress)
            }
            if (size == version.item.sizeBytes && input.read() != -1) throw IOException("Размер файла изменился")
        }
        version.requireUnchanged()
        return sha.digest().toHexString()
    }

    private suspend fun buckets(
        rows: List<FileItem>, size: Long, onProgress: (DuplicateProgress) -> Unit,
    ): Map<String, List<FileVersion>> {
        val ctx = currentCoroutineContext()
        val keys = HashSet<Any>()
        val byPrefix = LinkedHashMap<String, MutableList<FileVersion>>()
        for (file in rows) {
            ctx.ensureActive()
            try {
                val version = FileVersion(file, vfs)
                val key = version.key
                if (key == null) {
                    skipped++
                    continue
                }
                // Две жёсткие ссылки на один объект не считаем двумя копиями.
                if (!keys.add(key)) continue
                val prefix = fingerprint(version, minOf(size, PROBE.toLong()), onProgress)
                byPrefix.getOrPut(prefix) { ArrayList(2) }.add(version)
                compared++
            } catch (_: IOException) {
                skipped++
            } catch (_: SecurityException) {
                skipped++
            }
        }
        if (size <= PROBE) return byPrefix
        val byDigest = LinkedHashMap<String, MutableList<FileVersion>>()
        for (bucket in byPrefix.values) {
            ctx.ensureActive()
            if (bucket.size < 2) continue
            for (version in bucket) {
                try {
                    val digest = fingerprint(version, size, onProgress)
                    byDigest.getOrPut(digest) { ArrayList(2) }.add(version)
                } catch (_: IOException) {
                    skipped++
                } catch (_: SecurityException) {
                    skipped++
                }
            }
        }
        return byDigest
    }

    suspend fun find(root: String, onProgress: (DuplicateProgress) -> Unit): DuplicateReport {
        val ctx = currentCoroutineContext()
        val rows = collect(root, onProgress)
        ctx.ensureActive()
        rows.sortWith { a, b ->
            if (a.sizeBytes != b.sizeBytes) b.sizeBytes.compareTo(a.sizeBytes) else {
                val left = if (a.modifiedMs > 0) a.modifiedMs else Long.MAX_VALUE
                val right = if (b.modifiedMs > 0) b.modifiedMs else Long.MAX_VALUE
                if (left != right) left.compareTo(right) else a.path.compareTo(b.path)
            }
        }
        val groups = ArrayList<DuplicateGroup>()
        var duplicateBytes = 0L
        val checks = HashMap<String, CopyCheck>()
        var end = 0
        while (end < rows.size) {
            ctx.ensureActive()
            val start = end
            val size = rows[start].sizeBytes
            do { end++ } while (end < rows.size && rows[end].sizeBytes == size)
            if (end - start == 1) continue
            val byDigest = buckets(rows.subList(start, end), size, onProgress)
            for ((digest, matches) in byDigest) {
                if (matches.size < 2) continue
                val keep = matches.first()
                val copies = ArrayList<FileItem>()
                for (i in 1 until matches.size) {
                    ctx.ensureActive()
                    if (checks.size == maxCopies) {
                        truncated = true
                        break
                    }
                    val copy = matches[i]
                    checks[copy.item.path] = CopyCheck(keep, copy, digest)
                    duplicateBytes = addByteCount(duplicateBytes, size)
                    copies.add(copy.item)
                }
                if (copies.isNotEmpty()) groups.add(DuplicateGroup(keep.item, copies))
                if (truncated && checks.size == maxCopies) break
            }
            if (checks.size == maxCopies) {
                if (end < rows.size) truncated = true
                break
            }
        }
        val result = progress()
        onProgress(result)
        ctx.ensureActive()
        return DuplicateReport(root, groups, duplicateBytes, result, skipped, truncated, checks)
    }
}

/** Самостоятельная проверка перед отправкой в корзину. Группа на экране могла устареть. */
internal class DuplicateVerifier {
    private val first = ByteArray(BLOCK)
    private val second = ByteArray(BLOCK)
    private val sha = MessageDigest.getInstance("SHA-256")

    suspend fun compare(check: CopyCheck, run: OpRun) {
        val ctx = currentCoroutineContext()
        check.validate()
        val keep = check.keep
        val copy = check.copy
        sha.reset()
        keep.vfs.openCandidate(keep.item.path).use { a ->
            copy.vfs.openCandidate(copy.item.path).use { b ->
                var left = keep.item.sizeBytes
                while (left > 0) {
                    ctx.ensureActive()
                    run.checkpoint()
                    val n = minOf(left, BLOCK.toLong()).toInt()
                    a.block(first, n)
                    b.block(second, n)
                    if (n == BLOCK) {
                        if (!first.contentEquals(second)) changed()
                    } else {
                        for (i in 0 until n) if (first[i] != second[i]) changed()
                    }
                    sha.update(first, 0, n)
                    left -= n
                    run.bytes(n.toLong())
                }
                if (a.read() != -1 || b.read() != -1) changed()
            }
        }
        if (sha.digest().toHexString() != check.digest) changed()
        ctx.ensureActive()
        run.checkpoint()
        check.validate()
    }

    private fun changed(): Nothing = throw IOException("Файлы изменились — повторите поиск дубликатов")
}

internal fun CopyCheck.validate() {
    if (keep.key == null || copy.key == null || keep.key == copy.key || keep.item.sizeBytes != copy.item.sizeBytes) {
        throw IOException("Не удалось различить файлы")
    }
    keep.requireRegular()
    copy.requireRegular()
}

package app.glassfm.feature.browser

import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.FileTypes
import app.glassfm.core.model.Paths
import app.glassfm.core.model.objectsLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.attribute.BasicFileAttributes
import java.nio.file.attribute.PosixFileAttributes
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest

/** «Свойства»: сначала то, что известно сразу, потом — посчитанное в фоне. */
internal object Properties {
    fun base(items: List<FileItem>): PropertiesUi {
        val single = items.singleOrNull()
        if (single != null) {
            val inArchive = ArchivePaths.split(single.path)
            return PropertiesUi(
                items = items,
                title = single.name,
                type = FileTypes.describe(single),
                location = inArchive?.let { (archive, inner) -> archive + "/" + inner.substringBeforeLast('/', "") }?.trimEnd('/')
                    ?: Paths.parent(single.path),
                sizeBytes = if (single.isDirectory) null else single.sizeBytes,
                computing = single.isDirectory && inArchive == null,
                modified = single.modifiedMs,
                trash = single.trash,
            )
        }
        val parents = items.mapNotNull { Paths.parent(it.path) }.toSet()
        val folders = items.count { it.isDirectory }
        return PropertiesUi(
            items = items,
            title = objectsLabel(items.size.toLong()),
            type = when (folders) {
                0 -> "Файлы"
                items.size -> "Папки"
                else -> "Файлы и папки"
            },
            location = parents.singleOrNull(),
            sizeBytes = if (folders == 0) items.sumOf { it.sizeBytes } else null,
            files = items.size.toLong() - folders,
            dirs = folders.toLong(),
            computing = folders > 0,
        )
    }

    suspend fun compute(items: List<FileItem>, base: PropertiesUi, env: BrowserEnv, update: (PropertiesUi) -> Unit): PropertiesUi =
        withContext(Dispatchers.IO) {
            var ui = base
            if (items.any { ArchivePaths.split(it.path) != null }) return@withContext ui.copy(computing = false)
            val single = items.singleOrNull()
            if (single != null) {
                ui = attributes(single, ui)
                update(ui)
                if (!single.isDirectory) {
                    ui = ui.copy(media = runCatching { env.details.details(single) }.getOrDefault(emptyList()))
                    update(ui)
                } else {
                    ui = ui.copy(space = env.space(single.path))
                }
            }
            if (items.none { it.isDirectory }) return@withContext ui.copy(computing = false)

            var bytes = 0L
            var files = 0L
            var dirs = 0L
            val breakdown = HashMap<FileCategory, Long>()
            for (item in items) {
                currentCoroutineContext().ensureActive()
                if (!item.isDirectory) {
                    bytes += item.sizeBytes
                    files++
                    breakdown.merge(item.category, item.sizeBytes, Long::plus)
                    continue
                }
                dirs++
                val local = env.resolver.vfsFor(item.path).localFile(item.path)?.takeIf { it.canRead() && !item.isSymlink }
                if (local != null) {
                    val a = env.analyzer.analyze(item.path, topFiles = 0)
                    bytes += a.scannedBytes
                    files += a.fileCount
                    dirs += (a.dirCount - 1).coerceAtLeast(0)
                    a.bytesByCategory.forEach { (c, b) -> breakdown.merge(c, b, Long::plus) }
                } else if (!item.isSymlink) {
                    val (f, d, b) = walk(item.path, env)
                    files += f
                    dirs += d
                    bytes += b
                }
                update(ui.copy(sizeBytes = bytes, files = files, dirs = if (single != null) dirs - 1 else dirs))
            }
            ui.copy(
                sizeBytes = bytes,
                files = files,
                // У одной папки «содержит» считается без неё самой.
                dirs = if (single != null) dirs - 1 else dirs,
                breakdown = breakdown.filterValues { it > 0 },
                computing = false,
            )
        }

    /** Обход через файловую систему пути (Shizuku, сеть): файлов, папок, байт. */
    private suspend fun walk(path: String, env: BrowserEnv): Triple<Long, Long, Long> {
        var files = 0L
        var dirs = 0L
        var bytes = 0L
        val stack = ArrayDeque<String>()
        stack.add(path)
        while (stack.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val dir = stack.removeLast()
            val children = try {
                env.resolver.vfsFor(dir).list(dir)
            } catch (_: IOException) {
                continue
            }
            for (c in children) {
                if (c.isDirectory) {
                    dirs++
                    if (!c.isSymlink) stack.add(c.path)
                } else {
                    files++
                    bytes += c.sizeBytes
                }
            }
        }
        return Triple(files, dirs, bytes)
    }

    private fun attributes(item: FileItem, ui: PropertiesUi): PropertiesUi {
        val file = File(item.path)
        if (!file.exists() && !item.isSymlink) return ui
        val p = file.toPath()
        var out = ui
        runCatching {
            val basic = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            out = out.copy(created = basic.creationTime().toMillis().takeIf { it > 0 }, accessed = basic.lastAccessTime().toMillis().takeIf { it > 0 })
        }
        runCatching {
            val posix = Files.readAttributes(p, PosixFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            val kind = if (posix.isDirectory) "d" else if (posix.isSymbolicLink) "l" else "-"
            out = out.copy(permissions = kind + PosixFilePermissions.toString(posix.permissions()), owner = "${posix.owner().name}:${posix.group().name}")
        }
        if (item.isSymlink) runCatching { out = out.copy(linkTarget = Files.readSymbolicLink(p).toString()) }
        return out
    }

    /** MD5, SHA-1 и SHA-256 за один проход по файлу. */
    suspend fun checksums(item: FileItem, env: BrowserEnv, progress: (Float) -> Unit): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val digests = listOf("MD5", "SHA-1", "SHA-256").map { it to MessageDigest.getInstance(it) }
        val total = item.sizeBytes.coerceAtLeast(1)
        var done = 0L
        var lastReport = 0L
        env.resolver.vfsFor(item.path).openRead(item.path).use { input ->
            val buffer = ByteArray(1 shl 16)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digests.forEach { (_, d) -> d.update(buffer, 0, n) }
                done += n
                if (done - lastReport > total / 100) {
                    lastReport = done
                    progress(done.toFloat() / total)
                }
            }
        }
        digests.map { (name, d) -> name to d.digest().joinToString("") { "%02x".format(it) } }
    }
}

package app.glassfm.feature.browser

import app.glassfm.core.fs.FileVersion
import app.glassfm.core.fs.addByteCount
import app.glassfm.core.fs.isDirectChildOf
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.FileTypes
import app.glassfm.core.model.Paths
import app.glassfm.core.model.objectsLabel
import kotlinx.coroutines.CancellationException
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
                sizeBytes = single.sizeBytes.takeIf { !single.isDirectory && single.sizeKnown && it >= 0 },
                computing = single.isDirectory && inArchive == null,
                modified = single.modifiedMs,
                trash = single.trash,
            )
        }
        val parent = items.firstOrNull()?.let { Paths.parent(it.path) }
        val totals = ItemTotals(items)
        val folders = totals.folders
        return PropertiesUi(
            items = items,
            title = objectsLabel(items.size.toLong()),
            type = when (folders) {
                0 -> "Файлы"
                items.size -> "Папки"
                else -> "Файлы и папки"
            },
            location = parent?.takeIf { p -> items.all { Paths.parent(it.path) == p } },
            sizeBytes = if (folders == 0) totals.bytes else null,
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
                    val media = try {
                        env.details.details(single)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                    ui = ui.copy(media = media)
                    update(ui)
                } else {
                    val space = try {
                        env.space(single.path)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        null
                    }
                    ui = ui.copy(space = space)
                }
            }
            if (items.none { it.isDirectory }) return@withContext ui.copy(computing = false)

            var bytes = 0L
            var complete = true
            var files = 0L
            var dirs = 0L
            val breakdown = HashMap<FileCategory, Long>()
            fun add(size: Long, known: Boolean, category: FileCategory) {
                if (!complete) return
                if (!known || size < 0 || size > Long.MAX_VALUE - bytes) {
                    complete = false
                    return
                }
                bytes += size
                breakdown.merge(category, size, Long::plus)
            }
            fun account(file: FileItem) {
                if (file.isDirectory) {
                    dirs++
                } else {
                    files++
                    add(file.sizeBytes, file.sizeKnown, file.category)
                }
            }
            var lastUpdate = System.nanoTime()
            for (item in items) {
                currentCoroutineContext().ensureActive()
                account(item)
                if (item.isDirectory) {
                    val local = env.resolver.vfsFor(item.path).localFile(item.path)
                    when {
                        item.isSymlink -> complete = false
                        local != null && local.canRead() -> {
                            val analysis = env.analyzer.analyze(item.path, topFiles = 0)
                            files += analysis.fileCount
                            dirs += (analysis.dirCount - 1).coerceAtLeast(0)
                            analysis.bytesByCategory.forEach { (c, b) -> add(b, true, c) }
                        }
                        else -> walk(item.path, env, ::account)
                    }
                }
                val now = System.nanoTime()
                if (now - lastUpdate >= 100_000_000L) {
                    lastUpdate = now
                    update(ui.copy(sizeBytes = bytes.takeIf { complete }, files = files, dirs = if (single != null) dirs - 1 else dirs))
                }
            }
            ui.copy(
                sizeBytes = bytes.takeIf { complete },
                files = files,
                // У одной папки «содержит» считается без неё самой.
                dirs = if (single != null) dirs - 1 else dirs,
                breakdown = if (complete) breakdown.filterValues { it > 0 } else emptyMap(),
                computing = false,
            )
        }

    /** Подсчёт через Shizuku и сеть ограничен прямыми потомками запрошенной папки. */
    private suspend fun walk(path: String, env: BrowserEnv, account: (FileItem) -> Unit) {
        val stack = ArrayDeque<String>()
        val context = currentCoroutineContext()
        stack.add(path)
        while (stack.isNotEmpty()) {
            context.ensureActive()
            val dir = stack.removeLast()
            val seen = HashSet<String>()
            for (child in env.resolver.vfsFor(dir).list(dir)) {
                context.ensureActive()
                if (!child.isDirectChildOf(dir) || !seen.add(child.name)) {
                    throw IOException("Некорректный список файлов — подсчёт остановлен")
                }
                if (child.isSymlink) continue
                account(child)
                if (child.isDirectory) stack.add(child.path)
            }
        }
    }

    private fun attributes(item: FileItem, ui: PropertiesUi): PropertiesUi {
        if (Paths.isRemote(item.path)) return ui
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
        val v = env.resolver.vfsFor(item.path)
        val version = FileVersion(item, v)
        val total = item.sizeBytes.takeIf { item.sizeKnown }
        var done = 0L
        var shown = 0
        version.requireUnchanged()
        v.openRead(item.path).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                if (n == 0) throw IOException("Чтение файла остановилось")
                done = addByteCount(done, n.toLong())
                if (total != null && done > total) throw IOException("Файл больше заявленного размера")
                digests.forEach { (_, d) -> d.update(buffer, 0, n) }
                if (total != null && total > 0) {
                    val percent = (done.toDouble() * 100 / total).toInt().coerceAtMost(99)
                    if (percent > shown) {
                        shown = percent
                        progress(percent / 100f)
                    }
                }
            }
        }
        if (total != null && done != total) throw IOException("Файл прочитан не целиком — повторите подсчёт")
        version.requireUnchanged()
        currentCoroutineContext().ensureActive()
        progress(1f)
        digests.map { (name, d) -> name to d.digest().toHexString() }
    }
}

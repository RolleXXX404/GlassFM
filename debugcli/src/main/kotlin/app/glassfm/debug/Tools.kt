package app.glassfm.debug

import app.glassfm.core.archive.ArchiveFormat
import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.archive.PasswordRequiredException
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.TrashStore
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.isLeftover
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.Names
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.formatBytes
import app.glassfm.core.nativebridge.HybridStorageAnalyzer
import app.glassfm.core.nativebridge.NativeBridge
import app.glassfm.core.nativebridge.NativeLister
import app.glassfm.core.nativebridge.NativeRarBackend
import app.glassfm.feature.editor.TextCodec
import app.glassfm.feature.editor.TextFormat
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.text.SimpleDateFormat
import java.util.Date

/** Инструменты для ручной отладки: то же, что видит приложение, но в терминале. */
object Tools {
    private val time = SimpleDateFormat("yyyy-MM-dd HH:mm")

    private fun existing(path: String): File = File(path).absoluteFile.also {
        if (!it.exists() && !Files.isSymbolicLink(it.toPath())) throw UsageError("Нет такого пути: $path")
    }

    fun ls(report: Report, path: String, @Suppress("UNUSED_PARAMETER") args: Args) {
        val dir = existing(path)
        report.check("ls", "Листинг ${dir.path}") { c ->
            val vfs = LocalVfs(lister = NativeLister())
            val t0 = System.nanoTime()
            val items = runBlocking { vfs.listForDisplay(dir.path, true) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            c.details["engine"] = if (NativeBridge.isLoaded) "Rust" else "java.io"
            c.details["count"] = items.size
            c.details["ms"] = ms
            report.data = items.map { i ->
                linkedMapOf(
                    "name" to i.name, "dir" to i.isDirectory, "size" to i.sizeBytes, "modified" to i.modifiedMs,
                    "hidden" to i.isHidden, "symlink" to i.isSymlink, "children" to i.childCount.takeIf { it >= 0 },
                    "category" to i.category.name.takeIf { !i.isDirectory },
                )
            }
            items.sortedWith(compareBy({ !it.isDirectory }, { it.name.lowercase() })).forEach { i ->
                val kind = when {
                    i.isSymlink -> "ссылка"
                    i.isDirectory -> "папка"
                    else -> i.category.label.lowercase()
                }
                val size = if (i.isDirectory) (if (i.childCount >= 0) "${i.childCount} об." else "") else formatBytes(i.sizeBytes)
                Out.line("  ${time.format(Date(i.modifiedMs))}  ${size.padStart(10)}  ${kind.padEnd(12)} ${i.name}" + if (i.isHidden) Out.dim("  (скрытый)") else "")
            }
            Out.line(Out.dim("  ${items.size} объектов за $ms мс (${c.details["engine"]})"))
        }
    }

    fun search(report: Report, root: String, text: String, args: Args) {
        val dir = existing(root)
        report.check("search", "Поиск «$text» в ${dir.path}") { c ->
            val query = SearchQuery(text, contents = args.has("contents"), includeHidden = args.has("hidden"))
            val limit = args.int("limit", 200)
            val t0 = System.nanoTime()
            val found = runBlocking { HybridStorageAnalyzer().search(dir.path, query, limit) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            c.details["found"] = found.size
            c.details["ms"] = ms
            c.details["engine"] = if (NativeBridge.isLoaded) "Rust" else "Kotlin"
            report.data = found.map { mapOf("path" to it.path, "dir" to it.isDirectory, "size" to it.sizeBytes) }
            found.forEach { Out.line("  " + (if (it.isDirectory) "папка  " else formatBytes(it.sizeBytes).padStart(7)) + "  " + it.path) }
            Out.line(Out.dim("  найдено ${found.size} за $ms мс"))
        }
    }

    fun scan(report: Report, root: String, args: Args) {
        val dir = existing(root)
        report.check("scan", "Анализ места ${dir.path}") { c ->
            val t0 = System.nanoTime()
            val a = runBlocking { HybridStorageAnalyzer().analyze(dir.path, args.int("top", 15)) }
            val ms = (System.nanoTime() - t0) / 1_000_000
            c.details["engine"] = a.engine
            c.details["files"] = a.fileCount
            c.details["dirs"] = a.dirCount
            c.details["ms"] = ms
            report.data = linkedMapOf(
                "bytes_by_category" to a.bytesByCategory.mapKeys { it.key.name },
                "children" to a.children.map { mapOf("name" to it.name, "bytes" to it.bytes, "files" to it.files) },
                "largest" to a.largestFiles.map { mapOf("path" to it.path, "bytes" to it.bytes) },
            )
            Out.line("  ${a.fileCount} файлов, ${a.dirCount} папок, ${formatBytes(a.scannedBytes)} — ${a.engine}, $ms мс")
            FileCategory.entries.forEach { cat -> a.bytesByCategory[cat]?.takeIf { it > 0 }?.let { Out.line("  ${cat.label.padEnd(14)} ${formatBytes(it)}") } }
            Out.line("  Крупнее всего:")
            a.largestFiles.forEach { Out.line("    ${formatBytes(it.bytes).padStart(9)}  ${it.path}") }
        }
    }

    fun archive(report: Report, path: String, rest: List<String>, args: Args) {
        val file = existing(path)
        val action = rest.firstOrNull() ?: "list"
        val format = ArchiveFormat.detect(file.name) ?: throw UsageError("Не архив (по расширению): ${file.name}")
        val work = Files.createTempDirectory("glassfm-archive").toFile()
        try {
            val vfs = LocalVfs()
            val ops = ArchiveOperations(VfsResolver { vfs }, File(work, "cache"), if (NativeBridge.isLoaded) NativeRarBackend() else null)
            args.str("password")?.let { ops.rememberPassword(file.path, it) }
            report.check("archive.$action", "${format.label}: $action ${file.name}") { c ->
                c.details["format"] = format.label
                val entries = try {
                    ops.entries(file.path)
                } catch (e: PasswordRequiredException) {
                    c.warn("AR-003", if (e.wrong) "Пароль не подошёл" else "Архив защищён паролем — укажите --password", hint = "glassfm-debug archive ${file.name} $action --password …")
                    return@check
                }
                c.details["entries"] = entries.size
                c.details["encrypted"] = entries.count { it.encrypted }
                when (action) {
                    "list" -> {
                        report.data = entries.map { mapOf("path" to it.path, "dir" to it.isDirectory, "size" to it.size, "encrypted" to it.encrypted) }
                        entries.forEach { e -> Out.line("  " + (if (e.isDirectory) "папка    " else formatBytes(e.size).padStart(9)) + (if (e.encrypted) " 🔒 " else "    ") + e.path) }
                    }
                    "test", "extract" -> {
                        val dest = if (action == "extract") File(rest.getOrNull(1) ?: throw UsageError("Куда распаковать?")).absoluteFile.apply { mkdirs() } else File(work, "test")
                        dest.mkdirs()
                        val s = runBlocking { ops.extract(file.path, dest.path, null, "", SilentControl(Answer(Choice.KEEP_BOTH))) }
                        s.errors.forEach { c.error("AR-001", it) }
                        val files = dest.walkTopDown().filter { it.isFile }.toList()
                        val expected = entries.filter { !it.isDirectory }
                        if (files.size < expected.size) c.error("AR-001", "Распаковано ${files.size} файлов из ${expected.size}")
                        val sizes = expected.associate { it.path to it.size }
                        files.forEach { f ->
                            val relPath = f.relativeTo(dest).path
                            val want = sizes[relPath]
                            if (want != null && want != f.length()) c.error("AR-001", "«$relPath»: размер ${f.length()}, в архиве $want")
                            if (!f.canonicalPath.startsWith(dest.canonicalPath + File.separator)) c.error("AR-004", "Вне папки: ${f.path}")
                        }
                        Out.line("  распаковано файлов: ${files.size}, ${formatBytes(files.sumOf { it.length() })}" + if (action == "extract") " → ${dest.path}" else "")
                    }
                    else -> throw UsageError("archive: list, test или extract <куда>")
                }
            }
        } catch (e: UsageError) {
            throw e
        } finally {
            work.deleteRecursively()
        }
    }

    /** Остатки прерванных операций: что это, опасно ли, и уборка по --clean. */
    fun leftovers(report: Report, root: String, args: Args) {
        val dir = existing(root)
        report.check("leftovers", "Остатки операций в ${dir.path}") { c ->
            val clean = args.has("clean")
            val found = ArrayList<File>()
            val base = dir.toPath()
            Files.walkFileTree(base, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (path == base || !isLeftover(path.fileName.toString())) return FileVisitResult.CONTINUE
                    found += path.toFile()
                    return FileVisitResult.SKIP_SUBTREE
                }

                override fun visitFile(path: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (isLeftover(path.fileName.toString())) found += path.toFile()
                    return FileVisitResult.CONTINUE
                }
            })
            c.details["found"] = found.size
            val pattern = Regex("""^\.(?:(.+)\.)?glassfm-(old|part)--?\d+$""", RegexOption.DOT_MATCHES_ALL)
            for (f in found) {
                val match = pattern.matchEntire(f.name)
                val original = match?.groups?.get(1)?.value?.takeIf(Names::isSafeEntryName)?.let { File(f.parentFile, it) }
                val path = f.toPath()
                when (match?.groupValues?.get(2)) {
                    "part" -> {
                        c.warn("LO-001", "Недописанное: ${f.path}" + if (original != null) " (для «${original.name}»)" else "")
                        if (clean && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.deleteIfExists(path)) {
                            Out.line("    удалено")
                        }
                    }
                    "old" -> {
                        // У короткого резерва исходное имя знает только журнал приложения.
                        // Наличие другого объекта по старому пути тоже не доказывает, что резерв лишний.
                        if (original == null) {
                            c.warn("LO-002", "Исходное имя неизвестно, резерв сохранён: ${f.path}")
                        } else if (Files.notExists(original.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                            c.error("LO-002", "Единственная копия «${original.name}»: ${f.path}")
                            if (clean && !Files.isSymbolicLink(path)) {
                                Files.move(path, original.toPath())
                                Out.line("    возвращено на место: ${original.path}")
                            }
                        } else {
                            c.warn("LO-002", "Не удалось подтвердить, что имя «${original.name}» свободно. Резерв сохранён: ${f.path}")
                        }
                    }
                    else -> c.warn("LO-003", "Проверьте служебное имя вручную: ${f.path}")
                }
            }
        }
    }

    /** Корзина тома: записи, сироты, восстановимость. */
    fun trash(report: Report, root: String, args: Args) {
        val volume = existing(root)
        report.check("trash", "Корзина ${volume.path}/${TrashStore.DIR}") { c ->
            val dir = File(volume, TrashStore.DIR)
            if (!dir.isDirectory) {
                Out.line("  корзины здесь нет (${dir.path})")
                c.details["exists"] = false
                return@check
            }
            val vfs = LocalVfs(trashRootFor = { volume.path })
            val store = TrashStore(VfsResolver { vfs }, roots = { listOf(volume.path) })
            val files = File(dir, "files").listFiles().orEmpty()
            val infos = File(dir, "info").listFiles().orEmpty().filter { it.name.endsWith(".trashinfo") }
            val infoNames = infos.map { it.name.removeSuffix(".trashinfo") }.toSet()
            val fileNames = files.map { it.name }.toSet()
            c.details["objects"] = files.size
            c.details["bytes"] = files.sumOf { f -> if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
            for (f in files) {
                if (f.name !in infoNames) {
                    c.error("TR-001", "Нет записи для «${f.name}»", location = f.path)
                    continue
                }
                val info = store.infoFor(f.path)
                when {
                    info == null -> c.error("TR-001", "Запись «${f.name}.trashinfo» не читается", location = f.path)
                    !store.isRestorable(f.path, info.originalPath) -> c.error("TR-003", "«${f.name}» → ${info.originalPath}", location = f.path)
                    else -> Out.line("  ${time.format(Date(info.deletedMs))}  ${f.name}  ← ${info.originalPath}")
                }
            }
            for (name in infoNames - fileNames) {
                c.warn("TR-002", "Запись без объекта: $name.trashinfo")
                if (args.has("clean") && File(dir, "info/$name.trashinfo").delete()) Out.line("    удалена")
            }
            if (!File(dir, ".nomedia").exists()) c.warn("TR-004", "Нет ${dir.path}/.nomedia")
        }
    }

    /** Как редактор прочитает и сохранит файл: кодировка, BOM, переводы строк, точность. */
    fun text(report: Report, path: String) {
        val file = existing(path)
        report.check("text", "Текст ${file.name}") { c ->
            val bytes = file.readBytes()
            c.details["bytes"] = bytes.size
            if (!TextCodec.looksLikeText(bytes.copyOf(minOf(bytes.size, 8192)))) {
                c.warn("TXT-002", "Нулевые байты в начале файла — редактор откажется открывать")
                return@check
            }
            val (text, format) = try {
                TextCodec.decode(bytes)
            } catch (e: java.io.IOException) {
                c.warn("TXT-004", e.message ?: "Не удалось определить кодировку")
                return@check
            }
            c.details["charset"] = format.charset
            c.details["bom"] = format.bom
            c.details["line_ending"] = when (format.lineEnding) {
                "\r\n" -> "CRLF"
                "\r" -> "CR"
                TextFormat.MIXED -> "MIXED"
                else -> "LF"
            }
            var lines = 1
            text.forEachIndexed { index, ch ->
                if (ch == '\r' || ch == '\n' && text.getOrNull(index - 1) != '\r') lines++
            }
            c.details["lines"] = lines
            val back = try {
                TextCodec.encode(text, format)
            } catch (e: java.io.IOException) {
                c.error("TXT-001", e.message ?: "Прочитанный текст невозможно записать без потерь")
                return@check
            }
            if (!back.contentEquals(bytes)) {
                val at = bytes.indices.firstOrNull { it >= back.size || bytes[it] != back[it] } ?: back.size
                val code = if (format.lineEnding == TextFormat.MIXED) "TXT-003" else "TXT-001"
                c.error(code, "Сохранение без правок изменит файл: первое отличие на байте $at (${bytes.size} → ${back.size} байт)")
            }
            Out.line("  ${format.charset}${if (format.bom) " + BOM" else ""}, ${c.details["line_ending"]}, строк: ${c.details["lines"]}")
        }
    }
}

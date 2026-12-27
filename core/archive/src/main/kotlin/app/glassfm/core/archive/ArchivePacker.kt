package app.glassfm.core.archive

import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.FileVersion
import app.glassfm.core.fs.OpRun
import app.glassfm.core.fs.OpSummary
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.addByteCount
import app.glassfm.core.fs.isDirectChildOf
import app.glassfm.core.fs.partName
import app.glassfm.core.fs.swapIn
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

/** Состояние одного сжатия. Пока источник и запись не проверены, старый архив остаётся на месте. */
internal class ArchivePacker(
    private val resolver: VfsResolver,
    private val cacheDir: File,
    private val run: OpRun,
    private val job: Job,
) {
    private class Planned(val item: FileItem, val name: String, val vfs: Vfs, val version: FileVersion?)
    private val plan = ArrayList<Planned>()
    private val buffer by lazy(LazyThreadSafetyMode.NONE) { ByteArray(64 * 1024) }
    private var bytes = 0L

    suspend fun pack(
        sources: List<String>, target: String, format: ArchiveFormat, level: CompressionLevel, password: String?,
    ): OpSummary {
        if (!format.writable) throw IOException("Формат ${format.label} не поддерживает создание архивов")
        val roots = HashSet<String>()
        for (path in sources.distinct()) {
            job.ensureActive()
            val item = resolver.vfsFor(path).stat(path)
            if (item == null || item.path != path || item.name != Paths.name(path)) {
                run.error("Не найдено: ${Paths.name(path)}")
                continue
            }
            // При выборе из результатов поиска одно имя может встретиться в нескольких папках.
            val name = Names.unique(item.name, item.isDirectory, roots::contains)
            roots += name
            collect(item, name)
        }
        run.start(plan.size.toLong(), bytes, sizeKnown = plan.all { it.item.isDirectory || it.item.sizeKnown })
        if (plan.isEmpty()) {
            if (run.errors.isEmpty()) run.error("Нет объектов для сжатия")
            return run.summary()
        }
        val dest = resolver.vfsFor(target)
        var finalTarget = target
        var replacing: FileVersion? = null
        dest.stat(target)?.let { existing ->
            if (run.errors.isNotEmpty()) {
                run.error("Часть исходных файлов недоступна — прежний архив сохранён")
                return run.summary()
            }
            val source = FileItem(target, Paths.name(target), false, 0, System.currentTimeMillis(), sizeKnown = false)
            val version = FileVersion(existing, dest)
            when (run.resolve(Prompt.Conflict(source, existing, allowTypeChange = false))) {
                Choice.SKIP -> {
                    run.skipped++
                    return run.summary()
                }
                Choice.KEEP_BOTH -> {
                    val parent = Paths.parent(target) ?: throw IOException("Не удалось определить папку архива")
                    finalTarget = Paths.join(parent, Names.unique(Paths.name(target), false) { dest.stat(Paths.join(parent, it)) != null })
                }
                Choice.REPLACE -> replacing = version
                else -> throw IOException("Замена не подтверждена")
            }
        }
        val stage = partName(finalTarget)
        if (dest.stat(stage) != null) throw IOException("Временное имя занято — повторите сжатие")
        var writing = false
        var published = false
        try {
            val length = if (format == ArchiveFormat.SEVEN_Z) {
                val direct = dest.localFile(stage)
                if (direct != null) {
                    dest.createFile(stage)
                    writing = true
                    writeEntries(ArchiveWriter.open(format, level, null, null, direct))
                    direct.length()
                } else {
                    // 7z требует произвольного доступа. Сервер получает уже готовый файл с длиной.
                    scratch { file ->
                        writeEntries(ArchiveWriter.open(format, level, null, null, file))
                        val size = file.length()
                        file.inputStream().use { input ->
                            dest.openWrite(stage, size).use {
                                writing = true
                                pump(input, it, size, report = false)
                            }
                        }
                    }
                }
            } else {
                dest.openWrite(stage).use { raw ->
                    writing = true
                    val counted = CountedOutput(raw)
                    val key = password?.takeIf { format.supportsPassword && it.isNotEmpty() }
                    writeEntries(ArchiveWriter.open(format, level, key, counted, null))
                    counted.bytes
                }
            }
            job.ensureActive()
            val stored = dest.stat(stage)
            if (stored?.isDirectory == true || stored?.isSymlink == true) throw IOException("Временный файл архива изменился")
            if (stored != null && stored.sizeKnown) {
                if (stored.sizeBytes != length) throw IOException("Архив записан не целиком — проверьте носитель")
            } else {
                dest.openRead(stage).use { pump(it, null, length, report = false) }
            }
            run.checkpoint()
            replacing?.requireUnchanged()
            job.ensureActive()
            if (replacing != null) dest.swapIn(stage, finalTarget, resolver.journal) else dest.rename(stage, finalTarget)
            published = true
        } finally {
            if (writing && !published) runCatching { dest.delete(stage) }
        }
        if (replacing == null) run.created += finalTarget
        return run.summary()
    }

    private fun collect(item: FileItem, name: String) {
        job.ensureActive()
        if (!Names.isSafeEntryName(item.name) || '\\' in item.name) {
            run.error("«${item.name}» — недопустимое имя, пропущено")
            return
        }
        if (item.isSymlink) {
            run.skipped++
            run.error("«${item.name}» — ссылка, пропущена при сжатии")
            return
        }
        val v = resolver.vfsFor(item.path)
        if (!item.isDirectory) {
            plan += Planned(item, name, v, FileVersion(item, v))
            if (item.sizeKnown) bytes = addByteCount(bytes, item.sizeBytes)
            return
        }
        plan += Planned(item, name, v, null)
        run.preparing(plan.size.toLong(), item.name)
        val seen = HashSet<String>()
        for (child in v.list(item.path)) {
            if (!child.isDirectChildOf(item.path) || !seen.add(child.name)) {
                run.error("«${child.name}» — недопустимое или повторное имя, пропущено")
                continue
            }
            collect(child, "$name/${child.name}")
        }
    }

    private suspend fun writeEntries(archive: ArchiveSink) = archive.use { sink ->
        for (entry in plan) {
            job.ensureActive()
            run.checkpoint()
            val item = entry.item
            run.current(item.name)
            if (item.isDirectory) {
                sink.directory(entry.name, item.modifiedMs)
            } else {
                val version = checkNotNull(entry.version)
                version.requireUnchanged()
                entry.vfs.openRead(item.path).use { input ->
                    if (item.sizeKnown) {
                        sink.file(entry.name, item.sizeBytes, item.modifiedMs, input) { i, o ->
                            pump(i, o, item.sizeBytes, report = true)
                        }
                    } else {
                        // Длина в заголовке TAR обязательна. Считаем поток на диске без загрузки в память.
                        scratch { file ->
                            val size = file.outputStream().use { pump(input, it, null, report = true) }
                            file.inputStream().use { staged ->
                                sink.file(entry.name, size, item.modifiedMs, staged) { i, o ->
                                    pump(i, o, size, report = false)
                                }
                            }
                        }
                    }
                }
                version.requireUnchanged()
            }
            run.item()
        }
    }

    private fun pump(input: InputStream, output: OutputStream?, expected: Long?, report: Boolean): Long {
        val block = buffer
        var count = 0L
        while (true) {
            job.ensureActive()
            run.checkpointBlocking(job)
            val n = input.read(block)
            if (n < 0) break
            if (n == 0) throw IOException("Чтение остановилось — проверьте источник архива")
            count = addByteCount(count, n.toLong())
            if (expected != null && count > expected) throw IOException("Данные длиннее заявленного размера")
            output?.write(block, 0, n)
            if (report) run.bytes(n.toLong())
        }
        if (expected != null && count != expected) throw IOException("Данные прочитаны не целиком — повторите сжатие")
        return count
    }

    private inline fun <T> scratch(block: (File) -> T): T {
        if (Files.isSymbolicLink(cacheDir.toPath()) || (!cacheDir.mkdirs() && !cacheDir.isDirectory)) {
            throw IOException("Не удалось подготовить папку кэша")
        }
        val file = File.createTempFile("pack-", ".part", cacheDir)
        try {
            return block(file)
        } finally {
            if (!Files.isSymbolicLink(cacheDir.toPath())) file.delete()
        }
    }

    /** Владелец потока Vfs закрывает его один раз, даже если создание архиватора выбросит исключение. */
    private class CountedOutput(private val raw: OutputStream) : OutputStream() {
        var bytes = 0L
            private set

        override fun write(b: Int) {
            raw.write(b)
            bytes = addByteCount(bytes, 1)
        }

        override fun write(b: ByteArray, off: Int, len: Int) {
            raw.write(b, off, len)
            bytes = addByteCount(bytes, len.toLong())
        }

        override fun flush() = raw.flush()
    }
}

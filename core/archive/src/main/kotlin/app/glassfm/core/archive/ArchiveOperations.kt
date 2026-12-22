package app.glassfm.core.archive

import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.FileVersion
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpRun
import app.glassfm.core.fs.OpSummary
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.NoSpaceException
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.addByteCount
import app.glassfm.core.fs.isDirectChildOf
import app.glassfm.core.fs.partName
import app.glassfm.core.fs.swapIn
import app.glassfm.core.model.ArchivePaths
import app.glassfm.core.model.FileItem
import app.glassfm.core.model.Names
import app.glassfm.core.model.Paths
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Архивы как часть файлового движка: просмотр как папки (как «Сжатые папки» Проводника),
 * распаковка с вопросами о конфликтах, сжатие с прогрессом. Архив, недоступный java.io
 * (Android/data, сеть), сначала копируется во временную папку.
 */
class ArchiveOperations(
    private val resolver: VfsResolver,
    private val cacheDir: File,
    /** RAR — в Rust-ядре; без него RAR-архивы не открываются (тесты, стенд). */
    private val rar: RarBackend? = null,
) {
    private fun vfs(path: String) = resolver.vfsFor(path)

    /** Пароли, введённые в этом запуске: повторно не спрашиваем. */
    private val passwords = HashMap<String, String>()

    private val index = object : LinkedHashMap<String, List<ArchiveEntry>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<ArchiveEntry>>) = size > 3
    }

    fun rememberPassword(archivePath: String, password: String) {
        synchronized(passwords) { passwords[archivePath] = password }
    }

    private fun password(archivePath: String) = synchronized(passwords) { passwords[archivePath] }

    fun isArchive(name: String) = ArchiveFormat.detect(name) != null

    private fun format(path: String) = ArchiveFormat.detect(Paths.name(path)) ?: throw IOException("Неизвестный формат архива")

    /** Файл архива для java.io: сам, если доступен, иначе копия во временной папке. */
    private fun local(archivePath: String): File {
        val v = vfs(archivePath)
        v.localFile(archivePath)?.takeIf { it.canRead() }?.let { return it }
        val item = v.stat(archivePath) ?: throw IOException("Архив не найден")
        val copy = cacheFile("archives/${key(archivePath, item)}/${Paths.name(archivePath)}")
        if (item.sizeKnown && copy.isFile && copy.length() == item.sizeBytes) return copy.also { it.setLastModified(System.currentTimeMillis()) }
        copy.parentFile?.mkdirs()
        // Сначала во временный файл: прерванная копия не выдаёт себя за целую, а две операции
        // над одним архивом не пишут в один файл одновременно.
        val temp = File(copy.parentFile, ".${copy.name}.${System.nanoTime()}.part")
        try {
            val read = v.openRead(archivePath).use { input -> temp.outputStream().use { input.copyTo(it, 1 shl 16) } }
            if (item.sizeKnown && read != item.sizeBytes) throw IOException("Архив получен не целиком — повторите загрузку")
            if (!temp.renameTo(copy) && !(copy.isFile && copy.length() == read)) throw IOException("Не удалось подготовить архив")
        } finally {
            temp.delete()
        }
        return copy
    }

    private fun cacheFile(relative: String): File {
        var path = cacheDir
        for (name in relative.split('/')) {
            if (!Names.isSafeEntryName(name)) throw IOException("Недопустимый путь записи в архиве")
            path = File(path, name)
            if (Files.isSymbolicLink(path.toPath())) throw IOException("Ссылка в кэше архива — очистите кэш и повторите")
        }
        return path
    }

    private fun key(path: String, item: FileItem?): String {
        val digest = MessageDigest.getInstance("SHA-1").digest("$path|${item?.sizeBytes}|${item?.modifiedMs}".toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    /** Все записи архива (с кэшем на три последних). Нужен пароль — [PasswordRequiredException]. */
    fun entries(archivePath: String): List<ArchiveEntry> {
        val item = vfs(archivePath).stat(archivePath)
        val k = archivePath + "|" + key(archivePath, item)
        synchronized(index) { index[k] }?.let { return it }
        val list = ArchiveReader.open(local(archivePath), format(archivePath), password(archivePath), rar).use { it.entries }
        synchronized(index) { index[k] = list }
        return list
    }

    /** Содержимое папки [inner] внутри архива — для панели. */
    suspend fun list(archivePath: String, inner: String): List<FileItem> = withContext(Dispatchers.IO) {
        val prefix = if (inner.isEmpty()) "" else "$inner/"
        entries(archivePath)
            .filter { it.path.startsWith(prefix) && it.path.length > prefix.length && '/' !in it.path.substring(prefix.length) }
            .map { e ->
                FileItem(
                    path = ArchivePaths.of(archivePath, e.path),
                    name = e.name,
                    isDirectory = e.isDirectory,
                    sizeBytes = e.size,
                    sizeKnown = e.sizeKnown,
                    modifiedMs = e.modifiedMs,
                    isHidden = e.name.startsWith('.'),
                )
            }
    }

    /**
     * «Распаковать сюда»: если в архиве одна общая папка — прямо в [destDir], иначе — в новую
     * папку с именем архива (как Ark в Dolphin). Так файлы не рассыпаются по Загрузкам.
     */
    suspend fun extractHere(archivePath: String, destDir: String, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val all = withPassword(archivePath, run) { entries(archivePath) }
        val single = all.map { it.path.substringBefore('/') }.toSet().size == 1
        val target = if (single) {
            destDir
        } else {
            val v = vfs(destDir)
            val base = Names.split(Paths.name(archivePath), isDirectory = false).first
            val name = Names.unique(base, isDirectory = true) { v.stat(Paths.join(destDir, it)) != null }
            Paths.join(destDir, name).also {
                v.mkdir(it)
                run.created += it
            }
        }
        extractInto(archivePath, target, null, "", run, fresh = if (single) HashSet() else hashSetOf(target))
        run.summary()
    }

    /**
     * Распаковка выбранного ([selection] — пути внутри архива; null — всё) в [destDir].
     * Выбранное лежит в одной папке архива [base] — её путь отрезается.
     */
    suspend fun extract(archivePath: String, destDir: String, selection: List<String>?, base: String, ctl: OpControl): OpSummary =
        withContext(Dispatchers.IO) {
            val run = OpRun(ctl)
            extractInto(archivePath, destDir, selection, base, run, HashSet())
            run.summary()
        }

    private suspend fun extractInto(archivePath: String, destDir: String, selection: List<String>?, base: String, run: OpRun, fresh: HashSet<String>) {
        val prefix = if (base.isEmpty()) "" else "$base/"
        fun selected(e: ArchiveEntry) = selection == null || selection.any { s -> e.path == s || e.path.startsWith("$s/") }
        val all = withPassword(archivePath, run) { entries(archivePath) }
        val wanted = all.filter { selected(it) && it.path.startsWith(prefix) }
        val total = wanted.fold(0L) { bytes, entry -> addByteCount(bytes, entry.size) }
        run.start(wanted.size.toLong(), total)
        val dest = vfs(destDir)
        // Размеры записей известны заранее — «архивная бомба» или большой архив не начнёт
        // распаковываться на почти полный носитель.
        dest.freeSpace(destDir)?.let { free -> if (total > free) throw NoSpaceException(total, free) }
        val file = local(archivePath)
        val format = format(archivePath)
        val wantedPaths = wanted.map { it.path }.toHashSet()
        // Проход по архиву блокирующий (так читаются tar.gz и 7z): отмену проверяем по задаче операции,
        // а вопрос о конфликте ждём в runBlocking — дочернем этой задаче, чтобы отмена его прерывала.
        val job = currentCoroutineContext().job
        withPassword(archivePath, run) {
            ArchiveReader.open(file, format, password(archivePath), rar).use { session ->
                session.forEach({ it.path in wantedPaths }) { entry, data ->
                    job.ensureActive()
                    run.checkpointBlocking(job)
                    val relative = entry.path.removePrefix(prefix)
                    if (EntryNames.normalize(relative) != relative) throw IOException("Недопустимый путь записи в архиве")
                    val dirs = if (entry.isDirectory) relative else relative.substringBeforeLast('/', "")
                    run.current(entry.name)
                    checkDirs(dest, destDir, dirs) { noteCreated(it, fresh, run) }
                    if (entry.isDirectory) {
                        run.item()
                    } else {
                        writeEntry(entry, data, dest, Paths.join(destDir, relative), fresh, run, job) {
                            checkDirs(dest, destDir, dirs)
                        }
                    }
                }
            }
        }
    }

    /** Идём от выбранной папки. Наличие последнего каталога не исключает ссылку выше него. */
    private fun checkDirs(v: Vfs, root: String, dirs: String, created: ((String) -> Unit)? = null) {
        if (dirs.isEmpty()) return
        var path = root
        for (name in dirs.split('/')) {
            path = Paths.join(path, name)
            val item = v.stat(path)
            when {
                item == null && created != null -> {
                    v.mkdir(path)
                    created(path)
                }
                item == null -> throw IOException("Папка «$name» исчезла — повторите распаковку")
                item.isSymlink || !item.isDirectory ->
                    throw IOException("«$name» — ссылка или файл. Выберите другую папку для распаковки")
            }
        }
    }

    /** В итог для отмены — только корни созданного: удаление корня убирает и всё внутри. */
    private fun noteCreated(path: String, fresh: HashSet<String>, run: OpRun) {
        if (Paths.parent(path) !in fresh) run.created += path
        fresh += path
    }

    private fun writeEntry(
        entry: ArchiveEntry, data: EntryData, v: Vfs, targetPath: String,
        fresh: HashSet<String>, run: OpRun, job: Job, checkParents: () -> Unit,
    ) {
        var target = targetPath
        var replacing: FileVersion? = null
        val existing = v.stat(target)
        if (existing != null) {
            val source = FileItem(entry.path, entry.name, false, entry.size, entry.modifiedMs, sizeKnown = entry.sizeKnown)
            val version = FileVersion(existing, v)
            when (runBlocking(job) { run.resolve(Prompt.Conflict(source, existing, allowTypeChange = false)) }) {
                Choice.SKIP -> {
                    run.skipped++
                    run.advance(1, entry.size)
                    return
                }
                Choice.KEEP_BOTH -> {
                    val parent = Paths.parent(target)!!
                    target = Paths.join(parent, Names.unique(entry.name, false) { v.stat(Paths.join(parent, it)) != null })
                }
                Choice.REPLACE -> replacing = version
                else -> throw IOException("Замена не подтверждена")
            }
            // За время вопроса о замене каталог мог стать ссылкой.
            checkParents()
        }
        // Всё пишется под скрытым именем и получает своё только целиком: оборванная распаковка
        // (сбой, отмена, убитый процесс) не оставляет обрезанный файл под настоящим именем,
        // а заменяемый файл не трогается, пока новый не готов.
        val writeTo = partName(target)
        var ok = false
        try {
            val length = v.openWrite(writeTo, if (entry.sizeKnown) entry.size else -1).use { out ->
                data.copyChecked(entry, out) { n ->
                    job.ensureActive()
                    run.checkpointBlocking(job)
                    run.bytes(n.toLong())
                }
            }
            job.ensureActive()
            checkParents()
            val written = v.stat(writeTo)
            if (written != null && written.sizeKnown && written.sizeBytes != length) {
                throw IOException("«${entry.name}»: файл записан не целиком — проверьте носитель")
            }
            if (entry.modifiedMs > 0) v.setModified(writeTo, entry.modifiedMs)
            replacing?.requireUnchanged()
            job.ensureActive()
            if (replacing != null) v.swapIn(writeTo, target) else v.rename(writeTo, target)
            ok = true
        } finally {
            if (!ok) runCatching {
                checkParents()
                v.delete(writeTo)
            }
        }
        if (replacing == null) noteCreated(target, fresh, run)
        run.item()
    }

    private fun pump(input: InputStream, output: OutputStream, run: OpRun, job: Job) {
        val buffer = ByteArray(1 shl 16)
        while (true) {
            job.ensureActive()
            run.checkpointBlocking(job)
            val n = input.read(buffer)
            if (n < 0) break
            output.write(buffer, 0, n)
            run.bytes(n.toLong())
        }
    }

    /** Выполняет [block], спрашивая пароль, пока архив его требует; отказ — отмена операции. */
    private suspend fun <T> withPassword(archivePath: String, run: OpRun, block: () -> T): T {
        while (true) {
            try {
                return block()
            } catch (e: PasswordRequiredException) {
                val wrong = e.wrong || password(archivePath) != null
                val p = run.password(Paths.name(archivePath), wrong) ?: throw CancellationException("Пароль не введён")
                rememberPassword(archivePath, p)
                synchronized(index) { index.keys.removeAll { it.startsWith("$archivePath|") } }
            }
        }
    }

    /** Одна запись во временную папку — чтобы открыть её в другом приложении. */
    suspend fun extractForOpen(archivePath: String, inner: String): File = withContext(Dispatchers.IO) {
        val item = vfs(archivePath).stat(archivePath)
        val expected = entries(archivePath).firstOrNull { !it.isDirectory && it.path == inner }
            ?: throw IOException("Запись не найдена в архиве")
        val out = cacheFile("open/${key(archivePath, item)}/$inner")
        // Готовая копия — только целиком: недописанная от прерванного открытия не годится.
        if (expected.sizeKnown && out.isFile && out.length() == expected.size) {
            return@withContext out.also { it.setLastModified(System.currentTimeMillis()) }
        }
        out.parentFile?.mkdirs()
        val temp = File(out.parentFile, ".${out.name}.${System.nanoTime()}.part")
        try {
            var found = false
            val job = currentCoroutineContext().job
            ArchiveReader.open(local(archivePath), format(archivePath), password(archivePath), rar).use { s ->
                s.forEach({ !it.isDirectory && it.path == inner }) { entry, data ->
                    found = true
                    temp.outputStream().use { data.copyChecked(entry, it) { job.ensureActive() } }
                }
            }
            job.ensureActive()
            if (!found) throw IOException("Запись не найдена в архиве")
            if (!temp.renameTo(out)) throw IOException("Не удалось подготовить файл")
        } finally {
            temp.delete()
        }
        out
    }

    /** Сжатие [sources] в архив [target] выбранного формата. */
    suspend fun compress(
        sources: List<String>,
        target: String,
        format: ArchiveFormat,
        level: CompressionLevel,
        password: String?,
        ctl: OpControl,
    ): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val job = currentCoroutineContext().job
        val items = sources.mapNotNull { p -> vfs(p).stat(p).also { if (it == null) run.error("Не найдено: ${Paths.name(p)}") } }
        var count = 0L
        var bytes = 0L
        val plan = ArrayList<Pair<FileItem, String>>()
        for (item in items) collect(item, item.name, plan, run) { c, b ->
            count += c
            bytes = addByteCount(bytes, b)
        }
        run.start(count, bytes)

        val dest = vfs(target)
        var finalTarget = target
        var replacing: FileVersion? = null
        dest.stat(target)?.let { existing ->
            val source = FileItem(target, Paths.name(target), false, 0, System.currentTimeMillis(), sizeKnown = false)
            val version = FileVersion(existing, dest)
            when (run.resolve(Prompt.Conflict(source, existing, allowTypeChange = false))) {
                Choice.SKIP -> {
                    run.skipped++
                    return@withContext run.summary()
                }
                Choice.KEEP_BOTH -> {
                    val parent = Paths.parent(target)!!
                    finalTarget = Paths.join(parent, Names.unique(Paths.name(target), false) { dest.stat(Paths.join(parent, it)) != null })
                }
                Choice.REPLACE -> replacing = version
                else -> throw IOException("Замена не подтверждена")
            }
        }
        // Архив пишется под скрытым именем и появляется только готовым — недописанный не похож на целый.
        val writeTo = partName(finalTarget)
        // 7z пишется только в файл с произвольным доступом: локально — сразу, иначе через временный.
        val direct = dest.localFile(writeTo)
        val temp = if (format == ArchiveFormat.SEVEN_Z && direct == null) File(cacheDir, "pack-${System.nanoTime()}.7z") else null
        var ok = false
        try {
            val sinkFile = if (format == ArchiveFormat.SEVEN_Z) temp ?: direct else null
            val out = if (format == ArchiveFormat.SEVEN_Z) null else dest.openWrite(writeTo)
            ArchiveWriter.open(format, level, password?.takeIf { format.supportsPassword }, out, sinkFile).use { sink ->
                for ((item, rel) in plan) {
                    currentCoroutineContext().ensureActive()
                    run.checkpoint()
                    run.current(item.name)
                    if (item.isDirectory) {
                        sink.directory(rel, item.modifiedMs)
                    } else {
                        vfs(item.path).openRead(item.path).use { input ->
                            sink.file(rel, item.sizeBytes, item.modifiedMs, input) { i, o -> pump(i, o, run, job) }
                        }
                    }
                    run.item()
                }
            }
            if (temp != null) {
                temp.inputStream().use { i -> dest.openWrite(writeTo).use { o -> i.copyTo(o, 1 shl 16) } }
            }
            replacing?.requireUnchanged()
            job.ensureActive()
            if (replacing != null) dest.swapIn(writeTo, finalTarget) else dest.rename(writeTo, finalTarget)
            ok = true
        } finally {
            temp?.delete()
            if (!ok) runCatching { dest.delete(writeTo) }
        }
        if (replacing == null) run.created += finalTarget
        run.summary()
    }

    private suspend fun collect(item: FileItem, rel: String, plan: MutableList<Pair<FileItem, String>>, run: OpRun, add: (Long, Long) -> Unit) {
        currentCoroutineContext().ensureActive()
        if (item.isSymlink && item.isDirectory) return
        plan += item to rel
        add(1, if (item.isDirectory) 0 else item.sizeBytes)
        if (item.isDirectory) {
            run.preparing(plan.size.toLong(), item.name)
            for (child in vfs(item.path).list(item.path)) {
                // «../x» из чужого листинга превратилось бы в запись, выходящую за папку при распаковке.
                if (!child.isDirectChildOf(item.path)) {
                    run.error("«${child.name}» — недопустимое имя, пропущено")
                    continue
                }
                collect(child, "$rel/${child.name}", plan, run, add)
            }
        }
    }
}

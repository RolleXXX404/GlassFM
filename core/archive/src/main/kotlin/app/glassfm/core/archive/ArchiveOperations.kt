package app.glassfm.core.archive

import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.FileVersion
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpRun
import app.glassfm.core.fs.OpSummary
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.ReadCache
import app.glassfm.core.fs.NoSpaceException
import app.glassfm.core.fs.Vfs
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.fs.addByteCount
import app.glassfm.core.fs.partName
import app.glassfm.core.fs.readVersion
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

    private val index = object : LinkedHashMap<String, ArchiveIndex>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ArchiveIndex>) = size > 3
    }

    fun rememberPassword(archivePath: String, password: String) {
        synchronized(passwords) { passwords[archivePath] = password }
    }

    private fun password(archivePath: String) = synchronized(passwords) { passwords[archivePath] }

    fun isArchive(name: String) = ArchiveFormat.detect(name) != null

    private fun format(path: String) = ArchiveFormat.detect(Paths.name(path)) ?: throw IOException("Неизвестный формат архива")

    private val cache = ReadCache(cacheDir)

    /** Один снимок и одна загрузка на запрос, в том числе если сервер не сообщил размер. */
    private inner class ArchiveSource(val path: String, private val job: Job? = null) {
        private val v = vfs(path)
        val version = v.readVersion(path)
        val file: File by lazy(LazyThreadSafetyMode.NONE) {
            v.localFile(path)?.takeIf { it.isFile && it.canRead() } ?: cache.get(version, checkpoint = ::checkpoint)
        }

        fun checkpoint() {
            job?.ensureActive()
        }

        fun catalog(): ArchiveIndex {
            checkpoint()
            val key = version.cacheKey()?.let { "$path|$it" }
            if (key != null) synchronized(index) { index[key] }?.let { return it }
            val records = ArchiveReader.open(file, format(path), password(path), rar).use { it.entries }
            val result = ArchiveIndex(records, ::checkpoint)
            version.requireUnchanged()
            checkpoint()
            if (key != null) synchronized(index) { index[key] = result }
            return result
        }
    }

    /** Все записи архива (с кэшем на три последних). Нужен пароль — [PasswordRequiredException]. */
    fun entries(archivePath: String): List<ArchiveEntry> = ArchiveSource(archivePath).catalog().entries

    /** Содержимое папки [inner] внутри архива — для панели. */
    suspend fun list(archivePath: String, inner: String): List<FileItem> = withContext(Dispatchers.IO) {
        val source = ArchiveSource(archivePath, currentCoroutineContext().job)
        source.catalog().children(inner).map { entry ->
            source.checkpoint()
            FileItem(
                path = ArchivePaths.of(archivePath, entry.path),
                name = entry.name,
                isDirectory = entry.isDirectory,
                sizeBytes = entry.size,
                sizeKnown = entry.sizeKnown,
                modifiedMs = entry.modifiedMs,
            )
        }
    }

    /**
     * «Распаковать сюда»: если в архиве одна общая папка — прямо в [destDir], иначе — в новую
     * папку с именем архива (как Ark в Dolphin). Так файлы не рассыпаются по Загрузкам.
     */
    suspend fun extractHere(archivePath: String, destDir: String, ctl: OpControl): OpSummary = withContext(Dispatchers.IO) {
        val run = OpRun(ctl)
        val source = ArchiveSource(archivePath, currentCoroutineContext().job)
        val catalog = withPassword(archivePath, run) { source.catalog() }
        val single = catalog.children("").size == 1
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
        extractInto(source, target, null, "", run, fresh = if (single) HashSet() else hashSetOf(target), catalog = catalog)
        run.summary()
    }

    /**
     * Распаковка выбранного ([selection] — пути внутри архива; null — всё) в [destDir].
     * Выбранное лежит в одной папке архива [base] — её путь отрезается.
     */
    suspend fun extract(archivePath: String, destDir: String, selection: List<String>?, base: String, ctl: OpControl): OpSummary =
        withContext(Dispatchers.IO) {
            val run = OpRun(ctl)
            extractInto(ArchiveSource(archivePath, currentCoroutineContext().job), destDir, selection, base, run, HashSet())
            run.summary()
        }

    private suspend fun extractInto(
        source: ArchiveSource, destDir: String, selection: List<String>?, base: String, run: OpRun,
        fresh: HashSet<String>, catalog: ArchiveIndex? = null,
    ) {
        val archivePath = source.path
        val prefix = if (base.isEmpty()) "" else "$base/"
        val index = catalog ?: withPassword(archivePath, run) { source.catalog() }
        val remaining = index.select(selection, base, source::checkpoint)
        var total = 0L
        var sizeKnown = true
        for (entry in remaining.values) {
            if (entry.isDirectory) continue
            if (entry.sizeKnown) total = addByteCount(total, entry.size) else sizeKnown = false
        }
        run.start(remaining.size.toLong(), total, sizeKnown)
        if (remaining.isEmpty()) return
        val dest = vfs(destDir)
        // Размеры записей известны заранее — «архивная бомба» или большой архив не начнёт
        // распаковываться на почти полный носитель.
        dest.freeSpace(destDir)?.let { free -> if (total > free) throw NoSpaceException(total, free) }
        val file = source.file
        val format = format(archivePath)
        // Проход по архиву блокирующий (так читаются tar.gz и 7z): отмену проверяем по задаче операции,
        // а вопрос о конфликте ждём в runBlocking — дочернем этой задаче, чтобы отмена его прерывала.
        val job = currentCoroutineContext().job
        withPassword(archivePath, run) {
            source.version.requireUnchanged()
            ArchiveReader.open(file, format, password(archivePath), rar).use { session ->
                session.forEach({ it.path in remaining }) { entry, data ->
                    job.ensureActive()
                    entry.checkHeader(remaining.getValue(entry.path))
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
                    // После повторного запроса пароля готовые записи не извлекаются второй раз.
                    remaining.remove(entry.path)
                }
            }
        }
        if (remaining.isNotEmpty()) throw IOException("Часть выбранных записей не найдена — проверьте архив")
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
            if (replacing != null) v.swapIn(writeTo, target, resolver.journal) else v.rename(writeTo, target)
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
        val source = ArchiveSource(archivePath, currentCoroutineContext().job)
        val expected = source.catalog()[inner]?.takeUnless { it.isDirectory }
            ?: throw IOException("Запись не найдена в архиве")
        cache.materialize(source.version, "open/$inner", expected.size.takeIf { expected.sizeKnown }, source::checkpoint) { out ->
            var found = false
            ArchiveReader.open(source.file, format(archivePath), password(archivePath), rar).use { s ->
                s.forEach({ !found && !it.isDirectory && it.path == inner }) { entry, data ->
                    entry.checkHeader(expected)
                    found = true
                    data.copyChecked(entry, out) { source.checkpoint() }
                }
            }
            if (!found) throw IOException("Запись не найдена в архиве")
        }
    }

    /**
     * Для нескольких вложений читаем один снимок и один раз проходим данные архива,
     * в том числе у сплошных 7z и tar.gz. Отдаём список только целиком, в порядке выбора.
     */
    suspend fun extractForShare(archivePath: String, paths: List<String>): List<File> = withContext(Dispatchers.IO) {
        if (paths.isEmpty()) return@withContext emptyList()
        if (paths.size == 1) return@withContext listOf(extractForOpen(archivePath, paths.single()))
        val source = ArchiveSource(archivePath, currentCoroutineContext().job)
        val catalog = source.catalog()
        val requested = LinkedHashMap<String, ArchiveEntry>()
        for (path in paths) {
            source.checkpoint()
            requested[path] = catalog[path]?.takeUnless { it.isDirectory }
                ?: throw IOException("Запись не найдена в архиве")
        }
        val copies = HashMap<String, File>()
        ArchiveReader.open(source.file, format(archivePath), password(archivePath), rar).use { session ->
            session.forEach({ entry ->
                source.checkpoint()
                entry.path in requested
            }) { entry, data ->
                if (entry.path in copies) throw IOException("Повтор записи в архиве")
                val expected = requested.getValue(entry.path)
                entry.checkHeader(expected)
                copies[entry.path] = cache.materialize(
                    source.version, "open/${entry.path}", expected.size.takeIf { expected.sizeKnown }, source::checkpoint,
                ) { out ->
                    data.copyChecked(entry, out) { source.checkpoint() }
                }
            }
        }
        if (copies.size != requested.size) throw IOException("Не все файлы найдены в архиве")
        source.checkpoint()
        source.version.requireUnchanged()
        requested.keys.map { copies.getValue(it) }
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
        ArchivePacker(resolver, cacheDir, OpRun(ctl), currentCoroutineContext().job)
            .pack(sources, target, format, level, password)
    }
}

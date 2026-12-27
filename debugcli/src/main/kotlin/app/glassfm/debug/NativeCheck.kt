package app.glassfm.debug

import app.glassfm.core.archive.ArchiveOperations
import app.glassfm.core.archive.PasswordRequiredException
import app.glassfm.core.fs.Answer
import app.glassfm.core.fs.Choice
import app.glassfm.core.fs.LocalVfs
import app.glassfm.core.fs.OpControl
import app.glassfm.core.fs.OpProgress
import app.glassfm.core.fs.Prompt
import app.glassfm.core.fs.SilentControl
import app.glassfm.core.fs.VfsResolver
import app.glassfm.core.model.FileCategory
import app.glassfm.core.model.SearchQuery
import app.glassfm.core.model.SizeFilter
import app.glassfm.core.nativebridge.HybridStorageAnalyzer
import app.glassfm.core.nativebridge.NativeBridge
import app.glassfm.core.nativebridge.NativePayload
import app.glassfm.core.nativebridge.NativeRarBackend
import kotlinx.coroutines.runBlocking
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.concurrent.thread

/**
 * Rust-ядро против Kotlin: в приложении работает ядро, а Kotlin — запасной путь на случай,
 * если .so не загрузилась. Расхождение значит, что одно из двух врёт: папка, поиск или
 * «Анализ места» выглядят по-разному в зависимости от движка.
 */
object NativeCheck {
    fun run(report: Report, project: Project) {
        val loaded = report.check("native.load", "Нативное ядро для хоста") { c ->
            c.details["java_library_path"] = System.getProperty("java.library.path")
            if (!NativeBridge.isLoaded) {
                c.skip("libfmnative.so не загрузилась — ./gradlew :core:nativebridge:cargoBuildHost или запуск через tools/glassfm-debug")
                return@check
            }
            exports(c, project)
        }
        if (loaded.status == Status.SKIPPED) return
        val sandbox = Files.createTempDirectory("glassfm-native").toFile()
        try {
            val root = Trees.varied(File(sandbox, "tree"))
            File(root, "доклад.txt").writeText("На столе лежит ЗЕЛЁНАЯ ТЕТРАДЬ")
            File(root, "диалог.md").writeText("Встреча №7", charset("windows-1251"))
            report.check("native.list", "Листинг: Rust против java.io") { c -> list(c, root) }
            report.check("native.search", "Поиск: Rust против Kotlin") { c -> search(c, root) }
            report.check("native.scan", "Анализ места: Rust против Kotlin") { c -> scan(c, root) }
            report.check("native.cancel", "Отмена долгого обхода") { c -> cancel(c) }
            report.check("native.rar", "RAR: тестовые архивы ядра") { c -> rar(c, project, File(sandbox, "rar")) }
        } finally {
            sandbox.deleteRecursively()
        }
    }

    /** Экспорт .so против объявлений Kotlin (nm, если есть). */
    private fun exports(c: Check, project: Project) {
        val lib = project.hostLib
        c.details["library"] = lib.path
        val nm = Proc.which("nm") ?: Proc.which("llvm-nm")
        if (nm == null || !lib.isFile) return
        val r = Proc.run(listOf(nm.path, "-D", "--defined-only", lib.path), timeoutS = 30) ?: return
        if (!r.ok) return
        val exported = Regex("Java_app_glassfm_core_nativebridge_NativeBridge_(\\w+)").findAll(r.output).map { it.groupValues[1] }.toSet()
        val declared = NativeBridge::class.java.declaredMethods.filter { java.lang.reflect.Modifier.isNative(it.modifiers) }.map { it.name }.toSet()
        (declared - exported).forEach { c.error("JNI-004", "В ${lib.name} нет Java_…_$it") }
        c.details["exported"] = exported.size
    }

    private fun list(c: Check, root: File) {
        val jvm = LocalVfs()
        var compared = 0
        for (dir in Trees.dirs(root)) {
            val payload = NativeBridge.nativeList(dir.path, true, 0)
            if (payload == null) {
                c.error("NAT-001", "nativeList вернул null", location = dir.path)
                continue
            }
            val rust = NativePayload.list(dir.path, payload).associateBy { it.name }
            val java = runBlocking { jvm.listForDisplay(dir.path, true) }.associateBy { it.name }
            (java.keys - rust.keys).forEach { c.error("NAT-001", "Rust не показал «$it»", location = dir.path) }
            (rust.keys - java.keys).forEach { c.error("NAT-001", "Rust показал лишнее «$it»", location = dir.path) }
            for (name in rust.keys intersect java.keys) {
                compared++
                val a = rust.getValue(name)
                val b = java.getValue(name)
                val diffs = buildMap {
                    if (a.isDirectory != b.isDirectory) put("isDirectory", a.isDirectory to b.isDirectory)
                    if (a.sizeBytes != b.sizeBytes) put("sizeBytes", a.sizeBytes to b.sizeBytes)
                    if (a.isSymlink != b.isSymlink) put("isSymlink", a.isSymlink to b.isSymlink)
                    if (a.isHidden != b.isHidden) put("isHidden", a.isHidden to b.isHidden)
                    if (Math.abs(a.modifiedMs - b.modifiedMs) > 1_000) put("modifiedMs", a.modifiedMs to b.modifiedMs)
                    if (a.isDirectory && a.childCount >= 0 && b.childCount >= 0 && a.childCount != b.childCount) put("childCount", a.childCount to b.childCount)
                }
                if (diffs.isNotEmpty()) {
                    c.error("NAT-001", "«$name»: " + diffs.keys.joinToString(), location = a.path, context = diffs.mapValues { (_, v) -> mapOf("rust" to v.first, "java" to v.second) })
                }
            }
        }
        c.details["entries_compared"] = compared

        // Скорость: большая папка не должна листаться дольше пары секунд.
        val big = File(root.parentFile, "big").apply { mkdirs() }
        repeat(1000) { File(big, "файл $it.txt").writeText(it.toString()) }
        val t0 = System.nanoTime()
        val n = NativePayload.list(big.path, NativeBridge.nativeList(big.path, true, 0).orEmpty()).size
        val ms = (System.nanoTime() - t0) / 1_000_000
        c.details["list_1000_ms"] = ms
        if (n != 1000) c.error("NAT-001", "В папке 1000 файлов, Rust показал $n", location = big.path)
        if (ms > 1_500) c.warn("NAT-006", "Листинг 1000 файлов — $ms мс")
    }

    private fun search(c: Check, root: File) {
        val analyzer = HybridStorageAnalyzer()
        val queries = listOf(
            SearchQuery("отчёт"),
            SearchQuery("*.jpg"),
            SearchQuery("img 0001"),
            SearchQuery("img\r\n0001"),
            SearchQuery("img\u00a00001"),
            SearchQuery("txt"),
            SearchQuery("", category = FileCategory.IMAGES),
            SearchQuery("", size = SizeFilter.SMALL),
            SearchQuery("внутри"),
            SearchQuery("внутри", includeHidden = true),
            SearchQuery("ссылк"),
            SearchQuery("файл"),
            SearchQuery("зелёная тетрадь", contents = true),
            SearchQuery("встреча №7", category = FileCategory.DOCUMENTS, contents = true),
        )
        val now = System.currentTimeMillis()
        for (q in queries) {
            val rust = runBlocking { analyzer.search(root.path, q, 1000) }
            val kotlin = runBlocking { analyzer.kotlinSearch(root.path, q, 1000, now) }
            val label = describe(q)
            if (q.contents && (rust.size != 1 || kotlin.size != 1)) {
                c.error("NAT-002", "Запрос $label: ожидалось одно совпадение в тексте, Rust ${rust.size}, Kotlin ${kotlin.size}")
            }
            val onlyRust = rust.map { it.path }.toSet() - kotlin.map { it.path }.toSet()
            val onlyKotlin = kotlin.map { it.path }.toSet() - rust.map { it.path }.toSet()
            if (onlyRust.isNotEmpty() || onlyKotlin.isNotEmpty()) {
                c.error(
                    "NAT-002", "Запрос $label: Rust ${rust.size}, Kotlin ${kotlin.size}",
                    context = mapOf("only_rust" to onlyRust.map { it.removePrefix(root.path) }, "only_kotlin" to onlyKotlin.map { it.removePrefix(root.path) }),
                )
            }
            val byPath = kotlin.associateBy { it.path }
            rust.forEach { r ->
                val k = byPath[r.path] ?: return@forEach
                if (r.isDirectory != k.isDirectory || r.sizeBytes != k.sizeBytes) {
                    c.error("NAT-002", "Запрос $label: «${r.name}» — тип/размер Rust ${r.isDirectory}/${r.sizeBytes}, Kotlin ${k.isDirectory}/${k.sizeBytes}", location = r.path)
                }
            }
        }
        c.details["queries"] = queries.size
    }

    private fun describe(q: SearchQuery) = buildString {
        append('«').append(q.text).append('»')
        q.category?.let { append(" тип=").append(it.name) }
        if (q.size != SizeFilter.ANY) append(" размер=").append(q.size.name)
        if (q.includeHidden) append(" +скрытые")
        if (q.contents) append(" +текст")
    }

    private fun scan(c: Check, root: File) {
        val analyzer = HybridStorageAnalyzer()
        val rust = runBlocking { analyzer.analyze(root.path, 20) }
        val kotlin = runBlocking { analyzer.kotlinScan(root.path, 20) }
        fun differ(field: String, a: Any?, b: Any?) = c.error("NAT-003", "$field: Rust $a, Kotlin $b", context = mapOf("rust" to a, "kotlin" to b))
        if (rust.fileCount != kotlin.fileCount) differ("файлов", rust.fileCount, kotlin.fileCount)
        if (rust.dirCount != kotlin.dirCount) differ("папок", rust.dirCount, kotlin.dirCount)
        FileCategory.entries.forEach { cat ->
            val a = rust.bytesByCategory[cat] ?: 0
            val b = kotlin.bytesByCategory[cat] ?: 0
            if (a != b) differ("байт в ${cat.name}", a, b)
        }
        val rc = rust.children.map { it.name to (it.bytes to it.files) }
        val kc = kotlin.children.map { it.name to (it.bytes to it.files) }
        if (rc != kc) differ("содержимое корня и порядок", rc, kc)
        val rt = rust.largestFiles.map { it.path to it.bytes }
        val kt = kotlin.largestFiles.map { it.path to it.bytes }
        if (rt != kt) differ("крупнейшие файлы (пути и размеры)", rt, kt)
        c.details["engine"] = rust.engine
        c.details["files"] = rust.fileCount
    }

    /**
     * Отмена: поиск по большому дереву (дольше 2 с без отмены) после nativeCancel должен
     * закончиться за доли секунды. Полный обход не ждём — в proot он идёт минуты.
     */
    private fun cancel(c: Check) {
        val big = listOf("/usr", "/opt", System.getProperty("user.home")).map(::File).firstOrNull { it.isDirectory } ?: run {
            c.skip("Нет большого дерева для проверки")
            return
        }
        fun search(token: Long) = NativeBridge.nativeSearch(big.path, "zzzz-нет-такого-zzzz", 0, -1, -1, -1, 0, 10, token)
        c.details["tree"] = big.path
        val probe = thread { search(900_001) }
        probe.join(2_000)
        if (!probe.isAlive) {
            c.info("NAT-004", "Обход ${big.path} короче 2 с — отмену на нём не проверить")
            return
        }
        // Заодно и первая проверка: отменяем поиск, который уже идёт 2 секунды.
        val t0 = System.nanoTime()
        NativeBridge.nativeCancel(900_001)
        probe.join(30_000)
        val first = (System.nanoTime() - t0) / 1_000_000
        // И вторая: отмена через 100 мс после начала.
        val t1 = System.nanoTime()
        val worker = thread { search(900_002) }
        Thread.sleep(100)
        NativeBridge.nativeCancel(900_002)
        worker.join(30_000)
        val second = (System.nanoTime() - t1) / 1_000_000
        c.details["stop_after_cancel_ms"] = first
        c.details["cancelled_at_100ms_total_ms"] = second
        if (probe.isAlive || first > 1_500) c.error("NAT-004", "Поиск остановился через $first мс после отмены")
        if (worker.isAlive || second > 1_600) c.error("NAT-004", "Поиск, отменённый через 100 мс, шёл $second мс")
    }

    private fun rar(c: Check, project: Project, work: File) {
        val data = project.file("native/fmnative/testdata/rar")
        if (!data.isDirectory) {
            c.skip("Нет native/fmnative/testdata/rar")
            return
        }
        work.mkdirs()
        val vfs = LocalVfs()
        val ops = ArchiveOperations(VfsResolver { vfs }, File(work, "cache"), NativeRarBackend())
        fun copy(name: String) = File(data, name).copyTo(File(work, name), overwrite = true).path
        fun expect(ok: Boolean, what: String) {
            if (!ok) c.error("NAT-005", what)
        }

        runBlocking {
            val version = copy("version.rar")
            expect(ops.entries(version).map { it.path } == listOf("VERSION"), "version.rar: список не [VERSION]")
            expect(ops.extractForOpen(version, "VERSION").readText() == "unrar-0.4.0", "version.rar: содержимое VERSION не «unrar-0.4.0»")

            val unicode = copy("unicode-entry.rar")
            val out = File(work, "out").apply { mkdirs() }
            val s = ops.extract(unicode, out.path, null, "", SilentControl())
            expect(s.errors.isEmpty() && File(out, "unicodefilename❤️.txt").takeIf { it.isFile }?.readText() == "foobar\n", "unicode-entry.rar: имя или данные не те (${s.errors})")

            val crypted = copy("crypted.rar")
            val passwords = ArrayDeque(listOf("неверный", "unrar"))
            val asked = ArrayList<Boolean>()
            val ctl = object : OpControl {
                override fun update(transform: (OpProgress) -> OpProgress) = Unit
                override suspend fun ask(prompt: Prompt): Answer = when (prompt) {
                    is Prompt.Password -> {
                        asked += prompt.retry
                        passwords.removeFirstOrNull()?.let { Answer(Choice.OK, password = it) } ?: Answer(Choice.CANCEL)
                    }
                    else -> Answer(Choice.SKIP)
                }
            }
            val outC = File(work, "outc").apply { mkdirs() }
            ops.extract(crypted, outC.path, null, "", ctl)
            expect(asked == listOf(false, true), "crypted.rar: вопросы о пароле $asked, ожидалось [false, true]")
            expect(outC.walkTopDown().firstOrNull { it.isFile }?.readText() == "target\nCargo.lock\n", "crypted.rar: данные после верного пароля не те")

            val headers = copy("comment-hpw-password.rar")
            val missing = runCatching { ops.entries(headers) }.exceptionOrNull()
            expect(missing is PasswordRequiredException && !missing.wrong, "comment-hpw-password.rar: без пароля ждали «нужен пароль», получили $missing")

            val part = copy("archive.part1.rar")
            val volume = runCatching { ops.extract(part, File(work, "outv").apply { mkdirs() }.path, null, "", SilentControl(Answer(Choice.REPLACE))) }.exceptionOrNull()
            expect(volume is IOException && "следующей части" in volume.message.orEmpty(), "archive.part1.rar без part2: ждали понятную ошибку о томе, получили $volume")
        }
        c.details["archives"] = data.list()?.count { it.endsWith(".rar") }
    }
}

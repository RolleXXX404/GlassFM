package app.glassfm.debug

import java.io.File

/**
 * Правила проекта (CLAUDE.md), проверяемые без компиляции: слои модулей, запрещённые
 * импорты и приёмы, контракт JNI между NativeBridge.kt и lib.rs, keep-правила R8,
 * сгенерированные значки. Подавить находку в строке: комментарий `debugcli:allow КОД — причина`
 * в той же строке или на одной-двух строках выше.
 */
object Audit {
    /** Модули без Android: их компилируют стенд интерфейса и debugcli. */
    private val PURE_JVM = setOf(":core:model", ":core:fs", ":core:archive", ":core:network")

    class Module(val path: String, val dir: File, val android: Boolean, val deps: List<Pair<String, String>>)

    fun run(report: Report, project: Project) {
        if (!project.isGlassFm) {
            report.check("audit", "Правила проекта") { it.skip("Нет проекта Glass FM в ${project.root}") }
            return
        }
        val modules = project.modules.map { m -> load(project, m) }
        report.check("audit.deps", "Слои модулей") { c -> deps(c, modules) }
        report.check("audit.code", "Код: импорты, цвета, значки, удаление, потоки, тексты ошибок") { c -> code(c, project, modules) }
        report.check("audit.jni", "Контракт JNI и keep-правила R8") { c -> jni(c, project) }
        report.check("audit.icons", "GlassIcons ↔ tools/icons/icons.py") { c -> icons(c, project) }
    }

    fun load(project: Project, path: String): Module {
        val dir = project.dirOf(path)
        val build = File(dir, "build.gradle.kts").takeIf { it.isFile }?.readText().orEmpty()
        val android = "android.library" in build || "android.application" in build || "com.android." in build
        val deps = Regex("(\\w+)\\(project\\(\"(:[^\"]+)\"\\)\\)").findAll(build).map { it.groupValues[1] to it.groupValues[2] }.toList()
        return Module(path, dir, android, deps)
    }

    fun deps(c: Check, modules: List<Module>) {
        val byPath = modules.associateBy { it.path }
        val graph = HashMap<String, List<String>>()
        for (m in modules) {
            val main = m.deps.filter { (conf, _) -> !conf.startsWith("test") && !conf.startsWith("androidTest") }.map { it.second }
            graph[m.path] = main
            val where = "${m.dir.name}/build.gradle.kts"
            for (d in main) {
                when {
                    d == ":debugcli" -> c.error("DEP-006", "${m.path} зависит от :debugcli — отладочный код попадёт в приложение", location = where)
                    m.path.startsWith(":core:") && (d.startsWith(":feature:") || d == ":app") -> c.error("DEP-001", "${m.path} → $d", location = where)
                    m.path.startsWith(":feature:") && d.startsWith(":feature:") -> c.error("DEP-002", "${m.path} → $d", location = where)
                    m.path == ":core:model" -> c.error("DEP-003", ":core:model → $d", location = where)
                    m.path in PURE_JVM && byPath[d]?.android == true -> c.error("DEP-004", "${m.path} (чистый JVM) → $d (Android)", location = where)
                }
            }
        }
        cycle(graph)?.let { c.error("DEP-005", "Цикл: " + it.joinToString(" → ")) }
        c.details["modules"] = modules.size
        c.details["edges"] = graph.values.sumOf { it.size }
    }

    private fun cycle(graph: Map<String, List<String>>): List<String>? {
        val state = HashMap<String, Int>()
        val stack = ArrayList<String>()
        fun visit(n: String): List<String>? {
            state[n] = 1
            stack += n
            for (d in graph[n].orEmpty()) {
                when (state[d]) {
                    1 -> return stack.subList(stack.indexOf(d), stack.size) + d
                    null -> visit(d)?.let { return it }
                }
            }
            stack.removeAt(stack.lastIndex)
            state[n] = 2
            return null
        }
        for (n in graph.keys) if (state[n] == null) visit(n)?.let { return it }
        return null
    }

    private val ENGLISH_ERROR = Regex("""(?:IOException|NetError|IllegalStateException|IllegalArgumentException)\(\s*"((?:[^"\\]|\\.)*)"""")
    private val LATIN_WORD = Regex("[A-Za-z]{4,}")
    private val CYRILLIC = Regex("[А-Яа-яЁё]")

    fun code(c: Check, project: Project, modules: List<Module>) {
        var files = 0
        for (m in modules) {
            if (m.path == ":debugcli") continue
            val src = listOf(File(m.dir, "src/main/kotlin"), File(m.dir, "src/main/java")).filter { it.isDirectory }
            for (root in src) {
                root.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.forEach { f ->
                    files++
                    scan(c, project, m, f)
                }
            }
        }
        c.details["files"] = files
    }

    private fun scan(c: Check, project: Project, m: Module, f: File) {
        val lines = f.readLines()
        val rel = project.root.toPath().relativize(f.toPath()).toString()
        val ui = m.path.startsWith(":feature:") || m.path == ":app"
        fun allowed(i: Int, code: String) = (maxOf(0, i - 2)..i).any { "debugcli:allow $code" in lines[it] }
        fun hit(i: Int, code: String, severity: Severity, message: String) {
            if (allowed(i, code)) return
            val at = "$rel:${i + 1}"
            when (severity) {
                Severity.ERROR -> c.error(code, message, location = at)
                Severity.WARNING -> c.warn(code, message, location = at)
                Severity.INFO -> c.info(code, message, location = at)
            }
        }
        lines.forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.startsWith("//") || line.startsWith("*") || line.startsWith("/*")) return@forEachIndexed
            if (m.path in PURE_JVM && (line.startsWith("import android.") || line.startsWith("import androidx."))) {
                hit(i, "CODE-001", Severity.ERROR, "${m.path}: ${line.removePrefix("import ")}")
            }
            if ("androidx.compose.material.icons" in line) hit(i, "CODE-002", Severity.ERROR, "Значок Material: ${line.take(100)}")
            if ("Color(0x" in line && m.path != ":core:designsystem") hit(i, "CODE-003", Severity.WARNING, "Цвет литералом: ${line.take(100)}")
            if (m.path.startsWith(":feature:") && Regex("""\.delete\(\)""").containsMatchIn(line)) hit(i, "CODE-004", Severity.ERROR, "Прямое удаление: ${line.take(100)}")
            if ("GlobalScope" in line && !line.startsWith("import")) hit(i, "CODE-005", Severity.WARNING, "GlobalScope")
            if (ui && "runBlocking" in line && !line.startsWith("import")) hit(i, "CODE-006", Severity.WARNING, "runBlocking: ${line.take(100)}")
            if (".printStackTrace()" in line) hit(i, "CODE-008", Severity.WARNING, "printStackTrace")
            if (ui && "Thread.sleep(" in line) hit(i, "CODE-009", Severity.WARNING, "Thread.sleep")
            if (Regex("""\b(TODO|FIXME)\b""").containsMatchIn(raw) && "TODO()" !in raw) hit(i, "CODE-011", Severity.INFO, line.take(100))
            ENGLISH_ERROR.findAll(line).forEach { match ->
                val text = match.groupValues[1]
                if (LATIN_WORD.containsMatchIn(text.replace(Regex("\\$\\{[^}]*}|\\$\\w+"), "")) && !CYRILLIC.containsMatchIn(text)) {
                    hit(i, "CODE-007", Severity.WARNING, "«$text»")
                }
            }
        }
    }

    fun jni(c: Check, project: Project) {
        val bridge = project.file("core/nativebridge/src/main/kotlin/app/glassfm/core/nativebridge/NativeBridge.kt")
        val lib = project.file("native/fmnative/src/lib.rs")
        if (!bridge.isFile || !lib.isFile) {
            c.skip("Нет NativeBridge.kt или lib.rs")
            return
        }
        val kt = bridge.readText()
        val rs = lib.readText()
        val pkg = Regex("^package ([\\w.]+)", RegexOption.MULTILINE).find(kt)?.groupValues?.get(1) ?: "?"
        val prefix = "Java_" + pkg.replace('.', '_') + "_NativeBridge_"
        val declared = Regex("external fun (\\w+)\\(").findAll(kt).map { it.groupValues[1] }.toSortedSet()
        val exported = Regex("fn (Java_\\w+)").findAll(rs).map { it.groupValues[1] }.toList()
        val foreign = exported.filterNot { it.startsWith(prefix) }
        foreign.forEach { c.error("JNI-001", "Экспорт $it не совпадает с пакетом/классом NativeBridge ($prefix…)", location = "native/fmnative/src/lib.rs") }
        val names = exported.filter { it.startsWith(prefix) }.map { it.removePrefix(prefix) }.toSortedSet()
        (declared - names).forEach { c.error("JNI-001", "NativeBridge.$it объявлена в Kotlin, но не экспортируется из lib.rs", location = "core/nativebridge/.../NativeBridge.kt") }
        (names - declared).forEach { c.warn("JNI-002", "lib.rs экспортирует $it, а NativeBridge её не объявляет", location = "native/fmnative/src/lib.rs") }
        c.details["natives"] = declared.toList()

        // Обратный вызов RAR: имя и сигнатура в Rust ↔ интерфейс в Kotlin.
        val callsWrite = Regex("call_method\\([^;]*\"write\",\\s*\"\\(\\[BI\\)Z\"").containsMatchIn(rs)
        val sinkOk = Regex("interface RarSink\\s*\\{[^}]*fun write\\(\\s*\\w+:\\s*ByteArray,\\s*\\w+:\\s*Int\\s*\\):\\s*Boolean").containsMatchIn(kt)
        if ("call_method" in rs && !(callsWrite && sinkOk)) {
            c.error("JNI-003", "lib.rs зовёт write \"([BI)Z\": ${if (callsWrite) "да" else "нет"}, RarSink.write(ByteArray, Int): Boolean: ${if (sinkOk) "да" else "нет"}")
        }

        val rules = project.file("core/nativebridge/consumer-rules.pro").takeIf { it.isFile }?.readText().orEmpty()
        if (!Regex("-keep class $pkg\\.NativeBridge\\s*\\{[^}]*native <methods>").containsMatchIn(rules)) {
            c.error("JNI-005", "Нет -keep для native-методов $pkg.NativeBridge", location = "core/nativebridge/consumer-rules.pro")
        }
        if ("call_method" in rs && !(rules.contains("RarSink") && rules.contains("write(byte[], int)"))) {
            c.error("JNI-005", "Нет -keep для RarSink.write(byte[], int)", location = "core/nativebridge/consumer-rules.pro")
        }
    }

    fun icons(c: Check, project: Project) {
        val script = project.file("tools/icons/icons.py")
        val generated = project.file("core/designsystem/src/main/kotlin/app/glassfm/core/designsystem/GlassIcons.kt")
        if (!script.isFile || !generated.isFile) {
            c.skip("Нет tools/icons/icons.py или GlassIcons.kt")
            return
        }
        // Импорт модуля, а не запуск: запуск переписал бы icons.svg.
        val code = "import sys; sys.path.insert(0, sys.argv[1]); import icons; sys.stdout.write(icons.kotlin())"
        val r = Proc.run(listOf("python3", "-c", code, script.parent), timeoutS = 60)
        if (r == null) {
            c.skip("Нет python3")
            return
        }
        if (!r.ok) {
            c.warn("ICON-001", "icons.py не выполнился: ${r.output.lines().lastOrNull { it.isNotBlank() }}")
            return
        }
        if (r.output.trimEnd() != generated.readText().trimEnd()) c.error("ICON-001", "GlassIcons.kt устарел относительно icons.py", location = "core/designsystem/.../GlassIcons.kt")
    }
}

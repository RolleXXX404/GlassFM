package app.glassfm.debug

import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Юнит-тесты Gradle и cargo — в находки с местом и текстом провала. */
object Tests {
    fun run(report: Report, project: Project, args: Args) {
        if (!project.isGlassFm) throw UsageError("Нет проекта Glass FM в ${project.root}")
        val only = args.str("only")
        if (only != null && only != "kotlin" && only != "rust") throw UsageError("--only kotlin или --only rust")
        if (only != "rust") kotlin(report, project, args.str("module"), args.has("verbose"))
        if (only != "kotlin") rust(report, project, args.has("verbose"))
    }

    internal fun kotlinTasks(project: Project, module: String?): List<String> {
        val modules = module?.let { listOf(if (it.startsWith(":")) it else ":$it") }
            ?: project.modules.filter { it != ":debugcli" && File(project.dirOf(it), "src/test").isDirectory }
        return modules.map { m -> m + ":" + if (Audit.load(project, m).android) "testDebugUnitTest" else "test" }
    }

    private fun kotlin(report: Report, project: Project, module: String?, verbose: Boolean) = report.check("test.kotlin", "Юнит-тесты Kotlin (Gradle)") { c ->
        val tasks = kotlinTasks(project, module)
        if (tasks.isEmpty()) {
            c.skip("В выбранных модулях нет тестов Kotlin")
            return@check
        }
        c.details["tasks"] = tasks
        Out.line(Out.dim("  ./gradlew ${tasks.joinToString(" ")} — на телефоне это минуты"))
        val r = Proc.run(listOf("./gradlew", "--console=plain", "--continue", "-q") + tasks, project.root, timeoutS = 2_400, echo = verbose)
        if (r == null) {
            c.skip("gradlew не запускается")
            return@check
        }
        c.details["gradle_ms"] = r.durationMs
        if (r.timedOut) c.error("TEST-004", "Gradle не уложился в 40 минут")
        Regex("^e: (?:file://)?(\\S+?):(\\d+):(\\d+) (.+)$", RegexOption.MULTILINE).findAll(r.output).forEach { m ->
            c.error("TEST-002", m.groupValues[4], location = relative(project, m.groupValues[1]) + ":" + m.groupValues[2])
        }
        collectResults(c, project, tasks, requireReports = r.ok)
        if (!r.ok && c.errors == 0) {
            c.error("TEST-003", "Gradle завершился с кодом ${r.exit}", context = mapOf("tail" to r.output.lines().filter { it.isNotBlank() }.takeLast(25)))
        }
    }

    /** Берём только запрошенный вариант сборки, даже если на диске есть XML от других задач. */
    internal fun collectResults(c: Check, project: Project, tasks: List<String>, requireReports: Boolean = true) {
        val builder = DocumentBuilderFactory.newInstance().apply {
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }.newDocumentBuilder()
        builder.setErrorHandler(org.xml.sax.helpers.DefaultHandler())
        var total = 0
        var failed = 0
        var skipped = 0
        for (task in tasks) {
            val module = task.substringBeforeLast(':')
            val results = File(project.dirOf(module), "build/test-results/${task.substringAfterLast(':')}")
            val files = results.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("TEST-") && it.extension == "xml" }
            val start = total
            var unreadable = false
            for (xml in files.sortedBy { it.name }) {
                val cases = try {
                    junit(xml, builder)
                } catch (_: Exception) {
                    c.error("TEST-005", "Не удалось прочитать отчёт задачи $task", location = xml.relativeTo(project.root).path)
                    unreadable = true
                    continue
                }
                for (case in cases) {
                    total++
                    if (case.failure != null) {
                        failed++
                        c.error(
                            "TEST-001", "${case.className.substringAfterLast('.')}.${case.name}: ${case.failure.lineSequence().firstOrNull().orEmpty().take(300)}",
                            location = case.location ?: module,
                            context = mapOf("details" to case.failure.lines().take(15)),
                        )
                    } else if (case.skipped) skipped++
                }
            }
            if (requireReports && start == total && !unreadable) {
                c.error("TEST-005", "Нет результатов для $task", location = results.relativeTo(project.root).path)
            }
        }
        if (skipped > 0) c.warn("TEST-006", "Пропущено тестов Kotlin: $skipped")
        c.details["tests"] = total
        c.details["passed"] = total - failed - skipped
        c.details["skipped"] = skipped
        c.details["failed"] = failed
        Out.line("  тестов: $total, провалено: $failed, пропущено: $skipped")
    }

    private class Case(val className: String, val name: String, val failure: String?, val location: String?, val skipped: Boolean)

    private fun junit(xml: File, builder: javax.xml.parsers.DocumentBuilder): List<Case> {
        val doc = builder.parse(xml)
        val cases = doc.getElementsByTagName("testcase")
        return (0 until cases.length).map { i ->
            val e = cases.item(i) as Element
            val problem = (e.getElementsByTagName("failure").item(0) ?: e.getElementsByTagName("error").item(0)) as Element?
            val text = problem?.let { (it.getAttribute("message").ifBlank { null } ?: it.textContent).trim() + "\n" + it.textContent.trim() }
            val cls = e.getAttribute("classname")
            // Первая строка стека, указывающая на сам тест, — место провала.
            val at = problem?.textContent?.lineSequence()?.map { it.trim() }?.firstOrNull { it.startsWith("at $cls") }
                ?.let { Regex("\\(([^:)]+):(\\d+)\\)").find(it)?.let { m -> "${m.groupValues[1]}:${m.groupValues[2]}" } }
            Case(cls, e.getAttribute("name"), text, at, e.getElementsByTagName("skipped").length > 0)
        }
    }

    private fun rust(report: Report, project: Project, verbose: Boolean) = report.check("test.rust", "Тесты Rust-ядра (cargo test --release)") { c ->
        val cargo = Proc.cargo()
        if (cargo == null) {
            c.skip("cargo не найден")
            return@check
        }
        val r = Proc.run(listOf(cargo.path, "test", "--release", "--locked"), project.file("native/fmnative"), timeoutS = 2_400, echo = verbose)
        if (r == null) {
            c.skip("cargo не запускается")
            return@check
        }
        c.details["cargo_ms"] = r.durationMs
        if (r.timedOut) c.error("TEST-004", "cargo test не уложился в 40 минут")
        val out = r.output
        Regex("^error(?:\\[E\\d+\\])?: (.+)\\n\\s*--> (\\S+)", RegexOption.MULTILINE).findAll(out).forEach { m ->
            c.error("TEST-002", m.groupValues[1], location = "native/fmnative/" + m.groupValues[2])
        }
        val failedNames = Regex("^test (\\S+) \\.\\.\\. FAILED$", RegexOption.MULTILINE).findAll(out).map { it.groupValues[1] }.toList()
        val panics = Regex("thread '([^']+)' panicked at ([^\\n]+?):\\n([^\\n]*)").findAll(out).associate { m -> m.groupValues[1] to (m.groupValues[2] to m.groupValues[3]) }
        for (name in failedNames) {
            val (where, message) = panics[name] ?: ("" to "")
            c.error("TEST-001", "$name: $message", location = where.ifEmpty { null }?.let { "native/fmnative/$it" })
        }
        val passed = Regex("test result: \\w+\\. (\\d+) passed; (\\d+) failed").findAll(out).sumOf { it.groupValues[1].toInt() }
        val skipped = Regex("""; (\d+) ignored""").findAll(out).sumOf { it.groupValues[1].toInt() }
        if (skipped > 0) c.warn("TEST-006", "Пропущено тестов Rust: $skipped")
        c.details["skipped"] = skipped
        c.details["passed"] = passed
        c.details["failed"] = failedNames.size
        if (!r.ok && failedNames.isEmpty() && !r.timedOut && c.errors == 0) {
            c.error("TEST-003", "cargo test завершился с кодом ${r.exit}", context = mapOf("tail" to out.lines().filter { it.isNotBlank() }.takeLast(25)))
        }
        Out.line("  прошло: $passed, провалено: ${failedNames.size}")
    }

    private fun relative(project: Project, path: String): String =
        runCatching { project.root.toPath().relativize(File(path).toPath()).toString() }.getOrDefault(path)
}

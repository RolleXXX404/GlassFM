package app.glassfm.debug

import java.io.File

enum class Severity { ERROR, WARNING, INFO }

/** Находка: код из каталога ([Catalog], `explain`), что не так и что делать. */
data class Finding(
    val code: String,
    val severity: Severity,
    val message: String,
    val hint: String? = null,
    /** "путь:строка" или путь к объекту. */
    val location: String? = null,
    val context: Map<String, Any?> = emptyMap(),
)

enum class Status { OK, FAILED, SKIPPED, CRASHED }

/** Одна проверка: её находки, подробности и время. */
class Check(val id: String, val title: String) {
    val findings = ArrayList<Finding>()
    val details = LinkedHashMap<String, Any?>()
    var status = Status.OK
    var skipReason: String? = null
    var durationMs = 0L

    fun error(code: String, message: String, hint: String? = null, location: String? = null, context: Map<String, Any?> = emptyMap()) =
        add(Finding(code, Severity.ERROR, message, hint ?: Catalog.hint(code), location, context))

    fun warn(code: String, message: String, hint: String? = null, location: String? = null, context: Map<String, Any?> = emptyMap()) =
        add(Finding(code, Severity.WARNING, message, hint ?: Catalog.hint(code), location, context))

    fun info(code: String, message: String, hint: String? = null, location: String? = null, context: Map<String, Any?> = emptyMap()) =
        add(Finding(code, Severity.INFO, message, hint ?: Catalog.hint(code), location, context))

    private fun add(f: Finding) {
        findings += f
        Out.finding(f)
    }

    /** Проверку нельзя выполнить в этом окружении (код выхода 3, если пропущено всё). */
    fun skip(reason: String) {
        status = Status.SKIPPED
        skipReason = reason
        Out.line("  " + Out.yellow("пропущено: ") + reason)
    }

    val errors: Int get() = findings.count { it.severity == Severity.ERROR }
}

/**
 * Отчёт команды. Контракт для агента — JSON (по умолчанию, когда вывод не в терминал):
 * verdict, summary, checks[], findings[] (code, severity, check, message, hint, location, context),
 * artifacts[], data. Коды выхода: 0 — чисто, 1 — есть ошибки, 2 — сбой утилиты или окружения,
 * 3 — проверки пропущены из-за окружения. Копия — build/debugcli/last-report.json.
 */
class Report(val command: String) {
    val checks = ArrayList<Check>()
    val artifacts = ArrayList<String>()
    var data: Any? = null
    private val started = System.currentTimeMillis()

    /** Выполняет проверку: время, перехват падений (это сбой утилиты, код 2), итоговый статус. */
    fun check(id: String, title: String, block: (Check) -> Unit): Check {
        val c = Check(id, title)
        checks += c
        Out.title(title)
        val t0 = System.nanoTime()
        try {
            block(c)
            if (c.status != Status.SKIPPED) c.status = if (c.errors > 0) Status.FAILED else Status.OK
        } catch (e: UsageError) {
            throw e
        } catch (e: Throwable) {
            c.status = Status.CRASHED
            c.findings += Finding(
                "DBG-001", Severity.ERROR, "Проверка «$title» упала: ${e.javaClass.simpleName}: ${e.message}",
                Catalog.hint("DBG-001"), context = mapOf("stack" to e.stackTrace.take(12).map { it.toString() }),
            )
            Out.line("  " + Out.red("СБОЙ ") + e)
        }
        c.durationMs = (System.nanoTime() - t0) / 1_000_000
        if (c.status == Status.OK && c.findings.none { it.severity != Severity.INFO }) Out.line("  " + Out.green("чисто") + Out.dim("  ${c.durationMs} мс"))
        return c
    }

    val findings: List<Pair<String, Finding>> get() = checks.flatMap { c -> c.findings.map { c.id to it } }

    val exitCode: Int
        get() = when {
            checks.any { it.status == Status.CRASHED } -> 2
            findings.any { it.second.severity == Severity.ERROR } -> 1
            checks.isNotEmpty() && checks.all { it.status == Status.SKIPPED } -> 3
            else -> 0
        }

    fun verdict(): String {
        val e = findings.count { it.second.severity == Severity.ERROR }
        val w = findings.count { it.second.severity == Severity.WARNING }
        val skipped = checks.count { it.status == Status.SKIPPED }
        return when (exitCode) {
            0 -> "ЧИСТО" + (if (w > 0) " (предупреждений: $w)" else "") + (if (skipped > 0) ", пропущено проверок: $skipped" else "")
            1 -> "ОШИБКИ: $e" + if (w > 0) ", предупреждений: $w" else ""
            2 -> "СБОЙ УТИЛИТЫ — см. DBG-001 в findings"
            else -> "ПРОПУЩЕНО: окружение не позволяет выполнить проверки"
        }
    }

    fun toJson(): Map<String, Any?> = linkedMapOf(
        "tool" to "glassfm-debug",
        "version" to VERSION,
        "command" to command,
        "exit_code" to exitCode,
        "verdict" to verdict(),
        "summary" to linkedMapOf(
            "errors" to findings.count { it.second.severity == Severity.ERROR },
            "warnings" to findings.count { it.second.severity == Severity.WARNING },
            "info" to findings.count { it.second.severity == Severity.INFO },
            "checks" to checks.size,
            "failed" to checks.count { it.status == Status.FAILED || it.status == Status.CRASHED },
            "skipped" to checks.count { it.status == Status.SKIPPED },
            "duration_ms" to System.currentTimeMillis() - started,
        ),
        "checks" to checks.map { c ->
            linkedMapOf(
                "id" to c.id,
                "title" to c.title,
                "status" to c.status.name.lowercase(),
                "duration_ms" to c.durationMs,
                "skip_reason" to c.skipReason,
                "details" to c.details,
            )
        },
        "findings" to findings.map { (check, f) ->
            linkedMapOf(
                "code" to f.code,
                "severity" to f.severity.name.lowercase(),
                "check" to check,
                "message" to f.message,
                "hint" to f.hint,
                "location" to f.location,
                "context" to f.context.ifEmpty { null },
            )
        },
        "artifacts" to artifacts,
        "data" to data,
    )

    /** Итог: JSON в stdout (или вердикт в терминал) и копия отчёта на диск. */
    fun finish(project: Project, json: Boolean) {
        val text = Json.write(toJson())
        runCatching {
            val out = File(project.outDir, "last-report.json")
            out.parentFile.mkdirs()
            out.writeText(text + "\n")
        }
        if (json) {
            println(text)
        } else {
            Out.line()
            val color = when (exitCode) {
                0 -> Out::green
                1, 2 -> Out::red
                else -> Out::yellow
            }
            Out.line(Out.bold(color(verdict())) + Out.dim("  (отчёт: build/debugcli/last-report.json, код выхода $exitCode)"))
        }
    }
}

/** Неверные аргументы: код выхода 2 и подсказка. */
class UsageError(message: String) : Exception(message)

/** Минимальный JSON без зависимостей: Map, Iterable, строки, числа, логические, null. */
object Json {
    fun write(value: Any?): String = StringBuilder().also { write(value, it, 0) }.toString()

    private fun write(v: Any?, sb: StringBuilder, indent: Int) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v)
            is Double -> if (v.isNaN() || v.isInfinite()) sb.append("null") else sb.append(v)
            is Float -> write(v.toDouble(), sb, indent)
            is Number -> sb.append(v)
            is String -> string(v, sb)
            is Enum<*> -> string(v.name.lowercase(), sb)
            is Map<*, *> -> {
                val entries = v.entries.filter { it.value != null }
                if (entries.isEmpty()) {
                    sb.append("{}")
                    return
                }
                sb.append("{\n")
                entries.forEachIndexed { i, (k, value) ->
                    pad(sb, indent + 1)
                    string(k.toString(), sb)
                    sb.append(": ")
                    write(value, sb, indent + 1)
                    if (i < entries.lastIndex) sb.append(',')
                    sb.append('\n')
                }
                pad(sb, indent)
                sb.append('}')
            }
            is Iterable<*> -> list(v.toList(), sb, indent)
            is Array<*> -> list(v.toList(), sb, indent)
            is Pair<*, *> -> list(listOf(v.first, v.second), sb, indent)
            else -> string(v.toString(), sb)
        }
    }

    private fun list(items: List<Any?>, sb: StringBuilder, indent: Int) {
        if (items.isEmpty()) {
            sb.append("[]")
            return
        }
        // Короткие списки простых значений — в строку: так отчёт читается глазами.
        if (items.size <= 8 && items.all { it == null || it is Number || it is Boolean || (it is String && it.length < 40) }) {
            sb.append('[')
            items.forEachIndexed { i, it ->
                write(it, sb, indent)
                if (i < items.lastIndex) sb.append(", ")
            }
            sb.append(']')
            return
        }
        sb.append("[\n")
        items.forEachIndexed { i, it ->
            pad(sb, indent + 1)
            write(it, sb, indent + 1)
            if (i < items.lastIndex) sb.append(',')
            sb.append('\n')
        }
        pad(sb, indent)
        sb.append(']')
    }

    private fun pad(sb: StringBuilder, indent: Int) {
        repeat(indent) { sb.append("  ") }
    }

    private fun string(s: String, sb: StringBuilder) {
        sb.append('"')
        for (ch in s) {
            when {
                ch == '"' -> sb.append("\\\"")
                ch == '\\' -> sb.append("\\\\")
                ch == '\n' -> sb.append("\\n")
                ch == '\r' -> sb.append("\\r")
                ch == '\t' -> sb.append("\\t")
                ch < ' ' -> sb.append("\\u%04x".format(ch.code))
                else -> sb.append(ch)
            }
        }
        sb.append('"')
    }
}

/** Вывод для человека; в режиме JSON молчит (в stdout — только отчёт). */
object Out {
    var enabled = true
    private val color = System.console() != null && System.getenv("NO_COLOR") == null

    fun line(s: String = "") {
        if (enabled) println(s)
    }

    fun title(s: String) = line("\n" + bold("▸ $s"))

    fun finding(f: Finding) {
        if (!enabled) return
        val mark = when (f.severity) {
            Severity.ERROR -> red("[ошибка]")
            Severity.WARNING -> yellow("[внимание]")
            Severity.INFO -> dim("[к сведению]")
        }
        println("  $mark ${bold(f.code)} ${f.message}")
        f.location?.let { println("      " + dim("где: $it")) }
        f.hint?.let { println("      " + dim("что делать: $it")) }
    }

    private fun paint(code: String, s: String) = if (color) "\u001b[${code}m$s\u001b[0m" else s
    fun red(s: String) = paint("31", s)
    fun green(s: String) = paint("32", s)
    fun yellow(s: String) = paint("33", s)
    fun dim(s: String) = paint("2", s)
    fun bold(s: String) = paint("1", s)
}

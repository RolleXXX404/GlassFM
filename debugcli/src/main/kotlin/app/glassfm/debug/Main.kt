package app.glassfm.debug

import kotlin.system.exitProcess

const val VERSION = "0.6.0"

/**
 * Отладочная утилита Glass FM.
 *
 * Приложение показывает итог операции, но не то, как движок к нему пришёл: что будет при
 * сбое посреди замены, совпадает ли нативный листинг с java.io, не выпускает ли архив файл
 * за папку. Утилита отвечает на это за минуту на хосте, без телефона и без сборки APK, —
 * на том же коде, что работает в приложении.
 */
fun main(argv: Array<String>) {
    val args = Args(argv.toList())
    val json = when {
        args.has("json") -> true
        args.has("pretty") -> false
        else -> System.console() == null
    }
    Out.enabled = !json
    val cmd = args.positional.firstOrNull()?.lowercase()
    if (cmd == null || cmd == "help" || args.has("help")) {
        usage()
        exitProcess(0)
    }
    val rest = args.positional.drop(1)
    val project = Project.locate()
    val report = Report((listOf(cmd) + rest).joinToString(" "))
    try {
        when (cmd) {
            "doctor" -> Doctor.run(report, project)
            "audit" -> Audit.run(report, project)
            "native" -> NativeCheck.run(report, project)
            "fuzz" -> Fuzz.run(report, project, args)
            "archives" -> ArchiveCheck.run(report, project)
            "test" -> Tests.run(report, project, args)
            "verify-release" -> Release.run(report, project, rest.firstOrNull())
            "run" -> {
                if (rest.firstOrNull() != "all") throw UsageError("Есть только «run all»")
                runAll(report, project, args)
            }
            "explain" -> {
                Catalog.explain(rest.firstOrNull())
                exitProcess(0)
            }
            "ls" -> Tools.ls(report, need(rest, 0, "папка"), args)
            "search" -> Tools.search(report, need(rest, 0, "папка"), rest.drop(1).joinToString(" "), args)
            "scan" -> Tools.scan(report, need(rest, 0, "папка"), args)
            "archive" -> Tools.archive(report, need(rest, 0, "архив"), rest.drop(1), args)
            "leftovers" -> Tools.leftovers(report, need(rest, 0, "папка"), args)
            "trash" -> Tools.trash(report, need(rest, 0, "корень тома"), args)
            "text" -> Tools.text(report, need(rest, 0, "файл"))
            "net" -> Net.run(report, need(rest, 0, "адрес сервера"), args)
            "lan" -> Lan.run(report, args)
            else -> throw UsageError("Неизвестная команда: $cmd. Список: glassfm-debug help")
        }
    } catch (e: UsageError) {
        System.err.println(e.message)
        exitProcess(2)
    }
    report.finish(project, json)
    exitProcess(report.exitCode)
}

private fun need(rest: List<String>, i: Int, what: String): String = rest.getOrNull(i) ?: throw UsageError("Не хватает аргумента: $what")

/** Всё, что не требует сети и устройства: окружение, правила, ядро, движок, архивы, по желанию — тесты. */
private fun runAll(report: Report, project: Project, args: Args) {
    Doctor.run(report, project)
    Audit.run(report, project)
    NativeCheck.run(report, project)
    Fuzz.run(report, project, args)
    ArchiveCheck.run(report, project)
    if (args.has("with-tests")) Tests.run(report, project, args)
}

/** --ключ значение, --ключ=значение, --флаг; остальное — позиционные. */
class Args(raw: List<String>) {
    val positional = ArrayList<String>()
    private val flags = HashMap<String, String?>()

    init {
        var i = 0
        while (i < raw.size) {
            val a = raw[i]
            if (a.startsWith("--") && a.length > 2) {
                val body = a.removePrefix("--")
                if ('=' in body) {
                    flags[body.substringBefore('=')] = body.substringAfter('=')
                    i++
                    continue
                }
                val next = raw.getOrNull(i + 1)
                if (body !in SWITCHES && next != null && !next.startsWith("--")) {
                    flags[body] = next
                    i += 2
                } else {
                    flags[body] = null
                    i++
                }
            } else {
                positional += a
                i++
            }
        }
    }

    fun has(key: String) = key in flags
    fun str(key: String): String? = flags[key]
    fun int(key: String, default: Int): Int = flags[key]?.toIntOrNull() ?: default
    fun long(key: String, default: Long): Long = flags[key]?.toLongOrNull() ?: default
    fun double(key: String, default: Double): Double = flags[key]?.toDoubleOrNull() ?: default

    private companion object {
        val SWITCHES = setOf("json", "pretty", "help", "clean", "contents", "hidden", "write", "with-tests", "keep", "verbose", "no-faults", "verify", "shares")
    }
}

private fun usage() {
    println(
        """
        glassfm-debug $VERSION — отладка Glass FM на хосте, без телефона и без APK

        Проверки (находки с кодами; отчёт — build/debugcli/last-report.json):
          doctor                     окружение: JDK, Rust, SDK/NDK, aapt2, память, диск, ядро для хоста
          audit                      правила проекта: слои модулей, импорты, цвета/значки, JNI-контракт,
                                     keep-правила R8, тексты ошибок по-русски, GlassIcons ↔ icons.py
          native                     Rust-ядро против Kotlin: листинг, поиск, анализ места, отмена, RAR
          fuzz [--seed N] [--rounds N] [--faults 0.15] [--no-faults] [--verify] [--keep]
                                     случайные операции движка со сбоями ввода-вывода: ничего не теряется,
                                     не остаётся мусора, «Отменить» возвращает как было
          archives                   все форматы туда и обратно, пароль ZIP, zip slip, RAR из testdata
          test [--only kotlin|rust] [--module :core:fs]   юнит-тесты Gradle и cargo → находки
          verify-release [apk]       готовый release-APK: ядро и экспорт JNI, имена после R8 (ядро, RAR,
                                     Shizuku), нет отладочного кода, не debuggable, чем подписан
          run all [--with-tests]     всё перечисленное подряд (кроме test — только с --with-tests)
          explain [КОД]              что значит код и что делать

        Инструменты:
          ls <папка>                 листинг, как его видит приложение (Rust-ядро)
          search <папка> <запрос> [--contents] [--hidden] [--limit N]
          scan <папка> [--top N]     анализ места
          archive <файл> [list|test|extract <куда>] [--password P]   в т.ч. RAR
          leftovers <папка> [--clean]   остатки прерванных операций (.glassfm-part/-old/-rename)
          trash <корень тома> [--clean]  корзина: записи, сироты, что восстановимо
          text <файл>                кодировка, BOM, переводы строк, точность сохранения без правок
          net <sftp|smb|ftp|ftps|dav|davs://[user@]host[:port]/путь> [--password P] [--write]
          lan [--interface wlan0 | --subnet 192.168.1.0/24] [--shares [--user U --password P]]
                                     поиск серверов в сети телефона (mDNS, порты, NetBIOS), общие папки SMB

        Общие флаги: --json (по умолчанию без терминала), --pretty.
        Коды выхода: 0 — чисто, 1 — ошибки, 2 — сбой утилиты/окружения, 3 — проверки пропущены.
        """.trimIndent(),
    )
}

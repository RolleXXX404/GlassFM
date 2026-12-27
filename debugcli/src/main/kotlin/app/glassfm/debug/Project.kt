package app.glassfm.debug

import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Корень проекта: из GLASSFM_ROOT (ставит лаунчер) или вверх от текущей папки. */
class Project(val root: File) {
    fun file(rel: String) = File(root, rel)

    val outDir: File get() = File(root, "build/debugcli")

    /** Модули из settings.gradle.kts: ":core:fs" → папка core/fs. */
    val modules: List<String> by lazy {
        val settings = file("settings.gradle.kts").takeIf { it.isFile }?.readText() ?: return@lazy emptyList()
        // В комментарии перед :debugcli есть скобки. Они не закрывают вызов include.
        val code = Regex("""(?s)/\*.*?\*/|//[^\r\n]*""").replace(settings, " ")
        val literal = Regex("\"(:[^\"]+)\"")
        Regex("""\binclude\s*\(([^)]*)\)""").findAll(code)
            .flatMap { literal.findAll(it.groupValues[1]) }
            .map { it.groupValues[1] }.distinct().toList()
    }

    fun dirOf(module: String): File = File(root, module.trim(':').replace(':', '/'))

    /** Свежая сборка ядра под хост: та, что грузит утилита. */
    val hostLib: File get() = file("native/fmnative/target/release/libfmnative.so")

    val isGlassFm: Boolean get() = file("settings.gradle.kts").isFile && file("native/fmnative").isDirectory

    companion object {
        fun locate(): Project {
            System.getenv("GLASSFM_ROOT")?.takeIf { it.isNotBlank() }?.let { return Project(File(it).absoluteFile) }
            System.getProperty("glassfm.root")?.let { return Project(File(it).absoluteFile) }
            var d: File? = File("").absoluteFile
            while (d != null) {
                if (File(d, "settings.gradle.kts").isFile && File(d, "native/fmnative").isDirectory) return Project(d)
                d = d.parentFile
            }
            return Project(File("").absoluteFile)
        }
    }
}

class ProcResult(val exit: Int, val output: String, val timedOut: Boolean, val durationMs: Long) {
    val ok: Boolean get() = exit == 0 && !timedOut
}

/** Внешние программы — с таймаутом и захватом вывода; null — программы нет. */
object Proc {
    fun run(
        cmd: List<String>,
        dir: File? = null,
        timeoutS: Long = 120,
        env: Map<String, String> = emptyMap(),
        echo: Boolean = false,
    ): ProcResult? {
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        dir?.let { pb.directory(it) }
        pb.environment().putAll(env)
        val t0 = System.nanoTime()
        val p = try {
            pb.start()
        } catch (_: IOException) {
            return null
        }
        p.outputStream.close()
        val out = StringBuilder()
        val reader = thread(isDaemon = true) {
            p.inputStream.bufferedReader().forEachLine { line ->
                synchronized(out) { out.appendLine(line) }
                if (echo) System.err.println(line)
            }
        }
        val done = p.waitFor(timeoutS, TimeUnit.SECONDS)
        if (!done) {
            p.descendants().forEach { it.destroyForcibly() }
            p.destroyForcibly()
        }
        reader.join(3_000)
        val text = synchronized(out) { out.toString() }
        return ProcResult(if (done) p.exitValue() else -1, text, !done, (System.nanoTime() - t0) / 1_000_000)
    }

    fun which(name: String): File? =
        System.getenv("PATH").orEmpty().split(':').filter { it.isNotEmpty() }.map { File(it, name) }.firstOrNull { it.isFile && it.canExecute() }

    /** cargo: $CARGO, $CARGO_HOME/bin, ~/.cargo/bin или PATH. */
    fun cargo(): File? {
        System.getenv("CARGO")?.let { File(it) }?.takeIf { it.canExecute() }?.let { return it }
        val home = System.getenv("CARGO_HOME") ?: (System.getProperty("user.home") + "/.cargo")
        File(home, "bin/cargo").takeIf { it.canExecute() }?.let { return it }
        return which("cargo")
    }
}

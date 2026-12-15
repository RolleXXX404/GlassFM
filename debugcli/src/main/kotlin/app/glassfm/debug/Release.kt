package app.glassfm.debug

import app.glassfm.core.nativebridge.NativeBridge
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.Properties
import java.util.zip.ZipFile

/**
 * Проверка готового release-APK: то, что ломается только после R8 и упаковки и чего не видно
 * в debug-сборке. Ядро на месте и экспортирует всё, что объявляет Kotlin; R8 не переименовал
 * native-методы, приёмник RAR и сервис Shizuku (их находят по имени); отладочного кода
 * (debugcli, тесты) в APK нет; сборка не debuggable; чем подписана.
 */
object Release {
    private const val DEFAULT_APK = "app/build/outputs/apk/release/app-release.apk"
    private const val MAPPING = "app/build/outputs/mapping/release/mapping.txt"
    private val SYSTEM_LIBS = setOf("libc.so", "libdl.so", "libm.so", "liblog.so", "libandroid.so", "libz.so")

    fun run(report: Report, project: Project, apkPath: String?) {
        val apk = (apkPath?.let(::File) ?: project.file(DEFAULT_APK)).absoluteFile
        if (!apk.isFile) {
            report.check("release.apk", "Release-APK") { c ->
                c.error("REL-001", "Нет ${apk.path}", hint = "./gradlew :app:assembleRelease")
            }
            return
        }
        val mapping = project.file(MAPPING).takeIf { it.isFile && it.lastModified() >= apk.lastModified() - 600_000 }
        val work = Files.createTempDirectory("glassfm-release").toFile()
        try {
            ZipFile(apk).use { zip ->
                report.check("release.apk", "Release-APK: состав, манифест, подпись") { c -> contents(c, project, apk, zip) }
                report.check("release.native", "Ядро в APK: экспорт JNI и зависимости") { c -> native(c, zip, work) }
                report.check("release.r8", "R8: имена, которые ищут ядро и Shizuku; нет отладочного кода") { c -> r8(c, zip, mapping) }
            }
        } finally {
            work.deleteRecursively()
        }
    }

    private fun sdk(project: Project): File? {
        val local = project.file("local.properties").takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use { load(it) } }.getProperty("sdk.dir") }
        return listOfNotNull(local, System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT")).map(::File).firstOrNull { it.isDirectory }
    }

    private fun buildTool(project: Project, name: String): File? =
        sdk(project)?.let { File(it, "build-tools") }?.listFiles()?.sortedByDescending { it.name }?.map { File(it, name) }?.firstOrNull { it.canExecute() }

    private fun contents(c: Check, project: Project, apk: File, zip: ZipFile) {
        c.details["apk"] = apk.path
        c.details["size_mb"] = "%.1f".format(apk.length() / 1048576.0)
        val names = zip.entries().asSequence().map { it.name }.toList()
        val dex = names.filter { Regex("classes\\d*\\.dex").matches(it) }
        c.details["dex_files"] = dex.size
        if (names.none { it.matches(Regex("lib/[^/]+/libfmnative\\.so")) }) c.error("REL-002", "В APK нет libfmnative.so — ядро, поиск и RAR не заработают")
        names.filter { it.startsWith("testdata/") || it.endsWith(".rar") }.take(5).forEach { c.error("REL-003", "Тестовые данные в APK: $it") }
        c.details["abis"] = names.mapNotNull { Regex("lib/([^/]+)/libfmnative\\.so").find(it)?.groupValues?.get(1) }

        val aapt2 = buildTool(project, "aapt2")
        val badging = aapt2?.let { Proc.run(listOf(it.path, "dump", "badging", apk.path), timeoutS = 60) }
        if (badging != null && badging.ok) {
            val out = badging.output
            Regex("package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'").find(out)?.let { m ->
                c.details["package"] = m.groupValues[1]
                c.details["version"] = "${m.groupValues[3]} (${m.groupValues[2]})"
            }
            Regex("application-label:'([^']+)'").find(out)?.let { c.details["label"] = it.groupValues[1] }
            Regex("minSdkVersion:'(\\d+)'").find(out)?.let { c.details["min_sdk"] = it.groupValues[1] }
            Regex("targetSdkVersion:'(\\d+)'").find(out)?.let { c.details["target_sdk"] = it.groupValues[1] }
            if ("application-debuggable" in out) c.error("REL-004", "Release-сборка помечена debuggable")
        } else {
            c.info("REL-004", "aapt2 недоступен — манифест не проверен")
        }

        val signer = buildTool(project, "apksigner")
        val certs = signer?.let { Proc.run(listOf(it.path, "verify", "--print-certs", apk.path), timeoutS = 120) }
        when {
            certs == null -> c.info("REL-005", "apksigner недоступен — подпись не проверена")
            !certs.ok -> c.error("REL-005", "Подпись не проходит проверку: ${certs.output.lines().firstOrNull { it.isNotBlank() }}")
            else -> {
                val dn = Regex("certificate DN: (.+)").find(certs.output)?.groupValues?.get(1)?.trim()
                c.details["signer"] = dn
                if (dn != null && "CN=Android Debug" in dn) {
                    c.warn("REL-005", "Подписан отладочным ключом: ставится и обновляется на этом компьютере, но для публикации нужен свой ключ")
                }
            }
        }
    }

    private fun native(c: Check, zip: ZipFile, work: File) {
        val entry = zip.getEntry("lib/arm64-v8a/libfmnative.so") ?: zip.entries().asSequence().firstOrNull { it.name.endsWith("/libfmnative.so") }
        if (entry == null) {
            c.skip("В APK нет libfmnative.so (см. REL-002)")
            return
        }
        val so = File(work, "libfmnative.so")
        zip.getInputStream(entry).use { input -> so.outputStream().use { input.copyTo(it) } }
        c.details["library"] = entry.name
        c.details["library_kb"] = so.length() / 1024
        val declared = NativeBridge::class.java.declaredMethods.filter { java.lang.reflect.Modifier.isNative(it.modifiers) }.map { it.name }.toSortedSet()
        val nm = Proc.which("nm") ?: Proc.which("llvm-nm")
        val symbols = nm?.let { Proc.run(listOf(it.path, "-D", "--defined-only", so.path), timeoutS = 60) }
        if (symbols == null || !symbols.ok) {
            c.info("REL-006", "nm недоступен — экспорт не проверен")
        } else {
            val exported = Regex("Java_app_glassfm_core_nativebridge_NativeBridge_(\\w+)").findAll(symbols.output).map { it.groupValues[1] }.toSortedSet()
            (declared - exported).forEach { c.error("REL-006", "В ядре APK нет $it — вызов упадёт с UnsatisfiedLinkError") }
            c.details["jni_exports"] = exported.size
        }
        val readelf = Proc.which("readelf") ?: Proc.which("llvm-readelf")
        // Android 15+ на устройствах с 16-КБ страницами не загрузит .so, выровненную на 4 КБ.
        // 16-КБ страницы бывают только у 64-битных ABI: сборка под armeabi-v7a (32-битный ТВ) их не встретит.
        val segments = readelf?.let { Proc.run(listOf(it.path, "-lW", so.path), timeoutS = 60) }
        if (segments != null && segments.ok) {
            val aligns = segments.output.lines().filter { it.trim().startsWith("LOAD") }.mapNotNull { it.trim().split(Regex("\\s+")).lastOrNull()?.removePrefix("0x")?.toLongOrNull(16) }
            c.details["load_align"] = aligns.distinct().map { "0x" + it.toString(16) }
            val bits64 = entry.name.startsWith("lib/arm64-v8a/") || entry.name.startsWith("lib/x86_64/")
            if (bits64 && aligns.any { it < 0x4000 }) c.error("REL-010", "Сегменты LOAD выровнены на ${aligns.minOrNull()?.let { "0x" + it.toString(16) }} — на устройствах с 16-КБ страницами ядро не загрузится")
        }
        val dynamic = readelf?.let { Proc.run(listOf(it.path, "-d", so.path), timeoutS = 60) }
        if (dynamic != null && dynamic.ok) {
            val needed = Regex("\\(NEEDED\\)\\s+Shared library: \\[([^]]+)]").findAll(dynamic.output).map { it.groupValues[1] }.toList()
            c.details["needed"] = needed
            (needed - SYSTEM_LIBS).forEach { lib ->
                val packaged = zip.entries().asSequence().any { it.name.endsWith("/$lib") }
                if (!packaged) c.error("REL-007", "Ядро требует $lib, а в APK и в системе её нет — библиотека не загрузится")
            }
        }
    }

    private fun r8(c: Check, zip: ZipFile, mapping: File?) {
        val strings = HashSet<String>()
        zip.entries().asSequence().filter { Regex("classes\\d*\\.dex").matches(it.name) }.forEach { e ->
            strings += dexStrings(zip.getInputStream(e).use { it.readBytes() })
        }
        c.details["dex_strings"] = strings.size
        val required = listOf(
            "Lapp/glassfm/core/nativebridge/NativeBridge;" to "мост к ядру",
            "Lapp/glassfm/core/nativebridge/RarSink;" to "приёмник данных RAR",
            "Lapp/glassfm/core/shizuku/ShizukuFileService;" to "сервис Shizuku",
        )
        required.forEach { (type, what) -> if (type !in strings) c.error("REL-008", "Класс ${type.trim('L', ';').replace('/', '.')} ($what) переименован или удалён R8") }
        val natives = NativeBridge::class.java.declaredMethods.filter { java.lang.reflect.Modifier.isNative(it.modifiers) }.map { it.name }
        natives.filter { it !in strings }.forEach { c.error("REL-008", "Метода $it нет в dex под своим именем — ядро его не найдёт") }
        strings.filter { it.startsWith("Lapp/glassfm/debug/") }.take(3).forEach { c.error("REL-009", "Отладочный код в APK: $it") }
        strings.filter { it.startsWith("Lorg/junit/") || it.startsWith("Lkotlinx/coroutines/test/") }.take(3).forEach { c.error("REL-009", "Тестовые библиотеки в APK: $it") }

        // Точнее — по выходу R8. В mapping.txt член попадает, только если переименован или у него
        // есть строки кода (native-методов и методов интерфейса там нет, если имя не менялось);
        // удалённое R8 перечисляет в usage.txt. Значит: не переименован и не удалён — на месте.
        val usage = mapping?.let { File(it.parentFile, "usage.txt") }?.takeIf { it.isFile }
        if (mapping == null || usage == null) {
            c.info("REL-008", "Нет свежих mapping.txt/usage.txt — имена членов проверены только по строкам dex")
            return
        }
        val classes = parseMapping(mapping)
        val removed = parseUsage(usage)
        fun check(cls: String, method: String?, what: String) {
            val renamedClass = classes[cls]?.renamed
            when {
                cls in removed.first -> c.error("REL-008", "$cls удалён R8 ($what)")
                renamedClass == null -> c.error("REL-008", "$cls нет в выходе R8 ($what)")
                renamedClass != cls -> c.error("REL-008", "$cls переименован в $renamedClass ($what)")
                method != null -> {
                    val call = Regex("[ .]${Regex.escape(method)}\\(")
                    val renamed = classes[cls]?.members?.entries?.firstOrNull { (sig, to) -> call.containsMatchIn(" $sig") && to != method }
                    if (renamed != null) c.error("REL-008", "$cls.$method переименован в ${renamed.value} ($what)")
                    if (removed.second[cls].orEmpty().any { call.containsMatchIn(" $it") }) c.error("REL-008", "$cls.$method удалён R8 ($what)")
                }
            }
        }
        natives.forEach { check("app.glassfm.core.nativebridge.NativeBridge", it, "JNI ищет по имени") }
        check("app.glassfm.core.nativebridge.RarSink", "write", "вызывается из Rust по имени")
        check("app.glassfm.core.shizuku.ShizukuFileService", "<init>", "Shizuku создаёт по имени класса")
        c.details["mapping_classes"] = classes.size
        c.details["removed_classes"] = removed.first.size
    }

    /** usage.txt R8: класс без «:» — удалён целиком; «Класс:» и ниже с отступом — удалённые члены. */
    private fun parseUsage(file: File): Pair<Set<String>, Map<String, List<String>>> {
        val classes = HashSet<String>()
        val members = HashMap<String, MutableList<String>>()
        var current: String? = null
        file.forEachLine { line ->
            when {
                line.isBlank() -> Unit
                !line.startsWith(" ") && line.endsWith(":") -> current = line.removeSuffix(":")
                !line.startsWith(" ") -> {
                    classes += line.trim()
                    current = null
                }
                else -> current?.let { members.getOrPut(it) { ArrayList() } += line.trim() }
            }
        }
        return classes to members
    }

    private class Mapped(val renamed: String, val members: MutableMap<String, String>)

    /** mapping.txt R8: «a.B -> c.d:» и строки членов «    тип имя(параметры) -> новое». */
    private fun parseMapping(file: File): Map<String, Mapped> {
        val out = HashMap<String, Mapped>()
        var current: Mapped? = null
        file.forEachLine { line ->
            if (line.startsWith("#") || line.isBlank()) return@forEachLine
            if (!line.startsWith(" ")) {
                val m = Regex("^(\\S+) -> (\\S+):$").find(line)
                current = m?.let { Mapped(it.groupValues[2], HashMap()).also { mapped -> out[it.groupValues[1]] = mapped } }
            } else {
                val m = Regex("^\\s+(?:\\d+:\\d+:)?(.+?)(?::\\d+(?::\\d+)?)? -> (\\S+)$").find(line) ?: return@forEachLine
                current?.members?.put(m.groupValues[1].trim(), m.groupValues[2])
            }
        }
        return out
    }

    /** Таблица строк DEX (string_ids → MUTF-8): имена классов, методов, полей. */
    fun dexStrings(bytes: ByteArray): List<String> {
        if (bytes.size < 0x70 || String(bytes, 0, 3, Charsets.US_ASCII) != "dex") return emptyList()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = b.getInt(0x38)
        val offsets = b.getInt(0x3C)
        val out = ArrayList<String>(count)
        for (i in 0 until count) {
            var p = b.getInt(offsets + i * 4)
            // uleb128: длина в UTF-16 — пропускаем.
            while (bytes[p].toInt() and 0x80 != 0) p++
            p++
            var end = p
            while (end < bytes.size && bytes[end] != 0.toByte()) end++
            out += String(bytes, p, end - p, Charsets.UTF_8)
        }
        return out
    }
}

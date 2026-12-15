package app.glassfm.debug

import app.glassfm.core.nativebridge.NativeBridge
import java.io.File
import java.util.Properties

/** Окружение сборки и самой утилиты. Каждая проблема — с командой, которая её исправляет. */
object Doctor {
    private const val NDK = "29.0.14206865"

    fun run(report: Report, project: Project) = report.check("doctor", "Окружение") { c ->
        val jdk = System.getProperty("java.specification.version").orEmpty()
        c.details["jdk"] = System.getProperty("java.version")
        c.details["os"] = System.getProperty("os.name") + " " + System.getProperty("os.arch")
        if ((jdk.substringBefore('.').toIntOrNull() ?: 0) < 17) c.error("ENV-001", "JDK $jdk: нужен 17 или новее")

        val jnu = System.getProperty("sun.jnu.encoding").orEmpty()
        c.details["file_name_encoding"] = jnu
        if (!jnu.equals("UTF-8", ignoreCase = true)) c.warn("ENV-013", "Имена файлов JVM декодирует как $jnu")

        if (!project.isGlassFm) {
            c.warn("ENV-012", "Корень проекта не найден (нет settings.gradle.kts и native/fmnative рядом с ${project.root})", hint = "Запускайте из проекта или через tools/glassfm-debug")
            return@check
        }
        c.details["project"] = project.root.path
        if (!project.file("gradlew").canExecute()) c.error("ENV-012", "gradlew нет или он не исполняемый")

        cargo(c)
        sdk(c, project)

        // Память и диск: на телефоне сборка упирается в них раньше всего.
        meminfo()?.let { (total, available) ->
            c.details["memory_mb"] = mapOf("total" to total / 1024, "available" to available / 1024)
            if (available < 1_500_000) c.warn("ENV-008", "Свободно памяти ${available / 1024} МБ из ${total / 1024}")
        }
        val free = project.root.usableSpace
        c.details["disk_free_mb"] = free shr 20
        if (free < 2L shl 30) c.warn("ENV-009", "Свободно на диске ${free shr 20} МБ")

        hostLib(c, project)
    }

    private fun cargo(c: Check) {
        val cargo = Proc.cargo()
        if (cargo == null) {
            c.warn("ENV-002", "cargo не найден")
            return
        }
        Proc.run(listOf(cargo.path, "--version"), timeoutS = 30)?.takeIf { it.ok }?.let { c.details["cargo"] = it.output.trim() }
        val rustup = File(cargo.parentFile, "rustup").takeIf { it.canExecute() } ?: Proc.which("rustup")
        if (rustup != null) {
            val targets = Proc.run(listOf(rustup.path, "target", "list", "--installed"), timeoutS = 60)
            if (targets != null && targets.ok) {
                c.details["rust_targets"] = targets.output.lines().filter { it.isNotBlank() }
                if ("aarch64-linux-android" !in targets.output) c.warn("ENV-003", "Цель aarch64-linux-android не установлена")
            }
        }
        val ndk = Proc.run(listOf(cargo.path, "ndk", "--version"), timeoutS = 30)
        if (ndk == null || !ndk.ok) c.warn("ENV-004", "cargo ndk недоступен") else c.details["cargo_ndk"] = ndk.output.trim().lines().firstOrNull()
    }

    private fun sdk(c: Check, project: Project) {
        val local = project.file("local.properties").takeIf { it.isFile }?.let { f -> Properties().apply { f.inputStream().use { load(it) } }.getProperty("sdk.dir") }
        val sdk = listOfNotNull(local, System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT")).map(::File).firstOrNull { it.isDirectory }
        if (sdk == null) {
            c.warn("ENV-005", "Android SDK не найден")
            return
        }
        c.details["android_sdk"] = sdk.path
        if (!File(sdk, "ndk/$NDK").isDirectory) c.warn("ENV-006", "Нет NDK $NDK в $sdk/ndk")
        val arch = System.getProperty("os.arch")
        if (arch == "aarch64" || arch == "arm64") {
            val props = File(System.getProperty("user.home"), ".gradle/gradle.properties")
            val text = props.takeIf { it.isFile }?.readText().orEmpty()
            val override = Regex("android\\.aapt2FromMavenOverride\\s*=\\s*(\\S+)").find(text)?.groupValues?.get(1)
            when {
                override == null -> c.warn("ENV-007", "aapt2 не подменён в ${props.path}")
                !File(override).canExecute() -> c.warn("ENV-007", "aapt2 из ${props.path} не найден: $override")
                else -> c.details["aapt2"] = override
            }
        }
    }

    private fun hostLib(c: Check, project: Project) {
        val lib = project.hostLib
        c.details["host_lib"] = lib.path
        c.details["java_library_path"] = System.getProperty("java.library.path")
        if (!lib.isFile) {
            c.warn("ENV-010", "Нет ${project.root.toPath().relativize(lib.toPath())}")
            return
        }
        val newest = project.file("native/fmnative/src").walkTopDown().filter { it.isFile }.maxOfOrNull { it.lastModified() } ?: 0
        val manifests = listOf("Cargo.toml", "Cargo.lock", "build.rs").map { project.file("native/fmnative/$it").lastModified() }.maxOrNull() ?: 0
        if (maxOf(newest, manifests) > lib.lastModified()) c.warn("ENV-011", "Исходники Rust новее ${lib.name}")
        if (!NativeBridge.isLoaded) {
            c.warn("ENV-010", "${lib.name} есть, но в JVM не загрузилась (java.library.path=${System.getProperty("java.library.path")})")
        } else {
            c.details["native_loaded"] = true
        }
    }

    /** (всего, доступно) в КБ из /proc/meminfo. */
    private fun meminfo(): Pair<Long, Long>? = runCatching {
        val lines = File("/proc/meminfo").readLines()
        fun field(name: String) = lines.first { it.startsWith("$name:") }.filter(Char::isDigit).toLong()
        field("MemTotal") to field("MemAvailable")
    }.getOrNull()
}

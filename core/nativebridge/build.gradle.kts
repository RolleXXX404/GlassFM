import com.android.build.api.variant.LibraryVariant

plugins {
    alias(libs.plugins.android.library)
}

/*
 * Сборка нативного ядра встроена в граф Gradle:
 *
 *   cargoBuild<Variant>   cargo ndk → build/generated/.../jniLibs/<abi>/libfmnative.so
 *
 * Каталог подключается через Variant API (addGeneratedSourceDirectory), поэтому
 * merge*JniLibFolders сам знает, какая задача его производит. Готовая .so в репозитории
 * больше не лежит: она всегда собрана из текущего lib.rs.
 */

val ndkVersionPinned = "29.0.14206865"
val rustDir: Directory = rootProject.layout.projectDirectory.dir("native/fmnative")
val cargoHome = providers.environmentVariable("CARGO_HOME")
    .orElse(providers.systemProperty("user.home").map { "$it/.cargo" })
val cargoExe = providers.environmentVariable("CARGO").orElse(cargoHome.map { "$it/bin/cargo" })
val fullAbi = providers.gradleProperty("fullAbi").map { it.toBoolean() }.getOrElse(false)
// -Pabis=armeabi-v7a — сборка под конкретное устройство (32-битный ТВ); важнее fullAbi.
val abis = providers.gradleProperty("abis").orNull
    ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)?.takeIf { it.isNotEmpty() }
    ?: if (fullAbi) listOf("arm64-v8a", "armeabi-v7a", "x86_64") else listOf("arm64-v8a")
// Опечатка дала бы APK без ядра (молча сработал бы запасной путь на Kotlin) — лучше упасть сразу.
require(abis.all { it in setOf("arm64-v8a", "armeabi-v7a", "x86_64", "x86") }) { "Неизвестный ABI в -Pabis: $abis" }
val minSdkLevel = 30

android {
    namespace = "app.glassfm.core.nativebridge"
    // Иначе AGP скачает собственный NDK — а он только под x86_64.
    ndkVersion = ndkVersionPinned
    defaultConfig {
        consumerProguardFiles("consumer-rules.pro")
        ndk { abiFilters += abis }
    }
}

/** cargo ndk для всех нужных ABI. */
abstract class CargoNdkTask : Exec() {
    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty
}

val ndkDir = androidComponents.sdkComponents.sdkDirectory.map { it.dir("ndk/$ndkVersionPinned") }
val pathWithCargo = cargoHome.map { "$it/bin:" + (System.getenv("PATH") ?: "/usr/bin:/bin") }

androidComponents.onVariants { variant: LibraryVariant ->
    val suffix = variant.name.replaceFirstChar { it.uppercase() }

    val cargoTask = tasks.register<CargoNdkTask>("cargoBuild$suffix") {
        group = "rust"
        description = "Собирает libfmnative.so для ${abis.joinToString()}"
        workingDir(rustDir.asFile)
        inputs.dir(rustDir.dir("src")).withPropertyName("src").withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.files(rustDir.file("Cargo.toml"), rustDir.file("Cargo.lock"), rustDir.file("build.rs"))
            .withPropertyName("manifests").withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("abis", abis)
        environment("ANDROID_NDK_HOME", ndkDir.get().asFile.absolutePath)
        environment("PATH", pathWithCargo.get())
        executable(cargoExe.get())
        // Только локальные значения: лямбда сериализуется в configuration cache
        // и не должна ссылаться на объект скрипта.
        val out = outputDir
        val abiList = abis.toList()
        val platform = minSdkLevel.toString()
        argumentProviders.add(CommandLineArgumentProvider {
            listOf("ndk") +
                abiList.flatMap { listOf("-t", it) } +
                listOf("--platform", platform, "-o", out.get().asFile.absolutePath, "build", "--release", "--locked")
        })
    }

    variant.sources.jniLibs?.addGeneratedSourceDirectory(cargoTask, CargoNdkTask::outputDir)
}

/*
 * JVM-тесты моста: то же ядро, собранное под хост (cargo build --release), грузится через
 * java.library.path. Так проверяются разбор ответов, RAR через JNI и отмена — без устройства.
 */
val hostLibDir = rustDir.dir("target/release")
val cargoBuildHost = tasks.register<Exec>("cargoBuildHost") {
    group = "rust"
    description = "Собирает libfmnative.so для хоста (JVM-тесты, debugcli)"
    workingDir(rustDir.asFile)
    inputs.dir(rustDir.dir("src")).withPropertyName("src").withPathSensitivity(PathSensitivity.RELATIVE)
    inputs.files(rustDir.file("Cargo.toml"), rustDir.file("Cargo.lock"), rustDir.file("build.rs"))
        .withPropertyName("manifests").withPathSensitivity(PathSensitivity.RELATIVE)
    outputs.file(hostLibDir.file("libfmnative.so"))
    environment("PATH", pathWithCargo.get())
    executable(cargoExe.get())
    args("build", "--release", "--locked")
}

tasks.withType<Test>().configureEach {
    dependsOn(cargoBuildHost)
    inputs.file(hostLibDir.file("libfmnative.so")).withPropertyName("hostLib").withPathSensitivity(PathSensitivity.NONE)
    systemProperty("java.library.path", hostLibDir.asFile.absolutePath)
    systemProperty("rar.testdata", rustDir.dir("testdata/rar").asFile.absolutePath)
}

dependencies {
    api(project(":core:fs"))
    implementation(project(":core:archive"))
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

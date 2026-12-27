/*
 * debugcli — отладочная утилита Glass FM: «глаза» агента и разработчика после каждой правки.
 *
 * Не входит в приложение и ни в один APK: отдельный модуль под обычную JVM хоста (proot).
 * Проверяет тот же код, что работает на телефоне, а не его копию:
 *   - :core:model, :core:fs, :core:archive, :core:network — зависимостями;
 *   - мост к Rust (:core:nativebridge — Android-модуль, но без Android-кода) и файловая часть
 *     редактора — исходниками напрямую;
 *   - нативное ядро — libfmnative.so, собранная под хост (:core:nativebridge:cargoBuildHost).
 *
 * Запуск — tools/glassfm-debug (сам пересобирает утилиту, когда исходники новее).
 */
plugins {
    // Без версии: Kotlin уже на пути сборки (его приносит AGP).
    id("org.jetbrains.kotlin.jvm")
    application
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass.set("app.glassfm.debug.MainKt")
    applicationName = "glassfm-debug"
    // Вывод по-русски: без явной кодировки JVM берёт системную, а в контейнере она ASCII.
    applicationDefaultJvmArgs = listOf("-Dfile.encoding=UTF-8", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Xss4m")
}

val bridgeSrc = rootProject.layout.projectDirectory.dir("core/nativebridge/src/main/kotlin")
val editorSrc = rootProject.layout.projectDirectory.dir("feature/editor/src/main/kotlin")

sourceSets {
    main {
        kotlin.srcDirs(bridgeSrc, editorSrc)
        // Новые компоненты Compose не должны становиться исходниками консольной утилиты.
        kotlin.exclude {
            !it.isDirectory && it.path.startsWith("app/glassfm/feature/editor/") &&
                it.name != "EditorFiles.kt" && it.name != "TextCodec.kt"
        }
    }
}

dependencies {
    implementation(project(":core:fs"))
    implementation(project(":core:archive"))
    implementation(project(":core:network"))
    implementation(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
}

val hostLib = rootProject.layout.projectDirectory.dir("native/fmnative/target/release")

tasks.named<JavaExec>("run") {
    dependsOn(":core:nativebridge:cargoBuildHost")
    workingDir = rootProject.projectDir
    systemProperty("java.library.path", hostLib.asFile.absolutePath)
    // Имена файлов и аргументы JVM декодирует системной локалью — в контейнере она пустая.
    environment("LANG", "C.UTF-8")
    environment("LC_ALL", "C.UTF-8")
    environment("GLASSFM_ROOT", rootProject.projectDir.absolutePath)
    standardInput = System.`in`
}

tasks.withType<Test>().configureEach {
    dependsOn(":core:nativebridge:cargoBuildHost")
    systemProperty("java.library.path", hostLib.asFile.absolutePath)
    systemProperty("glassfm.root", rootProject.projectDir.absolutePath)
    environment("LANG", "C.UTF-8")
    environment("LC_ALL", "C.UTF-8")
}

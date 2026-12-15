plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

/*
 * Архивы на JVM, без нативного кода: commons-compress (7z, tar, gz, bz2, xz),
 * xz (LZMA/LZMA2 для 7z и .xz), zip4j (ZIP с паролем — AES и ZipCrypto).
 * Обычные ZIP читает commons-compress: он отдаёт сырые байты имён, и по ним видно,
 * UTF-8 это или CP866 из «Сжатой папки» Windows.
 */
dependencies {
    api(project(":core:fs"))
    implementation(libs.commons.compress)
    implementation(libs.xz)
    implementation(libs.zip4j)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

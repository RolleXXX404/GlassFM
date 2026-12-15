plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

/*
 * Сетевые папки — те же Vfs, что и локальные: SFTP (sshj), SMB 2/3 (smbj), FTP/FTPS (commons-net),
 * WebDAV (OkHttp: Яндекс.Диск, Nextcloud, NAS).
 * Копирование, корзина (её нет — спросим про безвозвратное удаление), архивы и редактор
 * работают через них без особых случаев. Тесты поднимают настоящие серверы на localhost:
 * SFTP — Apache MINA SSHD, FTP — Apache FtpServer.
 */
dependencies {
    api(project(":core:fs"))
    implementation(libs.sshj)
    implementation(libs.smbj)
    implementation(libs.commons.net)
    // WebDAV: нужны методы PROPFIND/MKCOL/MOVE, которых нет у HttpURLConnection.
    implementation(libs.okhttp)
    // Полный BouncyCastle: урезанный «BC» из Android не умеет ed25519/x25519 для SSH.
    implementation(libs.bcprov)
    implementation(libs.bcpkix)
    runtimeOnly(libs.slf4j.nop)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.sshd.core)
    testImplementation(libs.sshd.sftp)
    testImplementation(libs.ftpserver.core)
}

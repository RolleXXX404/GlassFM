plugins {
    // Без версии: Kotlin уже на пути сборки (buildscript в корне),
    // второй раз указывать версию Gradle не даёт.
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    testImplementation(libs.junit)
}

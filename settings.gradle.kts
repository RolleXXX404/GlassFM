pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "GlassFM"
include(
    ":app",
    ":core:model",
    ":core:fs",
    ":core:archive",
    ":core:network",
    ":core:designsystem",
    ":core:media",
    ":core:nativebridge",
    ":core:shizuku",
    ":feature:browser",
    ":feature:analytics",
    ":feature:editor",
    ":feature:viewer",
    ":feature:settings",
    // Отладочная утилита для JVM хоста; в APK не входит (см. debugcli/build.gradle.kts).
    ":debugcli",
)

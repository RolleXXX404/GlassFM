plugins {
    alias(libs.plugins.android.application)
    // Kotlin компилирует сам AGP 9, но Compose-компилятор подключается отдельно.
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "app.glassfm"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    // Иначе AGP попытается скачать свой NDK (только x86_64) для strip нативных библиотек.
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "app.glassfm"
        minSdk = 30
        targetSdk = 37
        versionCode = 6
        versionName = "0.6.0"

        // Набор ABI обязан совпадать с тем, под который собрано Rust-ядро (:core:nativebridge).
        val fullAbi = providers.gradleProperty("fullAbi").map { it.toBoolean() }.getOrElse(false)
        val abis = providers.gradleProperty("abis").orNull
            ?.split(',')?.map(String::trim)?.filter(String::isNotEmpty)?.takeIf { it.isNotEmpty() }
        ndk {
            abiFilters += abis ?: if (fullAbi) listOf("arm64-v8a", "armeabi-v7a", "x86_64") else listOf("arm64-v8a")
        }
    }

    buildTypes {
        debug {
            // Отладочная и релизная сборки ставятся рядом, не затирая друг друга.
            applicationIdSuffix = ".debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Для установки без своего ключа: подпись отладочным. Для публикации замените.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        resources {
            // Лицензии и OSGi-манифесты библиотек (BouncyCastle, sshj, smbj, commons) совпадают по путям.
            excludes += setOf(
                "META-INF/LICENSE*",
                "META-INF/NOTICE*",
                "META-INF/DEPENDENCIES",
                "META-INF/INDEX.LIST",
                "META-INF/versions/*/OSGI-INF/MANIFEST.MF",
                "OSGI-INF/**",
            )
        }
    }
    buildFeatures {
        compose = true
        // Имя приложения задаётся по типу сборки: отладочную видно на рабочем столе сразу.
        resValues = true
    }
    buildTypes.getByName("debug").resValue("string", "app_name", "Glass FM β")
    buildTypes.getByName("release").resValue("string", "app_name", "Glass FM")
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:fs"))
    implementation(project(":core:archive"))
    implementation(project(":core:network"))
    implementation(project(":core:designsystem"))
    implementation(project(":core:media"))
    implementation(project(":core:nativebridge"))
    implementation(project(":core:shizuku"))
    implementation(project(":feature:browser"))
    implementation(project(":feature:analytics"))
    implementation(project(":feature:editor"))
    implementation(project(":feature:settings"))
    implementation(project(":feature:viewer"))

    implementation(libs.androidx.datastore.preferences)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.junit)
}

plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "app.glassfm.core.shizuku"
    buildFeatures { aidl = true }
    defaultConfig { consumerProguardFiles("consumer-rules.pro") }
}

dependencies {
    api(project(":core:fs"))
    implementation(libs.kotlinx.coroutines.android)
    api(libs.shizuku.api)
    implementation(libs.shizuku.provider)
}

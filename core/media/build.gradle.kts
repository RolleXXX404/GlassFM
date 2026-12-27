plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

/** Всё, что требует Android: миниатюры, медиатека, тома, наблюдение за папками, MIME. */
android { namespace = "app.glassfm.core.media" }

dependencies {
    api(project(":core:fs"))
    implementation(project(":core:designsystem"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.kotlinx.coroutines.android)
    testImplementation(libs.junit)
}

plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "app.glassfm.feature.viewer" }

/*
 * Встроенный просмотр: фото (масштаб, листание, детали в полном разрешении), видео и музыка
 * (MediaPlayer), PDF (PdfRenderer). Экраны — чистые функции состояния (их компилирует стенд);
 * всё, что от Android (декодеры, плеер, PDF), — в пакете android.
 */
dependencies {
    api(project(":core:fs"))
    implementation(project(":core:designsystem"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

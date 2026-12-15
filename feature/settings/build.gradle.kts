plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android { namespace = "app.glassfm.feature.settings" }

dependencies {
    implementation(project(":core:designsystem"))
}

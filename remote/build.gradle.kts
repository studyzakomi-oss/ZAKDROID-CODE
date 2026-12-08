plugins {
    alias(libs.plugins.zakdroid.android.library)
    alias(libs.plugins.zakdroid.hilt)
}

android {
    namespace = "tech.zakomi.zakdroid.remote"
}

// Remote Control: mirrors the terminal of a Run session to a second device (see docs/REMOTE_CONTROL.md).
// Depends on :terminal only; nothing from :runtime. The screens live in :app.
dependencies {
    api(project(":terminal"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    // QR code generation. Apache-2.0.
    implementation(libs.zxing.core)

    testImplementation(libs.junit)
}

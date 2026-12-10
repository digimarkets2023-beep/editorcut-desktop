plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.license.report) apply false
}

// One group for all our modules, so the licence gate skips our own code.
allprojects {
    group = "app.editorcut.desktop"
}

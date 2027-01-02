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

// A test that hangs ends after 10 minutes instead of holding up a build for hours; on GitHub the log names it.
subprojects {
    tasks.withType<Test>().configureEach {
        timeout.set(java.time.Duration.ofMinutes(10))
        if (System.getenv("CI") != null) testLogging { events("started", "failed") }
    }
}

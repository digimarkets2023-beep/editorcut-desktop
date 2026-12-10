plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        getByName("desktopMain") {
            dependencies {
                api(libs.kotlinx.coroutines.swing)
                implementation(libs.kotlinx.serialization.json)
                implementation(libs.jna)
                implementation(libs.commons.compress)
            }
        }
        getByName("desktopTest") {
            dependencies {
                implementation(kotlin("test"))
                implementation(libs.kotlinx.coroutines.test)
            }
        }
    }
}

// Integration tests use the locally built FFmpeg (tools/ffmpeg/build.sh) when it exists;
// they are skipped otherwise. CI always builds it first, so there they always run.
tasks.withType<Test>().configureEach {
    val os = System.getProperty("os.name").lowercase()
    val platform = when {
        os.startsWith("windows") -> "windows-x64"
        os.startsWith("mac") -> "macos-arm64"
        else -> "linux-x64"
    }
    val dir = rootProject.layout.projectDirectory.dir("ffmpeg-bin/$platform/bin").asFile
    if (dir.isDirectory) systemProperty("editorcut.ffmpeg.dir", dir.absolutePath)
    providers.gradleProperty("openh264.test.lib").orNull?.let { systemProperty("editorcut.test.openh264", it) }
}

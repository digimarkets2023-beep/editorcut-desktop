plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.serialization)
}

// Video: the timeline model (clips, trim, split, join) and the preview player. Pictures and sound
// are decoded by the bundled FFmpeg (core:media) and played with Java Sound; nothing leaves the computer.
kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        getByName("desktopMain") {
            dependencies {
                api(project(":core:media"))
                api(project(":core:photo"))
                implementation(libs.kotlinx.serialization.json)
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

// Tests that decode real video use the locally built FFmpeg when it exists (skipped otherwise).
tasks.withType<Test>().configureEach {
    // Manual check with Cisco's real library: -Popenh264.test.lib=<path to the .dll/.so/.dylib>.
    providers.gradleProperty("openh264.test.lib").orNull?.let { systemProperty("editorcut.test.openh264", it) }
    val os = System.getProperty("os.name").lowercase()
    val platform = when {
        os.startsWith("windows") -> "windows-x64"
        os.startsWith("mac") -> "macos-arm64"
        else -> "linux-x64"
    }
    val dir = rootProject.layout.projectDirectory.dir("ffmpeg-bin/$platform/bin").asFile
    if (dir.isDirectory) systemProperty("editorcut.ffmpeg.dir", dir.absolutePath)
}

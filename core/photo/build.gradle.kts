plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Photo engine: decode, orient, crop/rotate/straighten/resize, encode, metadata, batch convert.
// Uses Skia (shipped with Compose) and the JDK's own ImageIO; no extra libraries.
kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        getByName("desktopMain") {
            dependencies {
                // Brings Skia (skiko) and its native binaries.
                api(libs.compose.ui)
                api(libs.kotlinx.coroutines.swing)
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

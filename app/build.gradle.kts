import com.github.jk1.license.filter.DependencyFilter
import com.github.jk1.license.filter.LicenseBundleNormalizer
import com.github.jk1.license.render.JsonReportRenderer
import com.github.jk1.license.render.ReportRenderer
import com.github.jk1.license.render.InventoryMarkdownReportRenderer

import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.license.report)
}

/** App version shown to users (About screen). Change it only here. */
val appVersion = "0.1.0"

kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        getByName("desktopMain") {
            dependencies {
                implementation(project(":core:designsystem"))
                // Contains Skia binaries for every desktop OS; packaging keeps only the target OS.
                implementation(libs.compose.ui)
                implementation(libs.compose.foundation)
                implementation(libs.kotlinx.coroutines.swing)
            }
        }
        getByName("desktopTest") {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

compose.desktop {
    application {
        mainClass = "app.editorcut.desktop.MainKt"
        jvmArgs += listOf("-Dfile.encoding=UTF-8")

        buildTypes.release.proguard {
            // Shrinking is turned on in stage 11 together with release testing.
            isEnabled.set(false)
        }

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "EditorCut Desktop"
            packageVersion = appVersion
            description = "Free, offline photo, video and audio editor"
            vendor = "The EditorCut Desktop authors"
            copyright = "Copyright 2026 The EditorCut Desktop authors. Apache-2.0."
            licenseFile.set(rootProject.file("LICENSE"))
            // Only the Java modules the app needs (smaller installer, less attack surface).
            // This is exactly what `./gradlew :app:suggestRuntimeModules` reports; re-run it when adding libraries.
            modules("java.instrument", "jdk.unsupported")

            // LICENSE, NOTICE and third-party licence texts go into every installed copy (folder "legal").
            appResourcesRootDir.set(layout.buildDirectory.dir("appResources"))

            windows {
                menu = true
                shortcut = true
                perUserInstall = true
                menuGroup = "EditorCut"
                // Fixed forever: lets a newer .msi replace an older one.
                upgradeUuid = "5d0c3d3e-9f6b-4f3a-a7a1-1c6f0b2e8d41"
            }
            macOS {
                bundleID = "app.editorcut.desktop"
                // macOS installers require a version >= 1.0.0; the app itself shows appVersion.
                packageVersion = "1.0.0"
                dmgPackageVersion = "1.0.0"
            }
            linux {
                packageName = "editorcut-desktop"
                debMaintainer = "maintainers@editorcut.invalid"
                menuGroup = "Graphics;AudioVideo"
                appCategory = "graphics"
            }
        }
    }
}

// Copies the legal files into <app resources>/common/legal for every installer.
val collectLegalFiles = tasks.register<Sync>("collectLegalFiles") {
    into(layout.buildDirectory.dir("appResources/common/legal"))
    from(rootProject.file("LICENSE"), rootProject.file("NOTICE"))
    from(rootProject.file("third_party/licenses"))
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(collectLegalFiles) }

// Generates APP_VERSION so the version lives in one place.
val generateVersion = tasks.register("generateVersion") {
    val out = layout.buildDirectory.dir("generated/version")
    val version = appVersion
    inputs.property("version", version)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/editorcut/desktop/AppVersion.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package app.editorcut.desktop\n\ninternal const val APP_VERSION = \"$version\"\n")
    }
}
kotlin.sourceSets.named("desktopMain") { kotlin.srcDir(generateVersion) }

// Licence gate: every library shipped in the app (this module's runtime classpath includes all
// modules) must have a licence listed in config/allowed-licenses.json. `./gradlew checkLicense`
// fails otherwise; CI runs it on every push and pull request.
licenseReport {
    configurations = arrayOf("desktopRuntimeClasspath")
    allowedLicensesFile = rootProject.file("config/allowed-licenses.json")
    filters = arrayOf<DependencyFilter>(LicenseBundleNormalizer())
    renderers = arrayOf<ReportRenderer>(
        JsonReportRenderer(),
        InventoryMarkdownReportRenderer("dependency-licenses.md", "EditorCut Desktop")
    )
}

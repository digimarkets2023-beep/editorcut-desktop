import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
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
val appVersion = "0.2.0-beta.1"

/** Installers only know numbers: the part before "-beta.1". */
val plainVersion = appVersion.substringBefore("-")

/**
 * Windows replaces an installed version only by a higher number, so beta 1 of 0.2.0 is 0.1.901, beta 2 is
 * 0.1.902 and so on: higher than 0.1.0 and lower than the finished 0.2.0.
 */
val windowsVersion = Regex("""(\d+)\.(\d+)\.0-beta\.(\d+)""").matchEntire(appVersion)?.destructured
    ?.let { (major, minor, beta) -> "$major.${minor.toInt() - 1}.${900 + beta.toInt()}" } ?: plainVersion

/**
 * Where users find the exact FFmpeg sources (LGPL). CI passes the repository's releases page
 * (-Psource.url=...); local builds show a placeholder until the repository is published.
 */
val sourceUrl: String = providers.gradleProperty("source.url").orNull
    ?: "(the EditorCut Desktop releases page; address set by the official build)"

/**
 * ONNX Runtime's jar carries its native library for every system, plus debug data (190 MB unpacked).
 * The app gets the jar without them; this computer's library is put next to the app instead
 * (collectFfmpeg below), so it is also not unpacked into the temp folder at every start.
 */
@CacheableTransform
abstract class WithoutNatives : TransformAction<TransformParameters.None> {
    @get:InputArtifact
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val input: Provider<FileSystemLocation>

    override fun transform(outputs: TransformOutputs) {
        val jar = input.get().asFile
        if (!jar.name.startsWith("onnxruntime-")) { outputs.file(input); return }
        ZipFile(jar).use { zip ->
            ZipOutputStream(outputs.file(jar.nameWithoutExtension + "-no-natives.jar").outputStream().buffered()).use { out ->
                zip.entries().asSequence().filter { !it.isDirectory && !it.name.startsWith("ai/onnxruntime/native/") }.forEach { e ->
                    out.putNextEntry(ZipEntry(e.name).apply { time = 0 })
                    zip.getInputStream(e).use { it.copyTo(out) }
                    out.closeEntry()
                }
            }
        }
    }
}

val withoutNatives = Attribute.of("app.editorcut.without-natives", Boolean::class.javaObjectType)
dependencies {
    attributesSchema { attribute(withoutNatives) }
    artifactTypes.maybeCreate("jar").attributes.attribute(withoutNatives, false)
    registerTransform(WithoutNatives::class) {
        from.attribute(withoutNatives, false).attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
        to.attribute(withoutNatives, true).attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
    }
}
configurations.matching { it.name == "desktopRuntimeClasspath" }.configureEach {
    attributes.attribute(withoutNatives, true)
    attributes.attribute(ArtifactTypeDefinition.ARTIFACT_TYPE_ATTRIBUTE, "jar")
}
val onnxNatives = configurations.create("onnxNatives") { isCanBeConsumed = false; isTransitive = false }
dependencies { onnxNatives(libs.onnxruntime) }

kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        getByName("desktopMain") {
            dependencies {
                implementation(libs.jna)
                implementation(project(":core:designsystem"))
                implementation(project(":core:media"))
                implementation(project(":core:photo"))
                implementation(project(":core:ai"))
                implementation(project(":core:video"))
                implementation(project(":core:documents"))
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
        // Up to half the computer's memory for photos (Java's default is a quarter).
        // The simple collector and a small start: a third less memory while the app is idle (docs/PERFORMANCE.md).
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-XX:MaxRAMPercentage=50", "-XX:+UseSerialGC", "-Xms24m")

        buildTypes.release.proguard {
            // Off on purpose: little to gain (most of the size is Java, Skia, FFmpeg and AI), and
            // shrinking can break libraries that look up classes by name (JNA, ONNX Runtime).
            isEnabled.set(false)
        }

        nativeDistributions {
            targetFormats(TargetFormat.Msi, TargetFormat.Dmg, TargetFormat.Deb, TargetFormat.Rpm)
            packageName = "EditorCut Desktop"
            packageVersion = plainVersion
            description = "Free, offline photo, video and audio editor"
            vendor = "The EditorCut Desktop authors"
            copyright = "Copyright 2026 Sarthak Agiwal. Apache-2.0."
            licenseFile.set(rootProject.file("LICENSE"))
            // Only the Java modules the app needs (smaller installer, less attack surface).
            // This is exactly what `./gradlew :app:suggestRuntimeModules` reports; re-run it when adding libraries.
            modules("java.instrument", "java.net.http", "jdk.unsupported")

            // LICENSE, NOTICE and third-party licence texts go into every installed copy (folder "legal").
            appResourcesRootDir.set(layout.buildDirectory.dir("appResources"))

            // Double-clicking a project opens the app.
            fileAssociation("application/x-editorcut-project", "ecproj", "EditorCut video project",
                linuxIconFile = file("icons/editorcut.png"), windowsIconFile = file("icons/editorcut.ico"), macOSIconFile = file("icons/editorcut.icns"))

            windows {
                iconFile.set(project.file("icons/editorcut.ico"))
                msiPackageVersion = windowsVersion
                menu = true
                shortcut = true
                perUserInstall = true
                // No choice of folder: uninstalling deletes the whole program folder, which must
                // never be one with the user's own files in it.
                dirChooser = false
                menuGroup = "EditorCut"
                // Fixed forever: lets a newer .msi replace an older one.
                upgradeUuid = "5d0c3d3e-9f6b-4f3a-a7a1-1c6f0b2e8d41"
            }
            macOS {
                iconFile.set(project.file("icons/editorcut.icns"))
                bundleID = "app.editorcut.desktop"
                // macOS installers require a version >= 1.0.0; the app itself shows appVersion.
                packageVersion = "1.0.0"
                dmgPackageVersion = "1.0.0"
            }
            linux {
                iconFile.set(project.file("icons/editorcut.png"))
                packageName = "editorcut-desktop"
                debMaintainer = "digimarkets2023@gmail.com"
                menuGroup = "Graphics;AudioVideo"
                appCategory = "graphics"
            }
        }
    }
}

// Copies the legal files into <app resources>/common/legal for every installer.
val collectLegalFiles = tasks.register<Sync>("collectLegalFiles") {
    into(layout.buildDirectory.dir("appResources/common/legal"))
    val url = sourceUrl
    inputs.property("sourceUrl", url)
    from(rootProject.file("LICENSE"))
    from(rootProject.file("NOTICE")) { filter { line: String -> line.replace("@SOURCE_URL@", url) } }
    from(rootProject.file("third_party/licenses"))
}

// Copies FFmpeg built by tools/ffmpeg/build.sh (ffmpeg-bin/<platform>/bin) into
// <app resources>/<platform>/ffmpeg. Compose keeps only the folder of the OS being packaged.
// With -Pffmpeg.required=true (CI and releases) packaging fails if this computer's FFmpeg is missing.
val ffmpegPlatforms = listOf("windows-x64", "linux-x64", "macos-arm64")
val collectFfmpeg = tasks.register<Sync>("collectFfmpeg") {
    into(layout.buildDirectory.dir("appResources"))
    preserve { include("common/**") }
    ffmpegPlatforms.forEach { p ->
        from(rootProject.file("ffmpeg-bin/$p/bin")) { into("$p/ffmpeg") }
    }
    // ONNX Runtime's library for each system, from its (checksum-verified) jar.
    val natives = zipTree(provider { onnxNatives.singleFile })
    mapOf("windows-x64" to "win-x64", "linux-x64" to "linux-x64", "macos-arm64" to "osx-aarch64").forEach { (p, folder) ->
        from(natives) {
            include("ai/onnxruntime/native/$folder/*")
            exclude("**/*.dSYM/**", "**/*providers_shared*")
            eachFile { relativePath = RelativePath(true, p, "onnxruntime", name) }
            includeEmptyDirs = false
        }
    }
    // PDFium for this system, with its licences (core/documents/build.gradle.kts).
    dependsOn(":core:documents:unpackPdfium")
    val required = providers.gradleProperty("ffmpeg.required").map { it.toBoolean() }.orElse(false)
    val os = System.getProperty("os.name").lowercase()
    val current = when {
        os.startsWith("windows") -> "windows-x64"
        os.startsWith("mac") -> "macos-arm64"
        else -> "linux-x64"
    }
    from(rootProject.file("core/documents/build/pdfium")) { into("$current/pdfium") }
    val currentDir = rootProject.file("ffmpeg-bin/$current/bin")
    doFirst {
        if (required.get() && !currentDir.resolve("BUILDINFO.txt").isFile) {
            throw GradleException("FFmpeg for $current is missing: run tools/ffmpeg/build.sh ffmpeg-bin/$current first.")
        }
    }
}
collectLegalFiles.configure { mustRunAfter(collectFfmpeg) }
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(collectFfmpeg, collectLegalFiles) }

// Packaging copies FFmpeg without its "may be run" permission (macOS, Linux): given back here, before
// the .dmg, .deb and .rpm are made from this folder. An installed copy could not repair it itself.
tasks.matching { it.name in setOf("createDistributableImpl", "createDistributable", "createReleaseDistributableImpl", "createReleaseDistributable") }.configureEach {
    val images = layout.buildDirectory.dir("compose/binaries")
    doLast {
        images.get().asFile.walkTopDown()
            .filter { it.name in setOf("ffmpeg", "ffprobe") && it.isFile && it.parentFile.name == "ffmpeg" }
            .forEach { if (!it.setExecutable(true, false)) throw GradleException("Cannot make $it executable") }
    }
}

// --- Fast start (Windows) ----------------------------------------------------------------------------------
// Java normally reads and checks thousands of classes one by one at every start. Here the finished app is
// started once (--record-start walks through its screens and ends) and the list of classes it used is put next
// to it. From that list the installed app makes Java's "class data sharing" archive itself after its first
// start (StartArchive.kt): Java 21 refuses an archive that was made in another folder, so it cannot be shipped.
// Not on macOS and Linux: there the app may not (or should not) write into its own program folder.
val recordStart = providers.gradleProperty("fast.start").map { it.toBoolean() }.orElse(true)
tasks.matching { it.name in setOf("createDistributable", "createReleaseDistributable") }.configureEach {
    inputs.property("fastStart", recordStart)
    val images = layout.buildDirectory.dir("compose/binaries")
    val work = layout.buildDirectory.dir("fast-start")
    val kind = if (name.contains("Release")) "main-release" else "main"
    val required = providers.gradleProperty("ffmpeg.required").map { it.toBoolean() }.orElse(false)
    doLast {
        if (!recordStart.get() || !System.getProperty("os.name").startsWith("Windows")) return@doLast
        val root = images.get().asFile.resolve("$kind/app")
        val cfg = root.walkTopDown().first { it.extension == "cfg" && it.parentFile.name == "app" }
        val appDir = cfg.parentFile
        val launcher = appDir.parentFile.listFiles()!!.first { it.extension == "exe" }
        listOf("editorcut.jsa", "editorcut.tries").forEach { appDir.resolve(it).delete() } // from trying the app in this folder
        val dir = work.get().asFile.apply { deleteRecursively(); mkdirs() }
        val classes = dir.resolve("classes.lst")
        val plain = cfg.readLines().filterNot { "SharedArchiveFile" in it }.joinToString(System.lineSeparator())
        cfg.writeText(plain.trimEnd() + System.lineSeparator())
        val p = ProcessBuilder(launcher.path, "--record-start").redirectErrorStream(true).redirectOutput(dir.resolve("record.log")).apply {
            environment()["JAVA_TOOL_OPTIONS"] = "-Xshare:off \"-XX:DumpLoadedClassList=${classes.path}\""
            // Its own empty settings folder: nothing of this computer's user is read or changed.
            listOf("APPDATA", "LOCALAPPDATA").forEach { environment()[it] = dir.resolve("home").path }
        }.start()
        if (!p.waitFor(120, TimeUnit.SECONDS)) { p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly() }
        val count = if (classes.isFile) classes.readLines().size else 0
        if (count > 3000) {
            classes.copyTo(appDir.resolve("editorcut.classes"), overwrite = true)
            // Java goes on without the archive as long as it is not there, or does not fit.
            cfg.appendText("java-options=-XX:SharedArchiveFile=\$APPDIR\\editorcut.jsa" + System.lineSeparator())
            logger.lifecycle("Fast start: list of $count classes")
        } else {
            val why = "Fast start: the list of classes was not made, see $dir"
            if (required.get()) throw GradleException(why) else logger.warn(why)
        }
    }
}

// Generates APP_VERSION so the version lives in one place.
val generateVersion = tasks.register("generateVersion") {
    val out = layout.buildDirectory.dir("generated/version")
    val version = appVersion
    val url = sourceUrl
    inputs.property("version", version)
    inputs.property("sourceUrl", url)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/editorcut/desktop/AppVersion.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package app.editorcut.desktop\n\ninternal const val APP_VERSION = \"$version\"\n\n" +
            "/** Releases page with the exact FFmpeg sources (LGPL). */\ninternal const val SOURCE_URL = \"${url.replace("\"", "")}\"\n")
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

// Video tests decode real files with the locally built FFmpeg when it exists (skipped otherwise).
tasks.withType<Test>().configureEach {
    val os = System.getProperty("os.name").lowercase()
    val platform = when {
        os.startsWith("windows") -> "windows-x64"
        os.startsWith("mac") -> "macos-arm64"
        else -> "linux-x64"
    }
    val dir = rootProject.layout.projectDirectory.dir("ffmpeg-bin/$platform/bin").asFile
    if (dir.isDirectory) systemProperty("editorcut.ffmpeg.dir", dir.absolutePath)
    dependsOn(":core:documents:unpackPdfium")
    systemProperty("editorcut.pdfium.dir", rootProject.file("core/documents/build/pdfium").absolutePath)
}

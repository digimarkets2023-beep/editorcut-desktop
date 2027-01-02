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
val appVersion = "0.2.0"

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
            packageVersion = appVersion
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

// --- Fast start --------------------------------------------------------------------------------------------
// Java normally reads and checks thousands of classes one by one at every start. Here the finished app is
// started once (--record-start walks through its screens and ends), and the classes it used are stored ready
// to use in one file next to it (Java's "class data sharing" archive). If the file ever does not fit (another
// Java, changed jars), Java ignores it and starts the normal way.
/** Java only accepts the archive when the jars still carry the time they had when it was made. */
val jarTime = 1767225600000L // 2026-01-01 00:00 UTC; StartArchive.kt puts it back where an installer changed it
val recordStart = providers.gradleProperty("fast.start").map { it.toBoolean() }.orElse(true)
tasks.matching { it.name in setOf("createDistributable", "createReleaseDistributable") }.configureEach {
    inputs.property("fastStart", recordStart)
    val images = layout.buildDirectory.dir("compose/binaries")
    val work = layout.buildDirectory.dir("fast-start")
    val kind = if (name.contains("Release")) "main-release" else "main"
    val required = providers.gradleProperty("ffmpeg.required").map { it.toBoolean() }.orElse(false)
    doLast {
        if (!recordStart.get()) return@doLast
        val windows = System.getProperty("os.name").startsWith("Windows")
        val mac = System.getProperty("os.name").startsWith("Mac")
        val root = images.get().asFile.resolve("$kind/app")
        val cfg = root.walkTopDown().first { it.extension == "cfg" && it.parentFile.name == "app" }
        val appDir = cfg.parentFile
        val launcher = root.walkTopDown().first {
            it.isFile && if (windows) it.extension == "exe" && it.parentFile == appDir.parentFile
            else it.parentFile.name == (if (mac) "MacOS" else "bin") && it.name == cfg.nameWithoutExtension
        }
        appDir.listFiles()!!.filter { it.extension == "jar" }.forEach { if (!it.setLastModified(jarTime)) throw GradleException("Cannot set the time of $it") }
        val dir = work.get().asFile.apply { deleteRecursively(); mkdirs() }
        val classes = dir.resolve("classes.lst")
        val archive = appDir.resolve("editorcut.jsa").apply { delete() }
        val made = dir.resolve(archive.name) // first here: no space in the folder name
        val plain = cfg.readLines().filterNot { "SharedArchiveFile" in it }.joinToString(System.lineSeparator())
        fun start(step: String, options: String, vararg args: String) {
            val log = dir.resolve("$step.log")
            val command = mutableListOf(launcher.path).apply { addAll(args) }
            // A computer without a screen (CI on Linux) gets a pretended one.
            if (!windows && !mac && System.getenv("DISPLAY").isNullOrEmpty()) command.addAll(0, listOf("xvfb-run", "-a"))
            val p = ProcessBuilder(command).redirectErrorStream(true).redirectOutput(log).apply {
                environment()["JAVA_TOOL_OPTIONS"] = options
                // Its own empty settings folder: nothing of this computer's user is read or changed.
                listOf("APPDATA", "LOCALAPPDATA", "XDG_CONFIG_HOME", "XDG_DATA_HOME").forEach { environment()[it] = dir.resolve("home").path }
            }.start()
            if (!p.waitFor(120, TimeUnit.SECONDS)) { p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly() }
        }
        start("record", "-Xshare:off \"-XX:DumpLoadedClassList=${classes.path}\"", "--record-start")
        // Java can only store ready-made objects in the archive with its standard collector.
        cfg.writeText(plain.lines().filterNot { "UseSerialGC" in it }.joinToString(System.lineSeparator()))
        if (classes.isFile) start("dump", "-Xshare:dump \"-XX:SharedClassListFile=${classes.path}\" \"-XX:SharedArchiveFile=${made.path}\"")
        cfg.writeText(plain.trimEnd() + System.lineSeparator())
        if (made.isFile) made.copyTo(archive)
        if (archive.isFile) {
            val option = "java-options=-XX:SharedArchiveFile=\$APPDIR" + (if (windows) "\\" else "/") + archive.name
            cfg.writeText(plain.trimEnd() + System.lineSeparator() + option + System.lineSeparator())
            if (mac) {
                // The app's seal covers every file in it: sealed again ("-": without a certificate, as before).
                val bundle = generateSequence(appDir) { it.parentFile }.first { it.extension == "app" }
                val sign = ProcessBuilder("codesign", "--force", "--sign", "-", bundle.path).redirectErrorStream(true).redirectOutput(dir.resolve("sign.log")).start()
                if (sign.waitFor() != 0) throw GradleException("codesign failed: " + dir.resolve("sign.log").readText())
            }
            logger.lifecycle("Fast start: ${classes.readLines().size} classes, ${archive.length() / 1_000_000} MB")
        } else {
            val why = "Fast start archive was not made, see $dir"
            if (required.get()) throw GradleException(why) else logger.warn(why)
        }
    }
}

// Generates APP_VERSION so the version lives in one place.
val generateVersion = tasks.register("generateVersion") {
    val out = layout.buildDirectory.dir("generated/version")
    val version = appVersion
    val url = sourceUrl
    val time = jarTime
    inputs.property("version", version)
    inputs.property("sourceUrl", url)
    outputs.dir(out)
    doLast {
        val f = out.get().file("app/editorcut/desktop/AppVersion.kt").asFile
        f.parentFile.mkdirs()
        f.writeText("package app.editorcut.desktop\n\ninternal const val APP_VERSION = \"$version\"\n\n" +
            "/** Time of the app's jar files, see \"Fast start\" in build.gradle.kts. */\ninternal const val JAR_TIME = ${time}L\n\n" +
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

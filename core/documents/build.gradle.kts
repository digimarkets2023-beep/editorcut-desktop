import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration

plugins {
    alias(libs.plugins.kotlin.multiplatform)
}

// Documents: PDF (PDFBox writes, PDFium shows), plain text, Markdown, Word (read only). Nothing is sent anywhere.
kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        getByName("desktopMain") {
            dependencies {
                api(project(":core:photo"))
                implementation(project(":core:designsystem")) // the app's own font
                implementation(libs.pdfbox)
                implementation(libs.jna)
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

// PDFium (Google's PDF viewer, Apache-2.0/BSD) without JavaScript and XFA, built by github.com/bblanchon/pdfium-binaries.
// Fetched once for the system being built on, checked against its pinned SHA-256, kept in the Gradle home, never in git.
// To update: new tag here, and the three sums from that release.
val pdfiumTag = "chromium/8244"
val pdfiumFiles = mapOf(
    "windows-x64" to ("pdfium-win-x64.tgz" to "10b05c6add7e0cdc5d675321b794215356c3ec48bff410c673d62a83538b798b"),
    "linux-x64" to ("pdfium-linux-x64.tgz" to "ad5d71bf468039425f6022ddcb1e4e30059dba4f5b72c65a22cd1f9b4d9aff44"),
    "macos-arm64" to ("pdfium-mac-arm64.tgz" to "507d694c4da611fd9209459644ec85742db0f134baed0fd547f349fa55b334e7")
)
val platform = System.getProperty("os.name").lowercase().let { if (it.startsWith("windows")) "windows-x64" else if (it.startsWith("mac")) "macos-arm64" else "linux-x64" }

val fetchPdfium = tasks.register("fetchPdfium") {
    description = "Downloads and checks PDFium for this system."
    val (name, want) = pdfiumFiles.getValue(platform)
    val url = "https://github.com/bblanchon/pdfium-binaries/releases/download/${pdfiumTag.replace("/", "%2F")}/$name"
    val cached = File(gradle.gradleUserHomeDir, "editorcut-cache/pdfium/${pdfiumTag.substringAfter('/')}-$name")
    inputs.property("sha256", want)
    outputs.file(cached)
    outputs.upToDateWhen { false } // always looked at, downloaded only when needed
    doLast {
        fun sha(f: File) = MessageDigest.getInstance("SHA-256").digest(f.readBytes()).joinToString("") { "%02x".format(it) }
        if (cached.isFile && sha(cached) == want) return@doLast
        cached.parentFile.mkdirs()
        val part = File(cached.parentFile, cached.name + ".part")
        val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(30)).build()
        var problem: Exception? = null
        for (attempt in 1..3) try {
            val request = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMinutes(5)).header("User-Agent", "EditorCut-Desktop-build").build()
            val answer = client.send(request, HttpResponse.BodyHandlers.ofFile(part.toPath()))
            check(answer.statusCode() == 200 && answer.uri().scheme == "https") { "HTTP ${answer.statusCode()}" }
            check(sha(part) == want) { "checksum mismatch: ${sha(part)}" }
            Files.move(part.toPath(), cached.toPath(), StandardCopyOption.REPLACE_EXISTING)
            problem = null
            break
        } catch (e: Exception) { problem = e } finally { part.delete() }
        problem?.let { throw GradleException("Could not fetch PDFium: ${it.message}", it) }
    }
}

/** The library and the licences of everything in it, side by side: what the app ships in its "pdfium" folder. */
val unpackPdfium = tasks.register<Sync>("unpackPdfium") {
    dependsOn(fetchPdfium)
    from(tarTree(resources.gzip(fetchPdfium.map { it.outputs.files.singleFile }))) {
        include("bin/pdfium.dll", "lib/libpdfium.so", "lib/libpdfium.dylib", "LICENSE", "licenses/*")
        eachFile { if (name.startsWith("pdfium.dll") || name.startsWith("libpdfium")) path = name }
        includeEmptyDirs = false
    }
    into(layout.buildDirectory.dir("pdfium"))
}

tasks.withType<Test>().configureEach {
    dependsOn(unpackPdfium)
    System.getProperty("fuzz.rounds")?.let { systemProperty("fuzz.rounds", it) } // gradlew :core:documents:desktopTest -Dfuzz.rounds=3000
    systemProperty("editorcut.pdfium.dir", layout.buildDirectory.dir("pdfium").get().asFile.path)
}

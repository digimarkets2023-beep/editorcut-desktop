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

// On-device AI: ONNX Runtime (MIT, CPU), pinned model downloads, background removal, upscaling.
// No picture ever leaves the computer; the only network use is downloading pinned model files.
kotlin {
    jvmToolchain(21)
    jvm("desktop")

    sourceSets {
        getByName("desktopMain") {
            dependencies {
                api(project(":core:photo"))
                implementation(libs.onnxruntime)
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

// Tests that run real models use the files in the folder given by -Dmodels.dir (or the
// EDITORCUT_TEST_MODELS environment variable); they are skipped when it is not set.
tasks.withType<Test>().configureEach {
    (System.getProperty("models.dir") ?: System.getenv("EDITORCUT_TEST_MODELS"))?.let { systemProperty("models.dir", it) }
    for (k in listOf("photos.dir", "photos.only")) System.getProperty(k)?.let { systemProperty(k, it) }
    maxHeapSize = "2g"
}

// The built-in background model (U²-Netp, Apache-2.0) is fetched once at build time, checked against
// its pinned SHA-256, cached in the Gradle home, and packed into the app. It is never committed to git.
val bundledModel = mapOf(
    "url" to "https://github.com/digimarkets2023-beep/editorcut/releases/download/models-v1/onnx__bgremove__u2netp.onnx",
    "url2" to "https://huggingface.co/T8RIN/imagetoolbox-models/resolve/5dbccff1869540620bd0cd079555df99c943654a/onnx/bgremove/u2netp.onnx",
    "file" to "u2netp.onnx",
    "sha256" to "309c8469258dda742793dce0ebea8e6dd393174f89934733ecc8b14c76f4ddd8",
    "size" to "4574861"
)
val bundledDir = layout.buildDirectory.dir("bundled-models")

val fetchBundledModels = tasks.register("fetchBundledModels") {
    description = "Downloads and checks the model shipped inside the app."
    val cacheFile = File(gradle.gradleUserHomeDir, "editorcut-cache/models/${bundledModel["file"]}")
    val outFile = bundledDir.map { it.file("models/${bundledModel["file"]}") }
    inputs.property("sha256", bundledModel["sha256"])
    outputs.file(outFile)
    doLast {
        fun sha(f: File): String = MessageDigest.getInstance("SHA-256").let { md ->
            f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            md.digest().joinToString("") { "%02x".format(it) }
        }
        val want = bundledModel["sha256"]!!
        if (!cacheFile.isFile || cacheFile.length() != bundledModel["size"]!!.toLong() || sha(cacheFile) != want) {
            cacheFile.parentFile.mkdirs()
            val tmp = File(cacheFile.parentFile, cacheFile.name + ".part")
            val client = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NORMAL) // never goes from HTTPS to HTTP
                .connectTimeout(Duration.ofSeconds(30)).build()
            var lastError: Throwable? = null
            for (url in listOf(bundledModel["url"]!!, bundledModel["url2"]!!)) {
                try {
                    val req = HttpRequest.newBuilder(URI(url)).timeout(Duration.ofMinutes(5))
                        .header("User-Agent", "EditorCut-Desktop-build").GET().build()
                    val res = client.send(req, HttpResponse.BodyHandlers.ofFile(tmp.toPath()))
                    check(res.statusCode() == 200) { "Model download failed: HTTP ${res.statusCode()}" }
                    check(res.uri().scheme == "https") { "Model download left HTTPS" }
                    check(tmp.length() == bundledModel["size"]!!.toLong()) { "Model size mismatch" }
                    val got = sha(tmp)
                    check(got == want) { "Model checksum mismatch: $got" }
                    Files.move(tmp.toPath(), cacheFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
                    lastError = null
                    break
                } catch (e: Exception) {
                    lastError = e
                } finally {
                    tmp.delete()
                }
            }
            lastError?.let { throw GradleException("Could not fetch the built-in model: ${it.message}", it) }
        }
        val out = outFile.get().asFile
        out.parentFile.mkdirs()
        cacheFile.copyTo(out, overwrite = true)
    }
}

kotlin.sourceSets.getByName("desktopMain").resources.srcDir(bundledDir)
tasks.matching { it.name == "desktopProcessResources" }.configureEach { dependsOn(fetchBundledModels) }

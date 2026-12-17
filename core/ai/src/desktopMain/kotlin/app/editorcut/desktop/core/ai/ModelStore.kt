package app.editorcut.desktop.core.ai

import java.io.File
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

/**
 * Model files on this computer: the built-in one inside the app, the downloaded ones in [dir].
 * A file is only ever used after its SHA-256 and size match the pin in [AiModels].
 */
class ModelStore(
    val dir: File,
    /** Opens a download; replaceable in tests. Only ever given HTTPS addresses. */
    private val open: (URI) -> InputStream = ::httpsGet
) {
    // Files already checked in this run (path, size, time) so big models are not re-hashed every time.
    private val verified = ConcurrentHashMap<String, Triple<Long, Long, String>>()

    private fun fileOf(m: AiModel) = File(dir, m.fileName)

    /**
     * True if [m] is built in or downloaded (quick size check for the screen; the full SHA-256 check
     * happens every time the model is loaded, see [bytes]).
     */
    fun isReady(m: AiModel): Boolean = m.bundled || fileOf(m).let { it.isFile && it.length() == m.size }

    /** Bytes on disk for downloaded models. */
    fun downloadedSize(): Long = AiModels.all.filter { !it.bundled }.sumOf { m -> fileOf(m).takeIf { it.isFile }?.length() ?: 0L }

    /** The checked file of a downloaded model, or null (a file that fails the check is deleted). */
    fun verifiedFile(m: AiModel): File? {
        if (m.bundled) return null
        val f = fileOf(m)
        if (!f.isFile) return null
        val key = f.absolutePath
        val stamp = Triple(f.length(), f.lastModified(), m.sha256)
        if (verified[key] == stamp) return f
        if (f.length() != m.size || sha256(f) != m.sha256) {
            f.delete()
            verified.remove(key)
            return null
        }
        verified[key] = stamp
        return f
    }

    /** The model's bytes for loading (built-in ones from inside the app). */
    fun bytes(m: AiModel): ByteArray {
        if (m.bundled) {
            val b = AiModels::class.java.getResourceAsStream("/models/${m.fileName}")?.use { it.readBytes() }
                ?: throw AiException("The built-in model is missing from this copy of the app.")
            if (b.size.toLong() != m.size || sha256(b) != m.sha256) throw AiException("The built-in model is damaged. Please reinstall the app.")
            return b
        }
        val f = fileOf(m)
        if (!f.isFile) throw AiException("${m.title} is not downloaded yet.")
        // Read once and check exactly these bytes, so the file cannot change between check and use.
        val b = if (f.length() == m.size) f.readBytes() else null
        if (b == null || b.size.toLong() != m.size || sha256(b) != m.sha256) {
            f.delete()
            verified.remove(f.absolutePath)
            throw AiException("${m.title} failed its safety check and was removed. Please download it again.")
        }
        return b
    }

    /**
     * Downloads [m] (HTTPS only), checking size and SHA-256 while it arrives. [progress] gets
     * 0..1; [isCancelled] is checked often. Nothing is kept unless the whole file matches.
     */
    fun download(m: AiModel, progress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }) {
        if (m.bundled || verifiedFile(m) != null) return
        if (!dir.isDirectory && !dir.mkdirs()) throw AiException("Could not create the models folder.")
        val free = dir.usableSpace
        if (free in 1 until m.size + 64L * 1024 * 1024) throw AiException("Not enough free disk space for ${m.title} (${mb(m.size)}).")
        var lastError: Exception? = null
        for (url in m.urls) {
            val part = File.createTempFile(".editorcut-model-", ".part", dir)
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                open(URI(url)).use { input ->
                    // A watchdog closes the connection when Stop is pressed or nothing arrives for a while,
                    // so a dead connection can never block the download for ever.
                    val lastData = java.util.concurrent.atomic.AtomicLong(System.nanoTime())
                    val stalled = java.util.concurrent.atomic.AtomicBoolean(false)
                    val watchdog = watchdogs.scheduleWithFixedDelay({
                        val idle = System.nanoTime() - lastData.get() > STALL_NANOS
                        if (idle || isCancelled()) {
                            stalled.set(idle)
                            runCatching { input.close() }
                        }
                    }, 1, 1, java.util.concurrent.TimeUnit.SECONDS)
                    try { part.outputStream().buffered().use { out ->
                        val buf = ByteArray(256 * 1024)
                        while (true) {
                            if (isCancelled()) throw AiCancelledException()
                            val n = try {
                                input.read(buf)
                            } catch (e: java.io.IOException) {
                                if (isCancelled()) throw AiCancelledException()
                                if (stalled.get()) throw AiException("The download stopped arriving. Check the internet connection and try again.", e)
                                throw e
                            }
                            if (n < 0) break
                            lastData.set(System.nanoTime())
                            total += n
                            if (total > m.size) throw AiException("The download is bigger than expected and was stopped.")
                            digest.update(buf, 0, n)
                            out.write(buf, 0, n)
                            progress(total.toFloat() / m.size)
                        }
                    } } finally {
                        watchdog.cancel(false)
                    }
                }
                if (isCancelled()) throw AiCancelledException()
                if (total != m.size || hex(digest.digest()) != m.sha256) throw AiException("The downloaded file failed its safety check and was deleted.")
                moveIntoPlace(part, fileOf(m))
                verifiedFile(m) ?: throw AiException("The downloaded file failed its safety check and was deleted.")
                return
            } catch (e: AiCancelledException) {
                throw e
            } catch (e: Exception) {
                lastError = e
            } finally {
                part.delete()
            }
        }
        val e = lastError
        throw if (e is AiException) e else AiException("Could not download ${m.title}. Check the internet connection and try again.", e)
    }

    // Windows refuses to replace a file another part of the app is reading; try again briefly.
    private fun moveIntoPlace(part: File, target: File) {
        var attempt = 0
        while (true) {
            try {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                return
            } catch (e: java.io.IOException) {
                if (++attempt >= 10) throw e
                Thread.sleep(200)
            }
        }
    }

    /** Deletes a downloaded model. */
    fun delete(m: AiModel): Boolean {
        if (m.bundled) return false
        val f = fileOf(m)
        verified.remove(f.absolutePath)
        return !f.exists() || f.delete()
    }

    /**
     * Removes half-finished downloads left by a crash. Only old ones: a second copy of the app may be
     * downloading right now.
     */
    fun cleanUp() {
        val old = System.currentTimeMillis() - 60 * 60 * 1000L
        dir.listFiles { f -> f.name.startsWith(".editorcut-model-") && f.name.endsWith(".part") && f.lastModified() < old }
            ?.forEach { it.delete() }
    }

    companion object {
        private const val MAX_REDIRECTS = 5
        /** A download that receives nothing for this long is stopped. */
        private val STALL_NANOS = java.util.concurrent.TimeUnit.SECONDS.toNanos(45)

        private val watchdogs = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
            Thread(r, "model-download-watchdog").apply { isDaemon = true }
        }

        private val client: HttpClient by lazy {
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER) // followed by hand below, HTTPS only
                .connectTimeout(Duration.ofSeconds(20))
                .build()
        }

        /** GET over HTTPS, following up to [MAX_REDIRECTS] redirects that also stay on HTTPS. */
        fun httpsGet(start: URI): InputStream {
            var uri = start
            repeat(MAX_REDIRECTS + 1) {
                if (uri.scheme != "https") throw AiException("Only HTTPS downloads are allowed.")
                val response = client.send(
                    HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60)).header("User-Agent", "EditorCut-Desktop").GET().build(),
                    HttpResponse.BodyHandlers.ofInputStream()
                )
                when (val code = response.statusCode()) {
                    200 -> return response.body()
                    301, 302, 303, 307, 308 -> {
                        response.body().close()
                        val loc = response.headers().firstValue("location").orElse(null) ?: throw AiException("Download failed (no address given).")
                        uri = uri.resolve(loc)
                    }
                    else -> {
                        response.body().close()
                        throw AiException("Download failed (HTTP $code).")
                    }
                }
            }
            throw AiException("Download failed (too many redirects).")
        }

        fun sha256(file: File): String = file.inputStream().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(256 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
            hex(md.digest())
        }

        fun sha256(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

        fun mb(bytes: Long): String = if (bytes >= 1_000_000) "${(bytes + 500_000) / 1_000_000} MB" else "${(bytes + 500) / 1000} KB"
    }
}

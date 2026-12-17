package app.editorcut.desktop.core.media.openh264

import app.editorcut.desktop.core.media.Platform
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Structure
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.DigestInputStream
import java.security.MessageDigest
import java.time.Duration
import kotlin.coroutines.coroutineContext

/**
 * Cisco's OpenH264 binary: the fallback H.264 encoder for computers without a hardware/OS encoder.
 *
 * Cisco pays the H.264 patent fees only for binaries that users download from Cisco themselves,
 * so the app never ships it: the user downloads it from Settings, the app checks both SHA-256
 * hashes below (the compressed download, and the library Cisco signs and publishes the hash of),
 * and it can be removed at any time.
 */
data class OpenH264Release(
    val version: String,
    val platform: Platform,
    val url: String,
    val compressedSha256: String,
    val compressedSize: Long,
    val librarySha256: String,
    val librarySize: Long,
    /** File name the library is saved under. */
    val fileName: String
) {
    companion object {
        const val VERSION = "2.7.0"

        /** Hashes checked against Cisco's published `*.signed.sha256.txt` files on 2026-12-10. */
        val ALL = listOf(
            OpenH264Release(
                VERSION, Platform.WindowsX64,
                "https://ciscobinary.openh264.org/openh264-2.7.0-win64.dll.bz2",
                "7073fda55e904ac515f787d9728c4bcf9965ec7c91c9f84eae3f260ef9b9b37c", 456_237,
                "0ef5e7f3b38753b15c13afa0418d4d7805fa228e6adfd3e425bbf758cff1c288", 975_352,
                "openh264-2.7.0-win64.dll"
            ),
            OpenH264Release(
                VERSION, Platform.LinuxX64,
                "https://ciscobinary.openh264.org/libopenh264-2.7.0-linux64.8.so.bz2",
                "44ad0dd2c5af2bac84d26f89f2eb4e268708b8739323d15d33837f7221ce4980", 628_667,
                "1522f873a482923c5ec018a4415e1866898197528828c50f90fd300c94620df3", 1_701_040,
                "libopenh264-2.7.0-linux64.8.so"
            ),
            OpenH264Release(
                VERSION, Platform.MacosArm64,
                "https://ciscobinary.openh264.org/libopenh264-2.7.0-mac-arm64.dylib.bz2",
                "c9f2338359093a3e0628e01717be373c6948994a6070a706d303f052013e2b5f", 467_536,
                "2e1ae3cd10c08328ca03a1f304fd2a1a2a7e5658c6d5a8582101a963f7995ef0", 1_208_304,
                "libopenh264-2.7.0-mac-arm64.dylib"
            )
        )

        fun forPlatform(platform: Platform?): OpenH264Release? = ALL.firstOrNull { it.platform == platform }

        /** Notice Cisco asks apps to show. */
        const val NOTICE = "OpenH264 Video Codec provided by Cisco Systems, Inc."
        const val LICENSE_URL = "https://www.openh264.org/BINARY_LICENSE.txt"
    }
}

class OpenH264Exception(message: String) : IOException(message)

/** Downloads, verifies, finds and removes the OpenH264 library in [dir] (a folder only this app uses). */
class OpenH264Installer(
    private val dir: File,
    private val release: OpenH264Release?,
    /** Opens the download; replaceable in tests. Must only be given https URLs. */
    private val open: (URI) -> InputStream = ::httpsGet
) {
    val supported: Boolean get() = release != null

    /** The verified library, or null if it is not installed (or was changed on disk). */
    fun installed(): File? {
        val r = release ?: return null
        val f = File(dir, r.fileName)
        if (!f.isFile || f.length() != r.librarySize) return null
        return f.takeIf { sha256(it) == r.librarySha256 }
    }

    /** Downloads from Cisco, checks both hashes and size limits, then moves the library into place. */
    suspend fun install(onProgress: (Float) -> Unit = {}): File = withContext(Dispatchers.IO) {
        val r = release ?: throw OpenH264Exception("OpenH264 is not available for this computer.")
        require(r.url.startsWith("https://")) { "OpenH264 must be downloaded over HTTPS" }
        check(dir.isDirectory || dir.mkdirs()) { "Cannot create $dir" }
        val part = File(dir, r.fileName + ".part")
        val target = File(dir, r.fileName)
        try {
            val compressedDigest = MessageDigest.getInstance("SHA-256")
            val libraryDigest = MessageDigest.getInstance("SHA-256")
            var compressedRead = 0L
            var written = 0L
            val raw = open(URI(r.url))
            // Closing the stream is the only reliable way to stop a blocked network read, so a
            // watchdog closes it when the download is cancelled or takes longer than 5 minutes.
            coroutineScope {
                val watchdog = launch { try { delay(5.minutes) } finally { raw.close() } }
                try { runInterruptible { raw.use {
                val counting = object : InputStream() {
                    private val one = ByteArray(1)
                    override fun read(): Int = if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        val n = raw.read(b, off, len)
                        if (n > 0) {
                            compressedRead += n
                            if (compressedRead > r.compressedSize) throw OpenH264Exception("Download is larger than expected.")
                            compressedDigest.update(b, off, n)
                            onProgress((compressedRead.toFloat() / r.compressedSize).coerceAtMost(1f))
                        }
                        return n
                    }
                }
                BZip2CompressorInputStream(counting).use { bz ->
                    DigestInputStream(bz, libraryDigest).use { lib ->
                        FileOutputStream(part).use { out ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = lib.read(buf)
                                if (n < 0) break
                                written += n
                                if (written > r.librarySize) throw OpenH264Exception("Library is larger than expected.")
                                out.write(buf, 0, n)
                            }
                            out.fd.sync()
                        }
                    }
                }
                // Nothing may follow the compressed file.
                if (counting.read() >= 0) throw OpenH264Exception("Download is larger than expected.")
                } } } finally { watchdog.cancel() }
            }
            coroutineContext.ensureActive()
            if (hex(compressedDigest.digest()) != r.compressedSha256) throw OpenH264Exception("Download check failed (compressed file hash).")
            if (written != r.librarySize || hex(libraryDigest.digest()) != r.librarySha256) {
                throw OpenH264Exception("Download check failed (library hash).")
            }
            try {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(part.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            target
        } finally {
            part.delete()
        }
    }

    fun remove(): Boolean {
        val r = release ?: return false
        val f = File(dir, r.fileName)
        return !f.exists() || f.delete()
    }

    companion object {
        private val client: HttpClient by lazy {
            HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(20))
                .build()
        }

        fun httpsGet(uri: URI): InputStream {
            if (uri.scheme != "https") throw OpenH264Exception("Only HTTPS downloads are allowed.")
            val response = client.send(
                HttpRequest.newBuilder(uri).timeout(Duration.ofMinutes(2)).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream()
            )
            if (response.statusCode() != 200) {
                response.body().close()
                throw OpenH264Exception("Download failed (HTTP ${response.statusCode()}).")
            }
            return response.body()
        }

        fun sha256(file: File): String = file.inputStream().use { input ->
            val md = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
            hex(md.digest())
        }

        private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }
    }
}

/** Loads a verified OpenH264 library and asks it for its version (proves the file really works). */
object OpenH264Native {

    @Suppress("FunctionName")
    private interface Api : Library {
        fun WelsGetCodecVersionEx(version: Version)
    }

    @Structure.FieldOrder("uMajor", "uMinor", "uRevision", "uReserved")
    class Version : Structure() {
        @JvmField var uMajor: Int = 0
        @JvmField var uMinor: Int = 0
        @JvmField var uRevision: Int = 0
        @JvmField var uReserved: Int = 0
    }

    private var loaded: Pair<String, String>? = null // checked copy's path, release hash

    /**
     * Copies [library] to a new private temporary file, checks that copy against [release] and
     * returns the copy's path, so the file cannot be swapped between the check and the load. Done
     * once per run of the app.
     */
    @Synchronized
    fun checkedCopy(library: File, release: OpenH264Release): String {
        loaded?.let { (path, hash) ->
            val f = File(path)
            if (hash == release.librarySha256 && f.isFile && f.length() == release.librarySize && OpenH264Installer.sha256(f) == hash) return path
        }
        val copy = Files.createTempFile("ec-openh264-", "-" + release.fileName).toFile()
        copy.deleteOnExit()
        library.copyTo(copy, overwrite = true)
        if (copy.length() != release.librarySize || OpenH264Installer.sha256(copy) != release.librarySha256) {
            copy.delete()
            throw OpenH264Exception("OpenH264 library failed its check.")
        }
        loaded = copy.absolutePath to release.librarySha256
        return copy.absolutePath
    }

    fun version(library: File, release: OpenH264Release): String {
        val api = Native.load(checkedCopy(library, release), Api::class.java)
        val v = Version()
        api.WelsGetCodecVersionEx(v)
        v.read()
        return "${v.uMajor}.${v.uMinor}.${v.uRevision}"
    }
}

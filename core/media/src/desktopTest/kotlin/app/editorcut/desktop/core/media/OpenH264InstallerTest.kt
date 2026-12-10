package app.editorcut.desktop.core.media

import app.editorcut.desktop.core.media.openh264.OpenH264Exception
import app.editorcut.desktop.core.media.openh264.OpenH264Installer
import app.editorcut.desktop.core.media.openh264.OpenH264Native
import app.editorcut.desktop.core.media.openh264.OpenH264Release
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OpenH264InstallerTest {

    private fun sha(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
    private fun bz2(b: ByteArray) = ByteArrayOutputStream().also { o -> BZip2CompressorOutputStream(o).use { it.write(b) } }.toByteArray()

    private val library = Random(7).nextBytes(200_000)
    private val compressed = bz2(library)
    private fun release(libSha: String = sha(library), compSha: String = sha(compressed), libSize: Long = library.size.toLong()) =
        OpenH264Release("2.7.0", Platform.WindowsX64, "https://example.invalid/oh.dll.bz2",
            compSha, compressed.size.toLong(), libSha, libSize, "oh.dll")

    private fun tempDir(): File = Files.createTempDirectory("ec-oh264").toFile().apply { deleteOnExit() }

    @Test
    fun installsVerifiesAndRemoves() = runTest {
        val dir = tempDir()
        val inst = OpenH264Installer(dir, release()) { ByteArrayInputStream(compressed) }
        assertNull(inst.installed())
        var last = 0f
        val f = inst.install { last = it }
        assertEquals(1f, last)
        assertTrue(library.contentEquals(f.readBytes()))
        assertEquals(f, inst.installed())
        assertFalse(File(dir, "oh.dll.part").exists())
        // A changed file on disk is no longer trusted.
        f.appendBytes(byteArrayOf(1))
        assertNull(inst.installed())
        assertTrue(inst.remove())
        assertFalse(f.exists())
    }

    @Test
    fun wrongHashesAreRejectedAndNothingIsLeft() = runTest {
        val dir = tempDir()
        assertFailsWith<OpenH264Exception> {
            OpenH264Installer(dir, release(compSha = "0".repeat(64))) { ByteArrayInputStream(compressed) }.install()
        }
        assertFailsWith<OpenH264Exception> {
            OpenH264Installer(dir, release(libSha = "0".repeat(64))) { ByteArrayInputStream(compressed) }.install()
        }
        assertFailsWith<OpenH264Exception> {
            OpenH264Installer(dir, release(libSize = 10)) { ByteArrayInputStream(compressed) }.install()
        }
        assertTrue(dir.listFiles().isNullOrEmpty(), "no partial files: ${dir.list()?.toList()}")
    }

    @Test
    fun oversizedDownloadIsStopped() = runTest {
        val dir = tempDir()
        val big = compressed + ByteArray(5_000_000)
        assertFailsWith<OpenH264Exception> {
            OpenH264Installer(dir, release()) { ByteArrayInputStream(big) }.install()
        }
    }

    @Test
    fun cancellingStopsABlockedDownload() = kotlinx.coroutines.runBlocking {
        val dir = tempDir()
        // A stream that never delivers data, like a stalled server, until it is closed.
        val closed = java.util.concurrent.CountDownLatch(1)
        val stalled = object : java.io.InputStream() {
            override fun read(): Int { closed.await(); throw java.io.IOException("closed") }
            override fun read(b: ByteArray, off: Int, len: Int): Int = read()
            override fun close() = closed.countDown()
        }
        val job = launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching { OpenH264Installer(dir, release()) { stalled }.install() }
        }
        kotlinx.coroutines.delay(300)
        kotlinx.coroutines.withTimeout(5_000) { job.cancelAndJoin() }
        assertEquals(0L, closed.count)
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test
    fun onlyHttpsIsAllowed() {
        assertFailsWith<OpenH264Exception> { OpenH264Installer.httpsGet(URI("http://ciscobinary.openh264.org/x")) }
    }

    @Test
    fun pinnedReleasesLookSane() {
        assertEquals(3, OpenH264Release.ALL.size)
        OpenH264Release.ALL.forEach {
            assertTrue(it.url.startsWith("https://ciscobinary.openh264.org/"))
            assertTrue(it.compressedSha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(it.librarySha256.matches(Regex("[0-9a-f]{64}")))
            assertTrue(it.url.endsWith(it.fileName + ".bz2"))
        }
        assertNotNull(OpenH264Release.forPlatform(Platform.WindowsX64))
        assertNull(OpenH264Release.forPlatform(null))
    }

    /** Runs only with -Popenh264.test.lib=<path to a real Cisco library> (manual check, no network in tests). */
    @Test
    fun realLibraryReportsItsVersion() {
        val path = System.getProperty("editorcut.test.openh264") ?: return
        val lib = File(path)
        val release = OpenH264Release.ALL.first { it.fileName == lib.name }
        assertEquals(release.librarySha256, OpenH264Installer.sha256(lib))
        assertEquals("2.7.0", OpenH264Native.version(lib, release))
    }
}

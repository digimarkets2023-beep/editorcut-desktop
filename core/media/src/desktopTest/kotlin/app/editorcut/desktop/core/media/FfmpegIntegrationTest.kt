package app.editorcut.desktop.core.media

import app.editorcut.desktop.core.media.ffmpeg.FfmpegChecker
import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.media.process.ProcessRunner
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Uses the real FFmpeg from tools/ffmpeg/build.sh (Gradle passes its folder in). Skipped when it has
 * not been built on this computer; CI always builds it first.
 */
class FfmpegIntegrationTest {

    private val install = FfmpegLocator.locate()
    private val runner = ProcessRunner()

    @Test
    fun bundledFfmpegPassesTheStartupCheck() = runBlocking {
        install ?: return@runBlocking println("SKIPPED: FFmpeg not built on this computer")
        val status = FfmpegChecker(runner).check(install)
        assertIs<FfmpegStatus.Ready>(status, "status: $status")
        assertTrue(status.build.version.startsWith("9."), status.build.version)
        assertTrue("--disable-network" in status.build.configureFlags)
    }

    @Test
    fun aProgramThatCannotRunIsRefusedNotACrash() = runBlocking {
        val dir = Files.createTempDirectory("ec-ff-bad").toFile()
        try {
            val exe = if (System.getProperty("os.name").startsWith("Windows")) ".exe" else ""
            val f = File(dir, "ffmpeg$exe").apply { writeText("not a program") }
            val p = File(dir, "ffprobe$exe").apply { writeText("not a program") }
            assertIs<FfmpegStatus.Rejected>(FfmpegChecker(runner).check(FfmpegInstall(dir, f, p)))
            Unit
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun makesAVideoAndReadsItBack() = runBlocking {
        install ?: return@runBlocking println("SKIPPED: FFmpeg not built on this computer")
        val dir = Files.createTempDirectory("ec ff test").toFile() // space in the path on purpose
        try {
            val out = File(dir, "-clip.webm") // leading dash on purpose: must not be read as an option
            val make = runner.run(
                listOf(
                    install.ffmpeg.path, "-hide_banner", "-v", "error", "-y",
                    "-filter_complex", "testsrc2=s=320x240:r=25:d=2[v];sine=f=440:d=2[a]",
                    "-map", "[v]", "-map", "[a]",
                    "-c:v", "libvpx-vp9", "-b:v", "300k", "-deadline", "realtime", "-cpu-used", "8",
                    "-c:a", "libopus",
                    "file:" + out.absolutePath
                ),
                timeout = 2.minutes
            )
            assertTrue(make.ok, "ffmpeg failed: ${make.stderr}")

            val info = MediaProbe(install, runner).probe(out)
            assertEquals("vp9", info.video.single().codec)
            assertEquals(320, info.video.single().width)
            assertEquals(25.0, info.video.single().fps!!, 0.01)
            assertEquals("opus", info.audio.single().codec)
            assertEquals(2.0, info.durationSeconds!!, 0.1)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun networkAddressesAreRefused() = runBlocking {
        install ?: return@runBlocking println("SKIPPED: FFmpeg not built on this computer")
        val r = runner.run(
            listOf(install.ffprobe.path, "-hide_banner", "-v", "error", "https://example.com/video.mp4"),
            timeout = 30.seconds
        )
        assertTrue(!r.ok, "ffprobe must not open network addresses")
        assertTrue(r.stderr.contains("Protocol not found", ignoreCase = true) || r.stderr.contains("protocol", ignoreCase = true), r.stderr)
    }
}

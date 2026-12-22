package app.editorcut.desktop.core.video

import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.media.probe.MediaProbeException
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Playlists and lists must never be followed, under any name: they can point at other computers. */
class ListFilesTest {
    private val install = FfmpegLocator.locate()
    private val dir: File = Files.createTempDirectory("ec-list").toFile()

    @AfterTest
    fun cleanup() { dir.deleteRecursively() }

    private fun run(command: List<String>): String {
        val p = ProcessBuilder(command.map { if (it == "error") "info" else it }).redirectErrorStream(true).start()
        return p.inputStream.readAllBytes().decodeToString().also { p.waitFor() }
    }

    @Test
    fun listsAreRefusedBeforeAnythingInThemIsOpened() = runBlocking {
        if (install == null) return@runBlocking
        val part = File(dir, "part.ts")
        run(listOf(install.ffmpeg.path, "-y", "-filter_complex", "testsrc2=d=1:s=64x64:r=15[v];sine=d=1[a]", "-map", "[v]", "-map", "[a]", "-c:v", "mpeg4", "-c:a", "aac", part.path))
        val hls = "#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\npart.ts\n#EXT-X-ENDLIST\n"
        val lists = listOf(
            File(dir, "a.m3u8").apply { writeText(hls) },
            File(dir, "b.mp4").apply { writeText("ffconcat version 1.0\nfile part.ts\n") },
            File(dir, "c.mp4").apply { writeText("ffconcat version 1.0\nfile a.m3u8\n") }
        )
        val decoder = ClipDecoder(install)
        fun clip(f: File) = Clip(1, f.path, ClipKind.Video, 1_000_000, 0, 1_000_000, 64, 64, true, 15.0)
        for (f in lists) {
            val c = clip(f)
            assertNull(decoder.frame(c, 0, 64, 64), f.name)
            val e = assertFailsWith<MediaProbeException> { MediaProbe(install).probe(f) }
            assertTrue(e.notMedia, "${f.name}: ${e.message}")
            for (cmd in listOf(
                decoder.videoCommand(c, 0, 64, 64, 15.0), decoder.frameCommand(c, 0, 64, 64), decoder.audioCommand(c, 0),
                decoder.musicCommand(MusicItem(1, f.path, 1_000_000), 0), decoder.blendCommand(c, c, 200_000, TransitionKind.Fade, 64, 64, 15.0),
                decoder.frameCommand(c.copy(kind = ClipKind.Photo), 0, 64, 64)
            )) {
                val log = run(cmd)
                assertTrue("not on whitelist" in log, "${f.name}: $log")
                assertFalse("part.ts" in log, "${f.name}: $log")
            }
        }
        assertNotNull(decoder.frame(clip(part), 0, 64, 64), "the video itself still works")
    }
}

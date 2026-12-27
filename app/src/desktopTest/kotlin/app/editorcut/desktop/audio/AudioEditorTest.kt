package app.editorcut.desktop.audio

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.video.JavaSoundOutput
import app.editorcut.desktop.core.video.SoundFormat
import app.editorcut.desktop.settings.AppSettings
import app.editorcut.desktop.ui.AppShell
import app.editorcut.desktop.ui.Destination
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The audio screen with real files made by the bundled FFmpeg. Skipped when FFmpeg is not built. */
class AudioEditorTest {
    private val install = FfmpegLocator.locate()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dir: File = Files.createTempDirectory("ec-aud").toFile()

    @AfterTest
    fun cleanup() { scope.cancel(); dir.deleteRecursively() }

    private fun ffmpeg(vararg args: String) {
        val p = ProcessBuilder(listOf(install!!.ffmpeg.path, "-hide_banner", "-v", "error", "-y") + args).redirectErrorStream(true).start()
        val said = String(p.inputStream.readAllBytes()).takeLast(2000)
        val code = p.waitFor()
        check(code == 0) { "ffmpeg failed (exit $code): $said" }
    }

    /** 6 s of music-like sound: a tone that swells and falls, stereo, 44.1 kHz. */
    private fun song(name: String = "song.mp3"): File = File(dir, name).also {
        ffmpeg("-filter_complex", "sine=f=220:d=6:r=44100,volume='4*(0.3+0.7*abs(sin(t*1.3)))':eval=frame,aformat=channel_layouts=stereo",
            "-metadata", "title=Morning", "-c:a", "libmp3lame", "-b:a", "192k", it.path)
    }

    private fun waitFor(what: String, seconds: Int = 30, check: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (!withContext(Dispatchers.Main) { check() }) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    private fun <T> onUi(block: () -> T): T = runBlocking { withContext(Dispatchers.Main) { block() } }

    private fun opened(f: File = song()): AudioEditorController {
        val c = onUi { AudioEditorController(scope).also { it.setEngine(install) } }
        onUi { c.open(f) }
        waitFor("open") { c.busy == null && c.edit != null }
        waitFor("waveform") { c.peaks != null }
        return c
    }

    @Test
    fun openTrimUndoAndSave() {
        if (install == null) return
        val c = opened()
        assertEquals(SoundFormat.Mp3, onUi { c.settings.format }, "saving keeps the file's type")
        assertTrue(abs(onUi { c.edit!!.sourceDurationUs } - 6_000_000) < 100_000)
        assertTrue(onUi { c.peaks!!.max() } > 0.3f)
        // Trim with the playhead (I / O), set a fade, undo the fade, redo it.
        onUi { c.seek(1_000_000); c.startAtPlayhead(); c.seek(3_000_000); c.endAtPlayhead() }
        assertEquals(1_000_000L to 4_000_000L, onUi { c.edit!!.inUs to c.edit!!.outUs })
        onUi { c.update(live = true) { it.copy(fadeOutUs = 800_000) }; c.update(live = true) { it.copy(fadeOutUs = 1_000_000) }; c.commitLive() }
        onUi { c.undo() }
        assertEquals(0L, onUi { c.edit!!.fadeOutUs }, "a drag is one undo step")
        onUi { c.redo() }
        assertEquals(1_000_000L, onUi { c.edit!!.fadeOutUs })
        // Play a little. A computer without sound output (such as a build server) must say so and stop.
        val hasSound = JavaSoundOutput.open()?.also { it.close() } != null
        onUi { c.message = null; c.seek(0); c.play() }
        if (hasSound) waitFor("playing") { c.positionUs > 300_000 }
        else waitFor("no sound device") { c.message == "No sound device was found." && !c.playing }
        onUi { c.pause(); c.message = null }
        assertTrue(!onUi { c.playing })
        // Save as FLAC.
        val out = File(dir, "clip.flac")
        onUi { c.settings = c.settings.copy(format = SoundFormat.Flac); c.save(out) }
        waitFor("saved") { !c.saving && c.message != null }
        assertEquals("Saved clip.flac", onUi { c.message })
        val info = runBlocking { MediaProbe(install).probe(out) }
        assertEquals("flac", info.audio.single().codec)
        assertTrue(abs(info.durationSeconds!! - 3.0) < 0.06, "${info.durationSeconds}")
        onUi { c.dispose() }
    }

    @Test
    fun filesWithoutSoundAreRefused() {
        if (install == null) return
        val c = onUi { AudioEditorController(scope).also { it.setEngine(install) } }
        val silent = File(dir, "silent.mp4").also { ffmpeg("-filter_complex", "color=c=black:s=64x64:d=1", "-c:v", "mpeg4", it.path) }
        onUi { c.open(silent) }
        waitFor("refused") { c.busy == null && c.message != null }
        assertTrue(onUi { c.message!!.contains("silent.mp4") && c.edit == null })
        // A playlist is not opened (it would read other files).
        File(dir, "a.wav").also { ffmpeg("-filter_complex", "sine=d=1", it.path) }
        val list = File(dir, "list.m3u8").apply { writeText("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\na.wav\n#EXT-X-ENDLIST\n") }
        onUi { c.message = null; c.open(list) }
        waitFor("refused") { c.busy == null && c.message != null }
        assertTrue(onUi { c.message!!.contains("list.m3u8") && c.edit == null })
    }

    @Test
    fun convertMany() {
        if (install == null) return
        val c = onUi { AudioEditorController(scope).also { it.setEngine(install) } }
        val a = song("a.mp3")
        val b = File(dir, "b.wav").also { ffmpeg("-filter_complex", "sine=f=500:d=2", it.path) }
        val bad = File(dir, "c.mp3").apply { writeText("not sound") }
        val out = File(dir, "out")
        // A file of the same name is already there: it must not be replaced.
        out.mkdirs(); File(out, "a.opus").writeText("keep me")
        onUi {
            c.addBatch(listOf(a, b, bad, a))
            c.chooseBatchOutput(out)
            c.settings = c.settings.copy(format = SoundFormat.Opus, kbps = 128)
            c.startBatch()
        }
        assertEquals(3, onUi { c.batch.size }, "the same file is listed once")
        waitFor("batch") { !c.batchRunning }
        val items = onUi { c.batch.toList() }
        assertEquals(listOf(BatchItem.Status.Done, BatchItem.Status.Done, BatchItem.Status.Failed), items.map { it.status })
        assertEquals("a (1).opus", items[0].note)
        assertEquals("keep me", File(out, "a.opus").readText())
        assertEquals("opus", runBlocking { MediaProbe(install).probe(File(out, "b.opus")) }.audio.single().codec)
        assertEquals("Converted 2, 1 could not be converted.", onUi { c.message })
    }

    @Test
    fun screenshots() {
        if (install == null) return
        val c = opened()
        onUi {
            c.update { it.copy(inUs = 700_000, outUs = 5_200_000, fadeInUs = 600_000, fadeOutUs = 1_200_000, volume = 1.2f) }
            c.seek(1_500_000)
        }
        val out = File("build/screenshots").apply { mkdirs() }
        val tab = mutableStateOf(0)
        fun shot(name: String, mode: ThemeMode) = render(File(out, "$name-${mode.code}.png")) {
            EditorCutTheme(mode) {
                AppShell(
                    AppSettings(themeMode = mode), onSettingsChange = {},
                    nav = remember { mutableStateOf(Destination.Audio) }, audio = c, audioTab = tab
                )
            }
        }
        shot("audio-edit", ThemeMode.Light)
        shot("audio-edit", ThemeMode.Dark)
        onUi {
            c.addBatch(listOf(song("Interview 1.mp3"), song("Interview 2.mp3"), File(dir, "broken.mp3").apply { writeText("x") }))
            c.chooseBatchOutput(File(dir, "converted"))
            c.startBatch()
        }
        waitFor("batch") { !c.batchRunning }
        tab.value = 1
        shot("audio-convert", ThemeMode.Dark)
        onUi { c.dispose() }
    }

    private fun render(file: File, content: @Composable () -> Unit) {
        ImageComposeScene(width = 1280, height = 820, content = content).use { scene ->
            var image = scene.render(0L)
            for (frame in 1..30) image = scene.render(frame * 50_000_000L)
            file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}

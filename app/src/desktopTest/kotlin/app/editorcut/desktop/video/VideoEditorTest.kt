package app.editorcut.desktop.video

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.video.ClipKind
import app.editorcut.desktop.core.video.US_PER_SECOND
import app.editorcut.desktop.settings.AppSettings
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.ui.AppShell
import app.editorcut.desktop.ui.Destination
import app.editorcut.desktop.core.designsystem.EditorCutTheme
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
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** The video editor with real files made by the bundled FFmpeg. Skipped when FFmpeg is not built. */
class VideoEditorTest {
    private val install = FfmpegLocator.locate()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dir: File = Files.createTempDirectory("ec-vid").toFile()

    @AfterTest
    fun cleanup() { scope.cancel(); dir.deleteRecursively() }

    private fun ffmpeg(vararg args: String) {
        val p = ProcessBuilder(listOf(install!!.ffmpeg.path, "-hide_banner", "-v", "error", "-y") + args).redirectErrorStream(true).start()
        val said = String(p.inputStream.readAllBytes()).takeLast(2000)
        val code = p.waitFor()
        check(code == 0) { "ffmpeg failed (exit $code): $said" }
    }

    private fun media(): List<File> {
        val a = File(dir, "beach.mp4")
        ffmpeg("-filter_complex", "testsrc2=d=2:s=640x360:r=30[v];sine=f=330:d=2[a]", "-map", "[v]", "-map", "[a]", "-c:v", "mpeg4", "-q:v", "5", "-c:a", "aac", a.path)
        val b = File(dir, "phone.mp4")
        ffmpeg("-filter_complex", "testsrc2=d=1:s=240x426:r=30,hue=h=120[v]", "-map", "[v]", "-c:v", "mpeg4", "-q:v", "5", b.path)
        val photo = File(dir, "sunset.png")
        ffmpeg("-filter_complex", "testsrc2=d=1:s=800x600:r=1,hue=h=200", "-frames:v", "1", photo.path)
        val bad = File(dir, "notes.txt").apply { writeText("not a video") }
        return listOf(a, photo, b, bad)
    }

    private fun waitFor(what: String, seconds: Int = 30, check: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + seconds * 1000L
        while (!withContext(Dispatchers.Main) { check() }) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    private fun <T> onUi(block: () -> T): T = runBlocking { withContext(Dispatchers.Main) { block() } }

    private fun loaded(): VideoEditorController {
        val c = onUi { VideoEditorController(scope).also { it.setEngine(install) } }
        onUi { c.import(media()) }
        waitFor("clips") { c.busy == null && c.project.clips.size == 3 }
        waitFor("timeline pictures and preview") { c.strips.size == 3 && c.frame != null }
        return c
    }

    @Test
    fun importSplitDeleteUndoAndPlay() {
        if (install == null) return
        val c = loaded()
        assertEquals(listOf(ClipKind.Video, ClipKind.Photo, ClipKind.Video), onUi { c.project.clips.map { it.kind } })
        assertTrue(onUi { c.message }!!.contains("notes.txt"), "the text file is reported")
        assertEquals(6 * US_PER_SECOND, onUi { c.project.durationUs }, "2 s + 3 s photo + 1 s")
        assertEquals(240 to 426, onUi { c.project.clips[2].width to c.project.clips[2].height })

        // Split the first clip at 1 s and delete its second half.
        onUi { c.seek(US_PER_SECOND); c.split() }
        assertEquals(4, onUi { c.project.clips.size })
        onUi { c.deleteSelected() }
        assertEquals(5 * US_PER_SECOND, onUi { c.project.durationUs })
        onUi { c.undo() }
        assertEquals(6 * US_PER_SECOND, onUi { c.project.durationUs })
        onUi { c.redo() }
        assertEquals(3, onUi { c.project.clips.size })

        // Move the photo first; trim the last clip; mute.
        val photoId = onUi { c.project.clips.first { it.kind == ClipKind.Photo }.id }
        onUi { c.move(photoId, 0) }
        assertEquals(photoId, onUi { c.project.clips[0].id })
        val firstVideo = onUi { c.project.clips[1] }
        onUi { c.trim(firstVideo.id, 200_000, 900_000) }
        assertEquals(700_000L, onUi { c.project.clip(firstVideo.id)!!.durationUs })
        onUi { c.setMuted(firstVideo.id, true) }

        // Play the last second to the end.
        val total = onUi { c.project.durationUs }
        onUi { c.seek(total - US_PER_SECOND); c.play() }
        assertTrue(onUi { c.playing })
        waitFor("end of playback", 15) { !c.playing }
        assertEquals(total, onUi { c.positionUs })
        assertNotNull(onUi { c.frame })
        onUi { c.dispose() }
    }

    @Test
    fun pauseStopsAtOnceAndKeepsThePlace() {
        if (install == null) return
        val c = loaded()
        onUi { c.seek(0); c.play() }
        waitFor("playback under way", 15) { c.positionUs >= 400_000 }
        onUi { c.pause() }
        val at = onUi { c.positionUs }
        assertTrue(at in 400_000..2_500_000, "paused at $at")
        Thread.sleep(300)
        assertTrue(abs(onUi { c.positionUs } - at) < 1000, "stays paused")
        onUi { c.dispose() }
    }

    private fun music(): File {
        val m = File(dir, "song.m4a")
        ffmpeg("-filter_complex", "sine=f=330:d=8", "-c:a", "aac", m.path)
        return m
    }

    @Test
    fun textMusicTransitionsAndExport() {
        if (install == null) return
        val c = loaded()
        // A fade between the first two clips makes the video 0.5 s shorter.
        val second = onUi { c.project.clips[1].id }
        onUi { c.editTransition(second); c.setTransition(second, app.editorcut.desktop.core.video.Transition(app.editorcut.desktop.core.video.TransitionKind.Fade, 500_000)) }
        assertEquals(5_500_000L, onUi { c.project.durationUs })
        // A text at 1 s; typing, then undo removes the edit.
        onUi { c.seek(US_PER_SECOND); c.addText() }
        val text = assertNotNull(onUi { c.selectedText })
        onUi { c.updateText(text.id) { it.copy(text = "Hello") } }
        assertEquals("Hello", onUi { c.selectedText?.text })
        assertEquals(1, onUi { c.textsAt(1_500_000).size })
        assertEquals(0, onUi { c.textsAt(4_500_000).size })
        // Music at the playhead; a file without sound is refused.
        onUi { c.seek(0); c.importMusic(listOf(music(), File(dir, "sunset.png"))) }
        waitFor("music") { c.busy == null && c.project.music.size == 1 }
        assertTrue(onUi { c.message }!!.contains("sunset.png"))
        onUi { c.updateMusic(c.project.music[0].id) { it.copy(volume = 0.5f, fadeOutUs = 1_000_000) } }
        // Delete removes the selected music piece; undo brings it back.
        onUi { c.select(c.project.music[0].id); c.deleteSelected() }
        assertEquals(0, onUi { c.project.music.size })
        onUi { c.undo() }
        assertEquals(1, onUi { c.project.music.size })
        // Play across the transition.
        onUi { c.seek(1_700_000); c.play() }
        waitFor("playing past the transition", 15) { c.positionUs > 2_800_000 }
        onUi { c.pause() }

        // Export at 480p through the controller.
        val out = File(dir, "made.mp4")
        onUi { c.exportSettings = c.exportSettings.copy(resolution = app.editorcut.desktop.core.video.ExportResolution.P480); c.export(out) }
        assertTrue(onUi { c.exporting })
        waitFor("export", 120) { !c.exporting }
        val msg = onUi { c.message }.orEmpty()
        if (msg.contains("no H.264")) { println("No H.264 encoder: export part skipped"); return }
        assertEquals("Saved made.mp4", msg)
        assertEquals(out, onUi { c.lastExport })
        val info = runBlocking { app.editorcut.desktop.core.media.probe.MediaProbe(install).probe(out) }
        assertEquals(854 to 480, info.video[0].width to info.video[0].height)
        assertTrue(kotlin.math.abs(info.durationSeconds!! - 5.5) < 0.1, "length ${info.durationSeconds}")
        onUi { c.dispose() }
    }

    @Test
    fun screenshots() {
        if (install == null) return
        val c = loaded()
        onUi {
            c.setTransition(c.project.clips[1].id, app.editorcut.desktop.core.video.Transition(app.editorcut.desktop.core.video.TransitionKind.Wipe, 600_000))
            c.seek(500_000); c.addText()
            c.updateText(c.selectedText!!.id) { it.copy(text = "Summer 2026", scale = 1.6f, fadeUs = 300_000) }
            c.seek(0); c.importMusic(listOf(music()))
        }
        waitFor("music") { c.busy == null && c.project.music.size == 1 }
        onUi { c.select(c.project.texts[0].id); c.seek(1_200_000) }
        waitFor("preview at 1.2 s") { c.frame != null }
        Thread.sleep(500)
        val out = File("build/screenshots").apply { mkdirs() }
        fun shot(name: String, mode: ThemeMode) = render(File(out, "$name-${mode.code}.png")) {
            EditorCutTheme(mode) {
                AppShell(AppSettings(themeMode = mode), onSettingsChange = {}, nav = androidx.compose.runtime.remember { mutableStateOf(Destination.Video) }, video = c)
            }
        }
        shot("video-text", ThemeMode.Dark)
        // In the middle of the wipe, editing it.
        onUi { c.editTransition(c.project.clips[1].id); c.seek(c.project.startOf(1) + 300_000) }
        waitFor("transition picture") { c.frame != null }
        Thread.sleep(1500)
        shot("video-transition", ThemeMode.Light)
        onUi { c.select(c.project.music[0].id) }
        shot("video-music", ThemeMode.Dark)
        render(File(out, "video-export-dark.png")) {
            EditorCutTheme(ThemeMode.Dark) { app.editorcut.desktop.ui.video.ExportDialog(c, {}, {}) }
        }
        onUi { c.dispose() }
    }

    @Test
    fun veryLongVideoDoesNotBreakTheTimeline() {
        // 500 clips of 10 hours, fully zoomed in: wider than the window system can lay out if not limited.
        val c = onUi { VideoEditorController(scope) }
        val ten = 10 * 3600 * US_PER_SECOND
        val clips = List(500) { app.editorcut.desktop.core.video.Clip(0, "C:/v$it.mp4", ClipKind.Video, ten, 0, ten, 1920, 1080, true) }
        onUi { c.commit(app.editorcut.desktop.core.video.Timeline.add(app.editorcut.desktop.core.video.VideoProject(), clips)); c.zoom = 300f; c.seek(c.project.durationUs / 2) }
        render(File(dir, "long.png")) {
            EditorCutTheme(ThemeMode.Dark) {
                AppShell(AppSettings(themeMode = ThemeMode.Dark), onSettingsChange = {}, nav = androidx.compose.runtime.remember { mutableStateOf(Destination.Video) }, video = c)
            }
        }
        onUi { c.dispose() }
    }

    @Test
    fun draggingASliderWhilePlayingKeepsPlaying() {
        if (install == null) return
        val c = loaded()
        onUi { c.seek(0); c.play() }
        waitFor("playback under way", 15) { c.positionUs >= 200_000 }
        val id = onUi { c.project.clips[0].id }
        repeat(40) { k -> onUi { c.setVolume(id, 0.5f + k / 80f, live = true) }; Thread.sleep(10) }
        onUi { c.setVolume(id, 1.5f) }
        assertEquals(1.5f, onUi { c.project.clip(id)!!.volume })
        val before = onUi { c.positionUs }
        waitFor("playback goes on", 15) { c.playing && c.positionUs > before + 300_000 }
        onUi { c.dispose() }
    }

    private fun render(file: File, content: @Composable () -> Unit) {
        ImageComposeScene(width = 1280, height = 900, content = content).use { scene ->
            var image = scene.render(0L)
            for (frame in 1..30) image = scene.render(frame * 50_000_000L)
            file.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }
}

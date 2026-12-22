package app.editorcut.desktop.projects

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.video.ProjectFiles
import app.editorcut.desktop.core.video.ProjectStore
import app.editorcut.desktop.settings.AppSettings
import app.editorcut.desktop.ui.AppShell
import app.editorcut.desktop.ui.Destination
import app.editorcut.desktop.video.VideoEditorController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** New, open, save, recovery and missing files, with real media. Skipped when FFmpeg is not built. */
class ProjectsTest {
    private val install = FfmpegLocator.locate()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dir: File = Files.createTempDirectory("ec-projui").toFile().canonicalFile
    private val data = File(dir, "data")

    @AfterTest
    fun cleanup() { scope.cancel(); dir.deleteRecursively() }

    private fun ffmpeg(vararg args: String) {
        val p = ProcessBuilder(listOf(install!!.ffmpeg.path, "-hide_banner", "-v", "error", "-y") + args).redirectErrorStream(true).start()
        val text = p.inputStream.readAllBytes().decodeToString()
        check(p.waitFor() == 0) { text }
    }

    private fun video(name: String, seconds: Int = 2) = File(dir, name).apply {
        parentFile.mkdirs()
        ffmpeg("-filter_complex", "testsrc2=d=$seconds:s=320x180:r=15[v];sine=d=$seconds[a]", "-map", "[v]", "-map", "[a]", "-c:v", "mpeg4", "-c:a", "aac", path)
    }

    private fun waitFor(what: String, check: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + 30_000
        while (!withContext(Dispatchers.Main) { check() }) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    /** Windows refuses while FFmpeg still reads the file for the timeline pictures: waits for that. */
    private fun move(from: File, to: File) = waitFor("${from.name} to be free") { from.renameTo(to) }

    private fun <T> onUi(block: () -> T): T = runBlocking { withContext(Dispatchers.Main) { block() } }

    private fun controller(store: ProjectStore = ProjectStore(data)) = onUi {
        val v = VideoEditorController(scope).also { it.setEngine(install) }
        ProjectsController(scope, v, store, File(data, "media"), autosaveMs = 100)
    }

    private fun ProjectsController.add(vararg f: File) {
        val n = onUi { video.project.clips.size }
        onUi { video.import(f.toList()) }
        waitFor("clips") { video.busy == null && video.project.clips.size == n + f.size }
    }
    private fun ProjectsController.idle() = waitFor("project work") { work == null }

    @Test
    fun saveNewOpenAndTheQuestion() {
        if (install == null) return
        val p = controller()
        val out = File(dir, "trip.ecproj")
        assertFalse(onUi { p.unsaved })
        p.add(video("in/a.mp4"))
        assertTrue(onUi { p.unsaved })
        // Cancelled in the file dialog: nothing changes.
        onUi { p.save() }
        assertTrue(onUi { p.unsaved && p.file == null })
        onUi { p.chooseSaveFile = { out }; p.save() }
        p.idle()
        assertTrue(out.isFile)
        assertFalse(onUi { p.unsaved })
        assertEquals("trip", onUi { p.name })
        assertEquals(listOf("trip"), onUi { p.recent.map { it.name } })
        val first = onUi { p.video.project }

        // A change, then "New": asks first; Cancel keeps the work; Save saves and goes on.
        onUi { p.video.addText() }
        assertTrue(onUi { p.unsaved })
        onUi { p.new() }
        assertNotNull(onUi { p.pending })
        onUi { p.pendingCancel() }
        assertEquals(1, onUi { p.video.project.texts.size })
        onUi { p.new(); p.pendingSave() }
        waitFor("new project") { p.work == null && !p.video.hasClips }
        assertNull(onUi { p.file })
        assertFalse(onUi { p.unsaved || p.video.canUndo })

        // Open it again: the text is there, and undo does not go back to the empty project.
        onUi { p.open(out) }
        waitFor("opened") { p.work == null && p.video.hasClips }
        assertEquals(1, onUi { p.video.project.texts.size })
        assertEquals(first.clips, onUi { p.video.project.clips })
        assertFalse(onUi { p.unsaved || p.video.canUndo })
        // Undoing a change makes it "saved" again; "Don't save" throws the change away.
        onUi { p.video.addText() }
        onUi { p.video.undo() }
        assertFalse(onUi { p.unsaved })
        onUi { p.video.addText(); p.open(out) }
        onUi { p.pendingDiscard() }
        waitFor("opened again") { p.work == null && p.video.project.texts.size == 1 }

        // A damaged file leaves the open project alone.
        onUi { p.open(File(dir, "bad.ecproj").apply { writeText("x") }) }
        p.idle()
        assertTrue("not an EditorCut project" in onUi { p.message }!!)
        assertEquals(out, onUi { p.file })
        onUi { p.video.dispose() }
    }

    @Test
    fun recoveryAfterACrash() {
        if (install == null) return
        val recovery = File(data, "recovery")
        fun copies() = recovery.listFiles { f -> f.extension == "ecproj" && !f.name.startsWith(".") }.orEmpty()
        val p = controller()
        p.add(video("in/a.mp4"))
        waitFor("recovery copy") { copies().isNotEmpty() }
        val work = onUi { p.video.project }
        // The "crash": another app start finds a copy that no running app holds.
        copies().single().copyTo(File(dir, "kept.ecproj"))
        // Saving makes the copy unnecessary.
        onUi { p.chooseSaveFile = { File(dir, "s.ecproj") }; p.save() }
        p.idle()
        waitFor("copy deleted") { copies().isEmpty() }
        File(dir, "kept.ecproj").copyTo(File(recovery, "crashed.ecproj"))

        val q = controller()
        onUi { q.start() }
        waitFor("lost work") { q.lost != null }
        onUi { q.restoreLost() }
        waitFor("restored") { q.work == null && q.video.hasClips }
        assertEquals(work, onUi { q.video.project })
        assertTrue(onUi { q.unsaved && q.lost == null })
        assertFalse(File(recovery, "crashed.ecproj").exists())
        assertEquals(1, copies().size, "the restored work has its own copy")
        runBlocking { withContext(Dispatchers.Main) { q.close(); p.close() } }
        assertEquals(0, recovery.listFiles()!!.size)
        onUi { p.video.dispose(); q.video.dispose() }
    }

    @Test
    fun missingFilesPackedCopyAndScreens() {
        if (install == null) return
        val p = controller()
        val a = video("in/a.mp4"); val b = video("in/b.mp4", 3)
        p.add(a, b)
        val out = File(dir, "trip.ecproj")
        onUi { p.chooseSaveFile = { out }; p.save() }; p.idle()
        val packed = File(dir, "packed/copy.ecproj").apply { parentFile.mkdirs() }
        onUi { p.chooseSaveFile = { packed }; p.savePacked() }; p.idle()
        assertEquals(out, onUi { p.file }, "the open project stays the open project")

        // b was moved; a file with the same name but too short is not taken for it.
        val moved = File(dir, "elsewhere/deep/b.mp4").apply { parentFile.mkdirs() }
        move(b, moved)
        onUi { p.open(out) }
        waitFor("opened") { p.work == null && p.missing.isNotEmpty() }
        assertEquals(listOf(b.path), onUi { p.missing })
        shots("projects", p)
        val short = video("wrong/b.mp4", 1)
        onUi { p.findMissing(short.parentFile) }; p.idle()
        assertEquals(1, onUi { p.missing.size })
        onUi { p.findMissing(File(dir, "elsewhere")) }; p.idle()
        assertEquals(emptyList(), onUi { p.missing })
        assertEquals(moved.path, onUi { p.video.project.clips[1].path })
        assertTrue(onUi { p.unsaved })
        onUi { p.save() }; p.idle()

        // The packed copy opens without the originals; Save then asks for a place.
        a.delete(); moved.delete()
        onUi { p.open(packed) }
        waitFor("unpacked") { p.work == null && p.name == "copy" }
        assertEquals(emptyList(), onUi { p.missing })
        assertNull(onUi { p.file })
        waitFor("pictures") { p.video.strips.size == 2 && p.video.frame != null }
        var asked: File? = null
        onUi { p.video.addText(); p.chooseSaveFile = { asked = it; null }; p.save() }
        assertEquals("copy (2).ecproj", asked?.name, "the packed copy is not offered for replacing")
        assertTrue(ProjectFiles.fileName(onUi { p.video.project.clips[0].path }).startsWith("1-"))
        onUi { p.video.dispose() }
    }

    @Test
    fun nothingIsLostOnTheWay() {
        if (install == null) return
        val p = controller()
        val a = video("day1/clip.mp4"); val b = video("day2/clip.mp4")
        p.add(a, b)
        // A private file named by someone's project is never packed into a copy.
        val secret = File(dir, "taxes.mp4").apply { writeText("private notes") }
        onUi { p.video.commit(p.video.project.copy(clips = p.video.project.clips.map { it.copy(path = secret.path) })) }
        val leak = File(dir, "leak.ecproj")
        onUi { p.chooseSaveFile = { leak }; p.savePacked() }
        p.idle()
        assertTrue("taxes.mp4 is not a video" in onUi { p.message }!!)
        assertFalse(leak.exists())
        onUi { p.video.undo(); p.chooseSaveFile = { null } }

        // Stopping an export (as closing the app does) keeps the project and its question.
        onUi { p.video.export(File(dir, "out.mp4")) }
        assertTrue(onUi { p.video.exporting })
        runBlocking { withContext(Dispatchers.Main) { p.video.stopExport() } }
        assertFalse(onUi { p.video.exporting })
        assertTrue(onUi { p.unsaved })

        // "Don't save" asks once and goes on.
        var done = 0
        onUi { p.new { done++ }; p.pendingDiscard() }
        assertTrue(onUi { p.pending == null && !p.video.hasClips && done == 1 })

        // Files still being added are a change, and never land in the next project.
        onUi { p.video.import(listOf(a, b)); p.new() }
        assertNotNull(onUi { p.pending })
        onUi { p.pendingDiscard() }
        waitFor("import stopped") { p.video.busy == null }
        Thread.sleep(500)
        assertFalse(onUi { p.video.hasClips })

        // While a project file is worked on, changes are refused instead of lost.
        p.add(a, b)
        val out = File(dir, "x.ecproj")
        onUi { p.chooseSaveFile = { out }; p.save(); p.video.addText(); p.video.undo(); p.video.import(listOf(a)) }
        p.idle()
        assertFalse(onUi { p.unsaved || p.video.locked })
        assertEquals(2, onUi { p.video.project.clips.size })

        // Two missing files with one name each find their own.
        val moved = File(dir, "moved").apply { mkdirs() }
        move(a.parentFile, File(moved, "day1")); move(b.parentFile, File(moved, "day2"))
        onUi { p.open(out) }
        waitFor("opened") { p.work == null && p.missing.size == 2 }
        onUi { p.findMissing(moved) }
        p.idle()
        assertEquals(listOf("day1", "day2"), onUi { p.video.project.clips.map { File(it.path).parentFile.name } })

        // An old recovery copy of a project that was saved again later does not take its place.
        val store = ProjectStore(data)
        runBlocking { store.keep(onUi { p.video.project }, out) }
        val copy = File(data, "recovery").listFiles()!!.filter { it.extension == "ecproj" }.maxBy { it.lastModified() }
        val old = File(data, "recovery/old.ecproj")
        copy.copyTo(old)
        old.setLastModified(System.currentTimeMillis() - 3_600_000)
        out.setLastModified(System.currentTimeMillis())
        val q = controller()
        onUi { q.start() }
        waitFor("lost work") { q.lost != null }
        onUi { q.restoreLost() }
        waitFor("restored") { q.work == null && q.video.hasClips }
        assertNull(onUi { q.file })
        assertEquals("x restored", onUi { q.name })
        runBlocking { store.close(); withContext(Dispatchers.Main) { q.close(); p.close() } }
        onUi { p.video.dispose(); q.video.dispose() }
    }

    private fun shots(name: String, p: ProjectsController) {
        val out = File("build/screenshots").apply { mkdirs() }
        fun render(file: String, mode: ThemeMode, d: Destination) = runBlocking {
            withContext(Dispatchers.Main) {
                val content: @Composable () -> Unit = {
                    EditorCutTheme(mode) { AppShell(AppSettings(mode), {}, video = p.video, projects = p, nav = mutableStateOf(d)) }
                }
                ImageComposeScene(1280, 820) { content() }.use { s ->
                    var t = 0L
                    repeat(8) { s.render(t); t += 100_000_000L }
                    File(out, "$file.png").writeBytes(s.render(t).encodeToData(EncodedImageFormat.PNG)!!.bytes)
                }
            }
        }
        render("$name-light", ThemeMode.Light, Destination.Projects)
        render("$name-dark", ThemeMode.Dark, Destination.Projects)
        render("$name-home", ThemeMode.Light, Destination.Home)
        render("$name-video", ThemeMode.Dark, Destination.Video)
        onUi { p.video.addText(); p.new() }
        render("$name-ask", ThemeMode.Light, Destination.Video)
        onUi { p.pendingCancel(); p.video.undo() }
    }
}

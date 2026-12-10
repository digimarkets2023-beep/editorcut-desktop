package app.editorcut.desktop.photo

import app.editorcut.desktop.core.photo.BatchResult
import app.editorcut.desktop.core.photo.CropRect
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.core.photo.PhotoIo
import app.editorcut.desktop.core.photo.SaveOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Surface
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Drives the editor and converter the way the screens do, on the real UI thread. */
class PhotoControllersTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dir: File = Files.createTempDirectory("ec-ctl").toFile()

    @AfterTest
    fun cleanup() { scope.cancel(); dir.deleteRecursively() }

    private fun photoFile(name: String, w: Int, h: Int, f: PhotoFormat): File {
        val s = Surface.makeRasterN32Premul(w, h)
        s.canvas.clear(0xFF3366CC.toInt())
        return File(dir, name).apply { writeBytes(PhotoIo.encode(s.makeImageSnapshot(), SaveOptions(f))) }
    }

    private fun waitFor(what: String, check: () -> Boolean) = runBlocking {
        val end = System.currentTimeMillis() + 20_000
        while (!withContext(Dispatchers.Main) { check() }) {
            check(System.currentTimeMillis() < end) { "timed out waiting for $what" }
            Thread.sleep(20)
        }
    }

    private fun <T> onUi(block: () -> T): T = runBlocking { withContext(Dispatchers.Main) { block() } }

    @Test
    fun openEditUndoAndSave() {
        val src = photoFile("holiday.jpg", 400, 300, PhotoFormat.Jpeg)
        val c = onUi { PhotoEditorController(scope) }
        onUi { c.open(src) }
        waitFor("photo and preview") { c.photo != null && c.preview != null && c.busy == null }
        assertFalse(onUi { c.hasUnsavedChanges })

        onUi {
            c.commit(c.edits.rotateRight())
            c.commit(c.edits.copy(crop = CropRect(0f, 0f, 1f, 0.5f)))
        }
        assertEquals("300 x 200", onUi { c.outputSize.toString() })
        assertTrue(onUi { c.hasUnsavedChanges && c.canUndo })
        onUi { c.undo() }
        assertEquals("300 x 400", onUi { c.outputSize.toString() })
        onUi { c.redo() }

        // Opening another photo with unsaved edits asks first.
        val other = photoFile("other.png", 50, 50, PhotoFormat.Png)
        onUi { c.requestOpen(other) }
        assertEquals(other, onUi { c.pendingOpen })
        onUi { c.pendingOpen = null } // "Keep editing"

        val target = File(dir, "holiday-edited.png")
        assertEquals(File(dir, "holiday-edited.png"), onUi { c.suggestedSaveFile(PhotoFormat.Png) })
        onUi { c.save(target, SaveOptions(PhotoFormat.Png)) }
        waitFor("save") { c.busy == null && c.message != null }
        assertEquals("Saved holiday-edited.png", onUi { c.message })
        assertFalse(onUi { c.hasUnsavedChanges })
        val saved = PhotoIo.read(target)
        assertEquals(300, saved.width); assertEquals(200, saved.height)
        assertEquals(400, PhotoIo.read(src).width, "original untouched")

        // Damaged files give a message, not a crash, and keep the current photo.
        val bad = File(dir, "bad.jpg").apply { writeText("nope") }
        onUi { c.open(bad) }
        waitFor("error") { c.busy == null && c.message?.contains("not a photo") == true }
        assertEquals(src, onUi { c.file })

        onUi { c.requestOpen(other) }
        waitFor("other opens without asking (all saved)") { c.file == other && c.busy == null }
        assertNull(onUi { c.pendingOpen })
    }

    @Test
    fun convertFolder() {
        photoFile("a.png", 100, 80, PhotoFormat.Png)
        photoFile("b.bmp", 60, 60, PhotoFormat.Bmp)
        val c = onUi { ConvertController(scope) }
        onUi { c.addFolder(dir) }
        waitFor("folder scan") { c.inputs.size == 2 }
        assertEquals(File(dir.absoluteFile, "converted"), onUi { c.outputDir })
        onUi { c.options = c.options.copy(save = SaveOptions(PhotoFormat.Webp, 80)) }
        var finished: File? = null
        onUi { c.start { finished = it } }
        waitFor("conversion") { !c.running && c.results.size == 2 }
        assertNotNull(finished)
        assertEquals(2, onUi { c.succeeded })
        assertTrue(onUi { c.results.all { it is BatchResult.Done && it.output.extension == "webp" } })
        // Second run into the now existing (real) folder works and does not overwrite.
        onUi { c.start() }
        waitFor("second conversion") { !c.running && c.results.size == 2 }
        assertEquals(2, onUi { c.succeeded })
        assertTrue(File(dir, "converted/a (1).webp").isFile)
    }
}

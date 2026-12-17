package app.editorcut.desktop.photo

import app.editorcut.desktop.core.photo.BatchResult
import app.editorcut.desktop.core.photo.CropRect
import app.editorcut.desktop.core.photo.ImageLayer
import app.editorcut.desktop.core.photo.TextLayer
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

    @Test
    fun layersAddEditOrderUndoAndSave() {
        val src = photoFile("base.png", 400, 200, PhotoFormat.Png)
        val sticker = File(dir, "sticker.png").apply {
            val s = Surface.makeRasterN32Premul(50, 50); s.canvas.clear(0xFFFF0000.toInt())
            writeBytes(PhotoIo.encode(s.makeImageSnapshot(), SaveOptions(PhotoFormat.Png)))
        }
        val c = onUi { PhotoEditorController(scope) }
        onUi { c.open(src) }
        waitFor("photo") { c.photo != null && c.busy == null }

        onUi { c.addText() }
        val textId = onUi { c.selectedLayer }
        assertNotNull(textId)
        assertEquals(PanelTab.Layers, onUi { c.panel })
        onUi { c.addImageLayer(sticker) }
        waitFor("picture layer") { c.layers.size == 2 && c.busy == null }
        val imageId = onUi { c.selectedLayer!! }
        assertTrue(onUi { c.layers.last() } is ImageLayer)

        // Live drag makes no undo step until commit.
        onUi { c.updateLayer(imageId, live = true) { it.with(x = 0.1f) } }
        onUi { c.updateLayer(imageId, live = true) { it.with(x = 0.125f) } }
        onUi { c.commit() }
        onUi { c.undo() }
        assertEquals(0.5f, onUi { c.layer(imageId)!!.x })
        onUi { c.redo() }
        assertEquals(0.125f, onUi { c.layer(imageId)!!.x })

        // Order, hide, duplicate, delete.
        onUi { c.moveLayer(imageId, up = false) }
        assertEquals(imageId, onUi { c.layers.first().id })
        onUi { c.updateLayer(textId!!) { (it as TextLayer).copy(text = "Hi") } }
        onUi { c.duplicateLayer(textId!!) }
        assertEquals(3, onUi { c.layers.size })
        onUi { c.removeLayer(c.selectedLayer!!) }
        assertEquals(2, onUi { c.layers.size })
        assertNull(onUi { c.selectedLayer })

        // Saved file has the red picture at 1/8 of the width, the middle row.
        val out = File(dir, "with-layers.png")
        onUi { c.save(out, SaveOptions(PhotoFormat.Png)) }
        waitFor("save") { c.busy == null && out.isFile }
        val px = PhotoIo.read(out).image
        val bmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(px.width, px.height) }
        px.readPixels(bmp)
        assertEquals(0xFFFF0000.toInt(), bmp.getColor(50, 100))
        assertEquals(0xFF3366CC.toInt(), bmp.getColor(350, 20))

        // Undo all removes every layer; opening a photo clears the selection.
        onUi { c.resetAll() }
        assertTrue(onUi { c.layers.isEmpty() })
    }

    @Test
    fun layerLimitAndBadPicture() {
        val src = photoFile("base.png", 100, 100, PhotoFormat.Png)
        val c = onUi { PhotoEditorController(scope) }
        onUi { c.open(src) }
        waitFor("photo") { c.photo != null && c.busy == null }
        onUi { repeat(60) { c.addText() } }
        assertEquals(app.editorcut.desktop.core.photo.Layers.MAX_LAYERS, onUi { c.layers.size })
        assertNotNull(onUi { c.message })
        onUi { c.resetAll(); c.message = null }
        val junk = File(dir, "junk.png").apply { writeBytes(ByteArray(64) { 7 }) }
        onUi { c.addImageLayer(junk) }
        waitFor("error") { c.message != null && c.busy == null }
        assertTrue(onUi { c.layers.isEmpty() })
    }

    @Test
    fun removeBackgroundUndoAndSave() {
        val src = File(dir, "ball.jpg").apply {
            val surf = Surface.makeRasterN32Premul(400, 300)
            surf.canvas.clear(0xFFE8E8E0.toInt())
            surf.canvas.drawCircle(200f, 150f, 90f, org.jetbrains.skia.Paint().apply { color = 0xFFD03020.toInt(); isAntiAlias = true })
            writeBytes(PhotoIo.encode(surf.makeImageSnapshot(), SaveOptions(PhotoFormat.Jpeg)))
        }
        val engine = app.editorcut.desktop.core.ai.AiEngine(app.editorcut.desktop.core.ai.ModelStore(File(dir, "models")))
        val c = onUi { PhotoEditorController(scope, engine) }
        onUi { c.open(src) }
        waitFor("photo") { c.photo != null && c.busy == null }
        waitFor("models checked") { app.editorcut.desktop.core.ai.AiModels.U2NETP.id in c.readyModels }
        // Crop first: the AI works on the cropped picture and the crop is built in afterwards.
        onUi { c.commit(c.edits.copy(crop = CropRect(0.1f, 0f, 0.9f, 1f))) }
        onUi { c.removeBackground(app.editorcut.desktop.core.ai.AiModels.U2NETP) }
        waitFor("AI done") { c.aiTask == null && c.edits.base != null }
        assertEquals(320, onUi { c.outputSize!!.width })
        assertTrue(onUi { c.edits.crop.isFull })
        assertEquals(PhotoFormat.Png, onUi { c.saveOptions.format })
        val out = File(dir, "cut.png")
        onUi { c.save(out, c.saveOptions) }
        waitFor("save") { c.busy == null && out.isFile }
        val img = PhotoIo.read(out).image
        val bmp = org.jetbrains.skia.Bitmap().apply { allocN32Pixels(img.width, img.height) }
        img.readPixels(bmp)
        assertEquals(320, img.width)
        assertTrue((bmp.getColor(160, 150) ushr 24) > 200, "ball kept")
        assertTrue((bmp.getColor(3, 3) ushr 24) < 60, "background gone")
        // Undo brings back the crop and the original picture.
        onUi { c.undo() }
        assertNull(onUi { c.edits.base })
        assertFalse(onUi { c.edits.crop.isFull })
        engine.close()
    }

    @Test
    fun aiCanBeStoppedAndRefusesHugeResults() {
        val src = photoFile("big.png", 17000, 100, PhotoFormat.Png)
        val engine = app.editorcut.desktop.core.ai.AiEngine(app.editorcut.desktop.core.ai.ModelStore(File(dir, "models")))
        val c = onUi { PhotoEditorController(scope, engine) }
        onUi { c.open(src) }
        waitFor("photo") { c.photo != null && c.busy == null }
        assertNull(onUi { c.upscaledSize(4) }, "68000 px wide is refused")
        assertNotNull(onUi { c.upscaledSize(2) })
        // Not downloaded: a clear message, nothing changes.
        onUi { c.upscale(app.editorcut.desktop.core.ai.AiModels.byId("esrgan-fast")!!, 2) }
        waitFor("message") { c.aiTask == null && c.message != null }
        assertNull(onUi { c.edits.base })
        engine.close()
    }

    @Test
    fun onlyAFewAiPicturesAreKeptForUndo() {
        val src = photoFile("small.png", 64, 48, PhotoFormat.Png)
        val c = onUi { PhotoEditorController(scope) }
        onUi { c.open(src) }
        waitFor("photo") { c.photo != null && c.busy == null }
        repeat(6) { i ->
            val img = Surface.makeRasterN32Premul(64, 48).run { canvas.clear(0xFF000000.toInt() or i); makeImageSnapshot() }
            onUi { c.commit(c.edits.withBase(app.editorcut.desktop.core.photo.LayerImage("AI $i", img))) }
        }
        var undos = 0
        while (onUi { c.canUndo }) { onUi { c.undo() }; undos++ }
        // 3 AI pictures stay reachable: the newest and two undo steps back; older steps are gone.
        assertEquals(PhotoEditorController.MAX_AI_PICTURES - 1, undos)
        assertNotNull(onUi { c.edits.base })
    }
}

package app.editorcut.desktop.photo

import app.editorcut.desktop.core.ai.AiEngine
import app.editorcut.desktop.core.ai.ModelStore
import app.editorcut.desktop.core.ai.edit.AiEditor
import app.editorcut.desktop.core.ai.edit.EditTool
import app.editorcut.desktop.core.ai.edit.Question
import app.editorcut.desktop.core.ai.edit.Step
import app.editorcut.desktop.core.ai.edit.Tint
import app.editorcut.desktop.core.designsystem.i18n.Tr
import app.editorcut.desktop.core.photo.CropRect
import app.editorcut.desktop.core.photo.PhotoEdits
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.core.photo.PhotoGeometry
import app.editorcut.desktop.core.photo.PhotoIo
import app.editorcut.desktop.core.photo.Resize
import app.editorcut.desktop.core.photo.SaveOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Color
import org.jetbrains.skia.Paint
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

/** "Tell the AI what you want" the way the screen drives it. Only the built-in model is used; nothing is downloaded. */
class AiPlanTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val dir: File = Files.createTempDirectory("ec-plan").toFile()
    private val c = onUi { PhotoEditorController(scope, AiEngine(ModelStore(File(dir, "models")))) }
    private val p get() = c.aiPlan!!

    @AfterTest
    fun cleanup() { scope.cancel(); dir.deleteRecursively() }

    private fun <T> onUi(block: () -> T): T = runBlocking { kotlinx.coroutines.withTimeout(30_000) { withContext(Dispatchers.Main) { block() } } }

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 60_000
        while (!onUi(check)) { check(System.currentTimeMillis() < end) { "timed out waiting for $what" }; Thread.sleep(20) }
    }

    private fun open(w: Int = 400, h: Int = 300) {
        val s = Surface.makeRasterN32Premul(w, h)
        s.canvas.clear(Color.makeRGB(90, 150, 220))
        s.canvas.drawCircle(w / 2f, h / 2f, h / 3.5f, Paint().apply { color = Color.makeRGB(230, 90, 40) })
        val f = File(dir, "photo-$w.jpg").apply { writeBytes(PhotoIo.encode(s.makeImageSnapshot(), SaveOptions(PhotoFormat.Jpeg))) }
        onUi { c.open(f) }
        waitFor("photo") { c.photo != null && c.busy == null }
    }

    private fun plan(text: String) { onUi { p.plan(text) }; waitFor("plan for $text") { p.planned == text } }
    private fun run() { onUi { p.run() }; waitFor("run") { c.aiTask == null && p.steps.none { it.state == PlannedStep.State.Running || it.state == PlannedStep.State.Waiting } } }

    @Test
    fun ordinaryStepsAreOrdinaryEdits() {
        open()
        plan("make it warmer, black and white, mirror it and crop it to a square")
        assertEquals(setOf(EditTool.Warmer, EditTool.BlackWhite, EditTool.Mirror, EditTool.Square), onUi { p.steps.map { it.step.tool }.toSet() })
        assertTrue(onUi { p.needs.isEmpty() && p.canRun })
        run()
        assertTrue(onUi { p.steps.all { it.state == PlannedStep.State.Done } })
        val e = onUi { c.edits }
        assertTrue(e.adjust.temperature > 0.3f && e.look == "mono" && e.flipH && e.base == null)
        assertEquals(PhotoGeometry.Size(300, 300), onUi { c.outputSize })
        // Every step can be undone on its own.
        onUi { c.undo() }
        assertEquals(PhotoGeometry.Size(400, 300), onUi { c.outputSize })
        assertTrue(onUi { c.edits.flipH })
        repeat(3) { onUi { c.undo() } }
        assertTrue(onUi { c.edits.isIdentity })
    }

    @Test
    fun cutOutOnWhiteStaysWhiteAfterAColourStep() {
        open()
        plan("make it warmer, cut it out and put it on white")
        run()
        assertEquals(listOf(PlannedStep.State.Done, PlannedStep.State.Done), onUi { p.steps.map { it.state } }, onUi { c.message })
        val base = assertNotNull(onUi { c.edits.base }).image
        val px = org.jetbrains.skia.Bitmap().use { b -> b.allocN32Pixels(base.width, base.height); base.readPixels(b); b.getColor(3, 3) }
        assertTrue(listOf(16, 8, 0).all { (px shr it and 255) > 235 }, "%08x".format(px))
        assertTrue(onUi { c.edits.adjust.isIdentity })
        // See-through instead: a format that can keep it is chosen.
        onUi { c.resetAll(); p.change(p.steps.last().id) { it.copy(tint = null) } }
        run()
        assertEquals(PhotoFormat.Png, onUi { c.saveOptions.format })
    }

    @Test
    fun stepsCanBeChangedMovedAddedAndRemoved() {
        open()
        plan("sharpen it and make it brighter")
        val ids = onUi { p.steps.map { it.id } }
        onUi { p.move(ids[1], -1) }
        assertEquals(listOf(ids[1], ids[0]), onUi { p.steps.map { it.id } })
        onUi { p.move(ids[1], -1) } // already first: nothing happens
        onUi { p.change(ids[0]) { it.copy(strength = 3) }; p.add(Step(EditTool.Enlarge)); p.add(Step(EditTool.Darker)) }
        assertEquals(EditTool.Enlarge, onUi { p.steps.last().step.tool }, "enlarging stays last")
        onUi { p.add(Step(EditTool.Erase)) }
        assertFalse(onUi { p.canRun }, "nothing was said about what to remove")
        val erase = onUi { p.steps.first { it.step.tool == EditTool.Erase }.id }
        onUi { p.rename(erase, "car") }
        assertTrue(onUi { p.canRun })
        // Models are missing: the user is asked first, and nothing runs or is downloaded before the answer.
        onUi { p.run() }
        assertTrue(onUi { p.askDownload && c.aiTask == null && p.needs.any { it.id == "lama" } && p.needs.any { it.id == "owlv2" } })
        onUi { p.askDownload = false; p.remove(erase) }
        assertEquals(4, onUi { p.steps.size })
        onUi { repeat(20) { p.add(Step(EditTool.Darker)) } }
        assertEquals(8, onUi { p.steps.size })
    }

    @Test
    fun oneShortQuestionWhenSomethingIsUnclear() {
        plan("remove")
        assertEquals(Question.WhatToRemove, onUi { p.question })
        onUi { p.answerThing("Hund") }
        waitFor("answer") { p.steps.size == 1 }
        assertNull(onUi { p.question })
        assertEquals("dog" to "Hund", onUi { p.steps.single().step.let { it.thing to it.shown } })
        assertFalse(onUi { p.canRun }, "no photo yet")
        plan("make the car another colour")
        if (onUi { p.question } == Question.WhichColour) { onUi { p.answerColour(Tint.Green) }; waitFor("colour") { p.steps.isNotEmpty() }; assertEquals(Tint.Green, onUi { p.steps.single().step.tint }) }
        onUi { p.plan("qwertz asdf") }
        waitFor("not understood") { p.question == Question.NotUnderstood }
    }

    @Test
    fun theNewestWishWins() {
        repeat(40) {
            onUi { p.plan("make the car another colour, sharpen it and remove the people in the background") }
            if (it % 2 == 0) Thread.sleep(1)
            onUi { p.plan("make it darker") }
            waitFor("newest") { p.planned == "make it darker" }
            Thread.sleep(3)
            assertEquals(listOf(EditTool.Darker), onUi { p.steps.map { s -> s.step.tool } })
        }
    }

    @Test
    fun anotherPhotoEndsTheRun() {
        open()
        plan("cut it out")
        onUi { p.run() }
        open(320, 240)
        waitFor("end") { c.aiTask == null }
        assertNull(onUi { c.edits.base }, "the old result must not land on the new photo")
        assertEquals(listOf(PlannedStep.State.Waiting), onUi { p.steps.map { it.state } })
    }

    @Test
    fun squareKeepsTheMiddleOfACrop() {
        val e = AiPlan.simpleEdit(PhotoEdits(crop = CropRect(0.5f, 0f, 1f, 1f), resize = Resize.Exact(50, 50)), Step(EditTool.Square)) { x -> PhotoGeometry.outputSize(1000, 200, x) }
        assertEquals(PhotoGeometry.Size(200, 200), PhotoGeometry.outputSize(1000, 200, e))
        assertEquals(0.75f, (e.crop.left + e.crop.right) / 2, 0.001f)
    }

    @Test
    fun everyAppLanguageHasWords() {
        // A German and a Hebrew request, with the codes the app uses for its own language.
        assertEquals(EditTool.Erase, AiEditor.planner.plan("Entferne das Auto", AiPlan.plannerLanguage("de")).steps.single().tool)
        val known = AiEditor::class.java.getResourceAsStream("/ai_edit/words.tsv")!!.bufferedReader().readLines().map { it.substringBefore('\t') }.toSet()
        assertEquals(emptyList(), Tr.languages.map { AiPlan.plannerLanguage(it.first) }.filter { it !in known })
    }
}

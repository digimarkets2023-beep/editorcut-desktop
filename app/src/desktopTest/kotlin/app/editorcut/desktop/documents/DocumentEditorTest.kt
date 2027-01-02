package app.editorcut.desktop.documents

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.use
import androidx.compose.ui.ExperimentalComposeUiApi
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.core.documents.Area
import app.editorcut.desktop.core.documents.LineStyle
import app.editorcut.desktop.core.documents.NoteMark
import app.editorcut.desktop.core.documents.PlainDocument
import app.editorcut.desktop.core.documents.ShapeMark
import app.editorcut.desktop.core.documents.Spot
import app.editorcut.desktop.core.documents.TextMark
import app.editorcut.desktop.core.documents.Word
import app.editorcut.desktop.core.documents.WordsMark
import app.editorcut.desktop.core.documents.WriteOptions
import app.editorcut.desktop.settings.AppSettings
import app.editorcut.desktop.ui.AppShell
import app.editorcut.desktop.ui.Destination
import app.editorcut.desktop.ui.documents.toPage
import app.editorcut.desktop.ui.documents.wordLines
import app.editorcut.desktop.ui.documents.withHeight
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.swing.Swing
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

@OptIn(ExperimentalComposeUiApi::class)
class DocumentEditorTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private val folder = Files.createTempDirectory("ec-docs").toFile()
    private val root = File(folder, "work")
    private val c = DocumentController(scope, root)

    @AfterTest fun clean() { runBlocking { withContext(Dispatchers.Swing) { c.closeAll() } }; scope.cancel(); folder.deleteRecursively() }

    private fun on(block: () -> Unit) = runBlocking { withContext(Dispatchers.Swing) { block() } }
    private fun waitFor(what: String, ok: () -> Boolean) {
        val end = System.nanoTime() + 30_000_000_000
        while (true) { var yes = false; on { yes = ok() }; if (yes) return; if (System.nanoTime() > end) error("Timed out: $what (${c.message})"); Thread.sleep(20) }
    }
    private fun pdf(name: String, text: String) = File(folder, name).also { PlainDocument.toPdf(PlainDocument.markdown(text), it) }
    private fun open(f: File) { on { c.open(f) }; waitFor("open ${f.name}") { c.work == null }; assertEquals(f, c.file, c.message) }

    @Test
    fun editUndoSaveAndOpenAgain() {
        val source = pdf("a.pdf", "# Report\n\nHello world\n" + "line\n".repeat(90))
        val before = source.readBytes()
        open(source)
        assertTrue(c.doc!!.pages.size >= 2)
        assertFalse(c.unsaved)
        val first = c.doc!!.pages[0]
        on {
            c.add(first, TextMark(c.newId(), Area(0.1f, 0.5f, 0.5f, 0.55f), "added", 0.03f, 0xFF000000.toInt()))
            val m = c.selectedMark as TextMark
            "typing".forEachIndexed { i, _ -> c.change(first.id, m.copy(text = "typing".take(i + 1)), "${m.id} text") }
        }
        on { c.undo() }
        assertEquals("added", (c.marks(first).single() as TextMark).text, "typing is one undo step")
        on { c.redo(); c.turnPage(1, 1); c.movePage(1, 0); c.commit(c.doc!!.copy(pageNumbers = true)) }
        assertTrue(c.unsaved)
        val out = File(folder, "out.pdf")
        on { c.savePdf(out, WriteOptions()) }
        waitFor("save") { c.work == null }
        assertFalse(c.unsaved, c.message)
        assertTrue(before.contentEquals(source.readBytes()), "the original was changed")
        val work = root.listFiles()!!.single()
        open(out)
        assertFalse(work.exists(), "private copies of the closed document are still there")
        assertTrue(folder.listFiles()!!.none { it.name.endsWith(".part") })
    }

    @Test
    fun joinSplitAndKeepExistingFiles() {
        open(pdf("a.pdf", "one"))
        on { c.addPages(listOf(pdf("b.pdf", "two"), pdf("c.pdf", "three"))) }
        waitFor("add") { c.work == null }
        assertEquals(3, c.doc!!.pages.size)
        val kept = File(folder, "s-2.pdf").apply { writeText("mine") }
        on { c.savePdf(File(folder, "s.pdf"), WriteOptions(), listOf(listOf(0), listOf(1, 2))) }
        waitFor("split") { c.work == null }
        assertEquals("mine", kept.readText())
        assertTrue(File(folder, "s-1.pdf").isFile && File(folder, "s-2 (1).pdf").isFile, folder.list()!!.joinToString())
    }

    @Test
    fun aLockedFileAsksForItsPassword() {
        open(pdf("a.pdf", "secret"))
        val locked = File(folder, "locked.pdf")
        on { c.savePdf(locked, WriteOptions(password = "abc")) }
        waitFor("save") { c.work == null }
        on { c.open(locked) }
        waitFor("question") { c.locked != null && c.work == null }
        assertEquals("a.pdf", c.file!!.name, "the open document stays until the password is right")
        on { c.unlock("no") }
        waitFor("question again") { c.locked != null && c.passwordWrong && c.work == null }
        on { c.unlock("abc") }
        waitFor("open") { c.file == locked && c.work == null }
        assertTrue(c.hadPassword, "the save dialog warns that a copy has no password")
        File(folder, "work").walk().filter { it.isDirectory && it.name.first().isDigit() }.forEach { d ->
            val rights = runCatching { java.nio.file.Files.getPosixFilePermissions(d.toPath()) }.getOrNull() ?: return@forEach
            assertEquals("rwx------", java.nio.file.attribute.PosixFilePermissions.toString(rights), "private copies are only for the user")
        }
        open(pdf("b.pdf", "open"))
        assertTrue(!c.hadPassword)
    }

    @Test
    fun brokenFilesDoNoHarm() {
        open(pdf("a.pdf", "fine"))
        on { c.open(File(folder, "bad.pdf").apply { writeText("%PDF-1.4 no") }) }
        waitFor("message") { c.work == null && c.message != null }
        assertEquals("a.pdf", c.file!!.name)
        on { c.open(File(folder, "gone.pdf")) }
        waitFor("message") { c.work == null && c.message!!.contains("not found") }
        assertEquals(1, root.listFiles()!!.size)
    }

    @Test
    fun textIsEditedSavedAndExported() {
        open(File(folder, "n.md").apply { writeText("# Title") })
        on { c.setText("# Title\n\nmore") }
        on { c.saveText(File(folder, "n2.md")) }
        waitFor("save") { c.work == null }
        assertEquals("# Title\n\nmore", File(folder, "n2.md").readText())
        on { c.exportText(File(folder, "n.pdf")) }
        waitFor("export") { c.work == null }
        open(File(folder, "n.pdf"))
    }

    @Test
    fun leftOversOfEndedRunsAreDeletedOthersAreKept() {
        val dead = ProcessBuilder(ProcessHandle.current().info().command().get(), "-version").start().also { it.waitFor() }.pid()
        val old = File(root, "$dead-1").apply { mkdirs(); File(this, "x.pdf").writeText("x") }
        val other = File(root, "${ProcessHandle.current().parent().map { it.pid() }.orElse(1)}-2").apply { mkdirs() }
        val foreign = File(root, "notes").apply { mkdirs() }
        c.cleanUp()
        assertFalse(old.exists())
        assertTrue(other.exists() && foreign.exists())
    }

    @Test
    fun placesOnTurnedPages() {
        val s = IntSize(200, 100)
        assertEquals(Spot(0.25f, 0.5f), toPage(Offset(50f, 50f), s, 0))
        assertEquals(Spot(0f, 1f), toPage(Offset(0f, 0f), s, 1), "turned right, the lower left corner is at the top left")
        assertEquals(Spot(1f, 1f), toPage(Offset(0f, 0f), s, 2))
        assertEquals(Spot(1f, 0f), toPage(Offset(0f, 0f), s, 3))
    }

    @Test
    fun wordsAreMarkedLineByLine() {
        fun w(t: String, x: Float, y: Float) = Word(t, Area(x, y, x + 0.1f, y + 0.02f))
        val words = listOf(w("a", 0.1f, 0.1f), w("b", 0.25f, 0.1f), w("c", 0.1f, 0.13f), w("d", 0.25f, 0.13f))
        val lines = wordLines(words, Spot(0.3f, 0.11f), Spot(0.12f, 0.14f))
        assertEquals(2, lines.size)
        assertEquals(0.25f, lines[0].left)
        assertEquals(0.2f, lines[1].right)
        assertEquals(emptyList(), wordLines(emptyList(), Spot(0f, 0f), Spot(1f, 1f)))
    }

    /** Real mouse drags on the page: draw a rectangle, move it, mark words. */
    @Test
    fun theMouseDrawsAndMoves() {
        open(pdf("m.pdf", "Hello mouse"))
        val page = c.doc!!.pages[0]
        runBlocking {
            withContext(Dispatchers.Swing) {
                ImageComposeScene(1280, 820, coroutineContext = coroutineContext) {
                    EditorCutTheme(ThemeMode.Light) { AppShell(AppSettings(ThemeMode.Light), {}, documents = c, nav = mutableStateOf(Destination.Documents)) }
                }.use { scene ->
                    var t = 0L
                    suspend fun frames(n: Int = 20) = repeat(n) { scene.render(t); t += 16_000_000; kotlinx.coroutines.delay(5) }
                    suspend fun drag(a: Offset, b: Offset) {
                        scene.sendPointerEvent(PointerEventType.Move, a); frames(2)
                        scene.sendPointerEvent(PointerEventType.Press, a, button = PointerButton.Primary, buttons = PointerButtons(isPrimaryPressed = true)); frames(2)
                        for (i in 1..5) { scene.sendPointerEvent(PointerEventType.Move, a + (b - a) * (i / 5f), buttons = PointerButtons(isPrimaryPressed = true)); frames(2) }
                        scene.sendPointerEvent(PointerEventType.Release, b, button = PointerButton.Primary); frames(5)
                    }
                    frames(60)
                    c.tool = DocTool.Rectangle; c.filled = true; frames()
                    drag(Offset(400f, 450f), Offset(600f, 550f))
                    val shape = c.marks(page).single() as ShapeMark
                    assertTrue(shape.to.x - shape.from.x in 0.2f..0.4f, "$shape")
                    c.tool = DocTool.Select; frames()
                    drag(Offset(500f, 500f), Offset(560f, 520f))
                    val moved = c.marks(page).single() as ShapeMark
                    assertTrue(moved.from.x > shape.from.x + 0.05f && moved.from.y > shape.from.y, "$moved")
                    assertEquals(shape.to.x - shape.from.x, moved.to.x - moved.from.x, 0.001f)
                    assertEquals(shape.id, c.selected?.second)
                    c.tool = DocTool.Highlight; frames()
                    drag(Offset(325f, 272f), Offset(430f, 274f))
                    val words = c.marks(page).last() as WordsMark
                    assertEquals(1, words.lines.size)
                    assertTrue(words.lines[0].height < 0.05f, "$words")
                    c.tool = DocTool.Select; frames()
                    drag(Offset(560f, 520f), Offset(560f, 520f))
                    c.deleteSelected()
                    assertEquals(1, c.marks(page).size)
                }
            }
        }
    }

    @Test
    fun picturesForReview() {
        open(pdf("Annual report.pdf", "# Annual report\n\nThis year was **good**. Sales went up and everybody was happy.\n\n- more customers\n- fewer complaints\n\n" + "A longer paragraph about the year. ".repeat(60)))
        val p = c.doc!!.pages[0]
        on {
            c.add(p, WordsMark(c.newId(), LineStyle.Highlight, listOf(Area(0.09f, 0.135f, 0.4f, 0.155f)), 0xFFFFEB3B.toInt()))
            c.add(p, NoteMark(c.newId(), Area(0.9f, 0.05f, 0.945f, 0.082f), "check"))
            c.addSignature(listOf(listOf(Spot(0f, 40f), Spot(20f, 0f), Spot(40f, 40f), Spot(60f, 10f), Spot(120f, 30f))))
            c.add(p, TextMark(c.newId(), Area(0.55f, 0.06f, 0.88f, 0.1f), "Approved by Ada", 0.025f, 0xFF1565C0.toInt(), bold = true).withHeight(p))
        }
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) shot("documents-${mode.code}", mode)
        on { c.tool = DocTool.Highlight; c.selected = null; c.saveDialogOpen = true }
        shot("documents-save", ThemeMode.Light)
        on { c.saveDialogOpen = false }
        open(File(folder, "notes.md").apply { writeText("# Notes\n\nSome *slanted* and **bold** words.\n\n- one\n- two\n") })
        shot("documents-text", ThemeMode.Light)
    }

    private fun shot(name: String, mode: ThemeMode) = runBlocking {
        withContext(Dispatchers.Swing) {
            ImageComposeScene(1280, 820, coroutineContext = coroutineContext) {
                EditorCutTheme(mode) { AppShell(AppSettings(mode), {}, documents = c, nav = mutableStateOf(Destination.Documents)) }
            }.use { scene ->
                for (i in 0..60) { scene.render(i * 50_000_000L); kotlinx.coroutines.delay(15) }
                val png = assertNotNull(scene.render(4_000_000_000L).encodeToData(EncodedImageFormat.PNG)).bytes
                File("build/screenshots").mkdirs()
                File("build/screenshots/$name.png").writeBytes(png)
                assertTrue(png.size > 20_000)
            }
        }
        assertNull(c.work)
    }
}

package app.editorcut.desktop.documents

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.mascot.Cheers
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.documents.Area
import app.editorcut.desktop.core.documents.DocFont
import app.editorcut.desktop.core.documents.DocKind
import app.editorcut.desktop.core.documents.DocPage
import app.editorcut.desktop.core.documents.EditDoc
import app.editorcut.desktop.core.documents.FormBox
import app.editorcut.desktop.core.documents.Mark
import app.editorcut.desktop.core.documents.OpenResult
import app.editorcut.desktop.core.documents.PageImages
import app.editorcut.desktop.core.documents.PdfFile
import app.editorcut.desktop.core.documents.PdfWriter
import app.editorcut.desktop.core.documents.PictureMark
import app.editorcut.desktop.core.documents.PlainDocument
import app.editorcut.desktop.core.documents.SignatureMark
import app.editorcut.desktop.core.documents.Spot
import app.editorcut.desktop.core.documents.WriteOptions
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.core.photo.PhotoIo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

enum class DocTool(val label: String) {
    Select("Select"), Text("Text"), Highlight("Highlight"), Underline("Underline"), Strike("Strike out"), Pen("Draw"),
    Rectangle("Rectangle"), Oval("Oval"), Line("Line"), Arrow("Arrow"), Note("Note")
}

/**
 * The document being edited. The user's file is only read: pages come from private copies in a folder of this run, which
 * is deleted when the document is closed (and at the next start, should the app end unexpectedly).
 */
class DocumentController(private val scope: CoroutineScope, private val root: File?) {
    var file by mutableStateOf<File?>(null)
        private set
    var doc by mutableStateOf<EditDoc?>(null)
        private set
    /** Form fields by source file. */
    var forms by mutableStateOf<Map<String, List<FormBox>>>(emptyMap())
        private set
    var images by mutableStateOf<PageImages?>(null)
        private set

    class Work(val title: String, val mood: CuttoMood, val progress: Float? = null)
    var work by mutableStateOf<Work?>(null)
        private set
    private var job: Job? = null
    var message by mutableStateOf<String?>(null)

    /** A file that wants a password; [passwordWrong] after a failed try. */
    var locked by mutableStateOf<File?>(null)
        private set
    var passwordWrong by mutableStateOf(false)
        private set
    /** The open file had a password. Its copies only get one if the user types it, so the save dialog says so. */
    var hadPassword by mutableStateOf(false)
        private set
    private var lockedAction: ((String) -> Unit)? = null
    /** Waits for "Discard changes?". */
    var pendingOpen by mutableStateOf<(() -> Unit)?>(null)
    var linkToOpen by mutableStateOf<String?>(null)
    var saveDialogOpen by mutableStateOf(false)

    // ---- tools
    var tool by mutableStateOf(DocTool.Select)
    var color by mutableStateOf(0xFF1565C0.toInt())
    var markerColor by mutableStateOf(0xFFFFEB3B.toInt())
    var lineWidth by mutableStateOf(0.004f)
    var textSize by mutableStateOf(0.022f)
    var bold by mutableStateOf(false)
    var font by mutableStateOf(DocFont.Sans)
    var filled by mutableStateOf(false)
    var zoom by mutableStateOf(1f)
    /** The page shown most, by position. */
    var current by mutableStateOf(0)
    var selected by mutableStateOf<Pair<String, String>?>(null) // page id, mark id
    var field by mutableStateOf<Pair<String, FormBox>?>(null) // source, field
    /** The signature of this session. It is never written to disk except into the documents it is put on. */
    var signature: List<List<Spot>>? = null
        private set

    // ---- history
    private val past = ArrayDeque<EditDoc>()
    private val future = ArrayDeque<EditDoc>()
    private var lastKey: String? = null
    private var savedDoc: EditDoc? = null
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    val unsaved: Boolean get() = doc != null && doc !== savedDoc
    val busy: Boolean get() = work != null

    /** Records one change. Changes with the same [key] right after each other (typing, a slider) become one undo step. */
    fun commit(next: EditDoc, key: String? = null) {
        val now = doc ?: return
        if (next == now) return
        if (key == null || key != lastKey) {
            past.addLast(now)
            while (past.size > MAX_STEPS) past.removeFirst()
        }
        lastKey = key
        future.clear()
        doc = next
        sync()
    }

    fun undo() { val b = past.removeLastOrNull() ?: return; doc?.let(future::addLast); doc = b; lastKey = null; sync() }
    fun redo() { val n = future.removeLastOrNull() ?: return; doc?.let(past::addLast); doc = n; lastKey = null; sync() }

    private fun sync() {
        canUndo = past.isNotEmpty(); canRedo = future.isNotEmpty()
        val d = doc
        if (d != null) {
            current = current.coerceIn(0, (d.pages.size - 1).coerceAtLeast(0))
            selected?.let { (p, m) -> if (d.marks[p].orEmpty().none { it.id == m }) selected = null }
        }
    }

    // ---- open
    private var folder: File? = null
    private var made = 0
    private fun fresh(extension: String) = File(folder!!, "f${++made}.$extension")

    private suspend fun newFolder(): File = withContext(Dispatchers.IO) {
        val base = root ?: Files.createTempDirectory("editorcut-documents").toFile()
        File(base, "${ProcessHandle.current().pid()}-${System.nanoTime()}").also {
            check(it.mkdirs()) { "Cannot create a work folder" }
            ownerOnly(it)
        }
    }

    /** On a shared Linux or Mac computer nobody else may look into the private copies. (On Windows the data folder already is private.) */
    private fun ownerOnly(f: File) {
        val view = Files.getFileAttributeView(f.toPath(), java.nio.file.attribute.PosixFileAttributeView::class.java) ?: return
        view.setPermissions(java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"))
    }

    /** Left-over private copies of runs that ended unexpectedly. Another window of the app keeps its own. */
    fun cleanUp() {
        root?.listFiles()?.forEach { f ->
            val pid = f.name.substringBefore('-').toLongOrNull() ?: return@forEach
            if (pid != ProcessHandle.current().pid() && ProcessHandle.of(pid).map { it.isAlive }.orElse(false) != true) f.deleteRecursively()
        }
    }

    private fun task(title: String, mood: CuttoMood, block: suspend CoroutineScope.((Float) -> Unit) -> Unit) {
        if (work != null) return
        work = Work(title, mood)
        message = null
        job = scope.launch {
            try {
                block { p -> ensureActive(); scope.launch { work?.let { if (isActiveJob()) work = Work(it.title, it.mood, p) } } }
            } catch (e: CancellationException) {
                message = tr("Stopped.")
                throw e
            } catch (e: Problem) {
                message = trMessage(e.message); Cheers.oops(message!!)
            } catch (_: OutOfMemoryError) {
                message = tr("Not enough memory for this document.")
            } catch (_: Exception) {
                tr("This did not work. Your file was not changed.").let { message = it; Cheers.oops(it) }
            } finally {
                work = null
            }
        }
    }
    private fun isActiveJob() = job?.isActive == true
    fun cancel() { job?.cancel() }

    private class Problem(message: String) : Exception(message)

    fun requestOpen(f: File) { if (unsaved) pendingOpen = { open(f) } else open(f) }
    fun confirmPending() { val p = pendingOpen; pendingOpen = null; p?.invoke() }

    /** Opens PDF, text, Markdown, Word; a photo becomes a one-page PDF. */
    fun open(f: File, password: String? = null): Unit = task(tr("Opening {0}", f.name), CuttoMood.Scanning) {
        val before = folder
        val target = newFolder()
        try {
            folder = target
            val kind = withContext(Dispatchers.IO) { kindOf(f) }
            val opened: EditDoc
            val newForms: Map<String, List<FormBox>>
            if (kind == DocKind.Pdf) {
                val (pages, form) = bringIn(f, password) { pw -> open(f, pw) } ?: run { folder = before; target.deleteRecursively(); return@task }
                opened = EditDoc(f.name, f.name, DocKind.Pdf, pages)
                newForms = form
            } else {
                val text = withContext(Dispatchers.IO) { if (kind == DocKind.Word) PlainDocument.readWord(f) else PlainDocument.readText(f) }
                    ?: throw Problem(tr("{0} is not a document this app can open.", f.name))
                if (text.length > MAX_EDIT) throw Problem(tr("This text is too long to edit here."))
                opened = EditDoc(f.name, f.name, kind, text = text)
                newForms = emptyMap()
            }
            show(opened, f, newForms, before)
            hadPassword = password != null
        } catch (e: Throwable) {
            folder = before
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) { target.deleteRecursively() }
            throw e
        }
    }

    private suspend fun show(d: EditDoc, f: File?, newForms: Map<String, List<FormBox>>, before: File?) {
        val old = images
        val here = folder!!
        images = PageImages { File(here, it) }
        file = f; doc = d; savedDoc = d; forms = newForms
        past.clear(); future.clear(); lastKey = null
        selected = null; field = null; current = 0; zoom = 1f; tool = DocTool.Select; locked = null
        sync()
        old?.close()
        if (before != null && before != here) withContext(Dispatchers.IO) { before.deleteRecursively() }
    }

    fun newText(markdown: Boolean = true) {
        val start = {
            task(tr("Opening {0}", tr("New text")), CuttoMood.Thinking) {
                val before = folder
                folder = newFolder()
                show(EditDoc("new", tr("New text"), if (markdown) DocKind.Markdown else DocKind.Text), null, emptyMap(), before)
                hadPassword = false
            }
        }
        if (unsaved) pendingOpen = start else start()
    }

    private fun kindOf(f: File): DocKind {
        if (!f.isFile) throw Problem(tr("{0} was not found.", f.name))
        val head = f.inputStream().use { it.readNBytes(1024) }.toString(Charsets.ISO_8859_1)
        val ext = f.extension.lowercase()
        return when {
            "%PDF-" in head || ext in PhotoFormat.readableExtensions -> DocKind.Pdf
            PlainDocument.isWord(f) -> DocKind.Word
            ext in setOf("md", "markdown") -> DocKind.Markdown
            else -> DocKind.Text
        }
    }

    /** Copies a PDF or photo into the private folder. Null = waits for a password ([again] then continues). */
    private suspend fun CoroutineScope.bringIn(f: File, password: String?, again: (String) -> Unit): Pair<List<DocPage>, Map<String, List<FormBox>>>? = withContext(Dispatchers.IO) {
        val copy = fresh("pdf")
        if (f.length() > PdfFile.MAX_BYTES) throw Problem(tr("{0} is too big.", f.name))
        if (f.extension.lowercase() in PhotoFormat.readableExtensions) PhotoIo.read(f).image.let { photo -> try { PdfWriter.photoPage(photo, copy) } finally { photo.close() } }
        else f.copyTo(copy)
        ensureActive()
        when (val r = PdfFile.prepare(copy, password)) {
            is OpenResult.Ok -> r.pages to (if (r.form.isEmpty()) emptyMap() else mapOf(copy.name to r.form))
            OpenResult.NeedsPassword -> {
                copy.delete()
                scope.launch { passwordWrong = password != null; locked = f; lockedAction = again }
                null
            }
            OpenResult.TooBig -> throw Problem(tr("{0} is too big.", f.name))
            OpenResult.Broken -> throw Problem(tr("{0} is damaged or not a PDF.", f.name))
        }
    }

    fun unlock(password: String) { val a = lockedAction; locked = null; lockedAction = null; a?.invoke(password) }
    fun cancelUnlock() { locked = null; lockedAction = null }

    // ---- pages
    /** Adds the pages of other PDFs, and photos as pages, after the current page. */
    fun addPages(files: List<File>, password: String? = null) {
        if (doc?.kind != DocKind.Pdf || files.isEmpty()) return
        task(tr("Adding pages"), CuttoMood.Scanning) { progress ->
            val all = ArrayList<DocPage>()
            val newForms = HashMap<String, List<FormBox>>()
            files.forEachIndexed { i, f ->
                progress(i / files.size.toFloat())
                val rest = files.drop(i)
                val (pages, form) = bringIn(f, if (i == 0) password else null) { pw -> addPages(rest, pw) } ?: run { insert(all, newForms); return@task }
                all += pages; newForms += form
            }
            insert(all, newForms)
        }
    }

    private fun insert(pages: List<DocPage>, newForms: Map<String, List<FormBox>>) {
        val d = doc ?: return
        if (pages.isEmpty()) return
        if (d.pages.size + pages.size > PdfFile.MAX_PAGES) { message = tr("That would be too many pages."); return }
        forms = forms + newForms
        val at = (current + 1).coerceAtMost(d.pages.size)
        commit(d.copy(pages = d.pages.take(at) + pages + d.pages.drop(at)))
        current = at
    }

    private inline fun changePages(change: (MutableList<DocPage>) -> Unit) {
        val d = doc ?: return
        commit(d.copy(pages = d.pages.toMutableList().also(change)))
    }

    fun turnPage(i: Int, by: Int) = changePages { l -> l.getOrNull(i)?.let { l[i] = it.copy(turn = Math.floorMod(it.turn + by, 4)) } }
    fun movePage(from: Int, to: Int) = changePages { l -> if (from in l.indices && to in l.indices) { l.add(to, l.removeAt(from)); current = to } }
    fun blankPage(after: Int) = changePages { l ->
        val like = l.getOrNull(after)
        l.add((after + 1).coerceAtMost(l.size), DocPage("blank-${++made}", null, width = like?.width ?: 595f, height = like?.height ?: 842f, turn = like?.turn ?: 0))
        current = (after + 1).coerceAtMost(l.size - 1)
    }
    fun deletePage(i: Int) {
        if ((doc?.pages?.size ?: 0) < 2) { message = tr("A document needs at least one page."); return }
        changePages { l -> if (i in l.indices) l.removeAt(i) }
    }
    fun duplicatePage(i: Int) {
        val d = doc ?: return
        val page = d.pages.getOrNull(i) ?: return
        val copy = page.copy(id = "${page.id}~${++made}")
        commit(d.copy(pages = d.pages.toMutableList().apply { add(i + 1, copy) }, marks = d.marks[page.id]?.let { d.marks + (copy.id to it) } ?: d.marks))
        current = i + 1
    }

    // ---- marks
    fun newId() = "m${++made}"
    fun marks(page: DocPage): List<Mark> = doc?.marksOn(page).orEmpty()
    val selectedMark: Mark? get() = selected?.let { (p, m) -> doc?.marks?.get(p)?.firstOrNull { it.id == m } }

    fun add(page: DocPage, mark: Mark, select: Boolean = true) {
        val d = doc ?: return
        commit(d.withMarks(page, d.marksOn(page) + mark))
        if (select) { selected = page.id to mark.id; field = null }
    }

    fun change(pageId: String, mark: Mark, key: String? = null) {
        val d = doc ?: return
        val list = d.marks[pageId].orEmpty()
        commit(d.copy(marks = d.marks + (pageId to list.map { if (it.id == mark.id) mark else it })), key)
    }

    fun deleteSelected() {
        val (p, m) = selected ?: return
        val d = doc ?: return
        commit(d.copy(marks = d.marks + (p to d.marks[p].orEmpty().filterNot { it.id == m })))
        selected = null
    }

    fun setField(source: String, name: String, value: String) { doc?.let { commit(it.copy(form = it.form + ("$source|$name" to value)), "field $name") } }
    fun fieldValue(source: String, box: FormBox): String = doc?.form?.get("$source|${box.name}") ?: box.value

    /** In the middle of the current page, [ratio] = width / height. */
    private fun middle(page: DocPage, width: Float, ratio: Float): Area {
        val h = (width * page.width / ratio / page.height).coerceAtMost(0.9f)
        val w = h * page.height * ratio / page.width
        return Area(0.5f - w / 2, 0.5f - h / 2, 0.5f + w / 2, 0.5f + h / 2)
    }

    fun addPicture(f: File) {
        val page = doc?.pages?.getOrNull(current) ?: return
        task(tr("Opening {0}", f.name), CuttoMood.Scanning) {
            val (name, ratio) = withContext(Dispatchers.IO) {
                val photo = PhotoIo.read(f).image
                try {
                    val out = fresh(if (photo.isOpaque) "jpg" else "png")
                    out.writeBytes(PdfWriter.packed(photo, 2000))
                    out.name to photo.width.toFloat() / photo.height
                } finally { photo.close() }
            }
            tool = DocTool.Select
            add(page, PictureMark(newId(), middle(page, 0.4f, ratio), file = name))
        }
    }

    fun addStamp(words: String) {
        val page = doc?.pages?.getOrNull(current) ?: return
        tool = DocTool.Select
        add(page, PictureMark(newId(), middle(page, 0.35f, 4.2f), stamp = words, color = 0xFFC62828.toInt()))
    }

    /** [strokes] in any unit; they are fitted into their own frame. */
    fun addSignature(strokes: List<List<Spot>>) {
        val points = strokes.flatten()
        val page = doc?.pages?.getOrNull(current) ?: return
        if (points.size < 2) return
        val x = points.minOf { it.x }; val y = points.minOf { it.y }
        val w = (points.maxOf { it.x } - x).coerceAtLeast(1f); val h = (points.maxOf { it.y } - y).coerceAtLeast(w / 12)
        signature = strokes
        tool = DocTool.Select
        add(page, SignatureMark(newId(), middle(page, 0.3f, w / h), strokes.map { s -> s.map { Spot((it.x - x) / w, (it.y - y) / h) } }, 0xFF12205C.toInt(), w / h))
    }

    // ---- save
    fun suggested(extension: String): File {
        val f = file ?: File(System.getProperty("user.home"), tr("New text"))
        return File(f.absoluteFile.parentFile, f.nameWithoutExtension + (if (f.extension.equals(extension, true)) "-edited" else "") + ".$extension")
    }

    /** One file, or one for each part of [parts] ("name-1.pdf", "name-2.pdf"...). Nothing is ever half written. */
    fun savePdf(out: File, options: WriteOptions, parts: List<List<Int>>? = null) {
        val d = doc ?: return
        task(tr("Saving {0}", out.name), CuttoMood.Painting) { progress ->
            val here = folder!!
            val lists = parts ?: listOf(options.pages ?: d.pages.indices.toList())
            val names = withContext(Dispatchers.IO) {
                lists.mapIndexed { i, pages ->
                    val target = if (lists.size == 1) out else free(File(out.parentFile, "${out.nameWithoutExtension}-${i + 1}.pdf"))
                    val part = File(target.absoluteFile.parentFile, ".${target.name}.part")
                    try {
                        PdfWriter(here).write(d, part, options.copy(pages = pages)) { p -> progress((i + p) / lists.size) }
                        ensureActive()
                        move(part, target)
                    } catch (e: java.io.IOException) {
                        throw Problem(tr("The file could not be saved there. Try another folder."))
                    } finally { part.delete() }
                    target.name
                }
            }
            if (doc === d && lists.flatten().toSet().size == d.pages.size) savedDoc = d
            done(names)
        }
    }

    private fun free(f: File): File = generateSequence(0) { it + 1 }.map { n -> if (n == 0) f else File(f.parentFile, "${f.nameWithoutExtension} ($n).${f.extension}") }.first { !it.exists() }

    private fun move(from: File, to: File) { Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING) }

    private fun done(names: List<String>) {
        message = if (names.size == 1) tr("Saved {0}", names[0]) else tr("Saved {0} files", names.size)
        Cheers.done(message!!)
    }

    fun setText(text: String) { doc?.let { if (text.length <= MAX_EDIT) commit(it.copy(text = text), "typing") } }

    private fun paragraphs(d: EditDoc) = if (d.kind == DocKind.Text) PlainDocument.plain(d.text) else PlainDocument.markdown(d.text)

    fun saveText(out: File) {
        val d = doc ?: return
        task(tr("Saving {0}", out.name), CuttoMood.Painting) {
            withContext(Dispatchers.IO) { PhotoIo.writeAtomically(out, d.text.toByteArray()) }
            if (doc === d) savedDoc = d
            done(listOf(out.name))
        }
    }

    fun exportText(out: File) {
        val d = doc ?: return
        task(tr("Saving {0}", out.name), CuttoMood.Painting) { progress ->
            withContext(Dispatchers.IO) {
                val part = File(out.absoluteFile.parentFile, ".${out.name}.part")
                try { PlainDocument.toPdf(paragraphs(d), part) { ensureActive() }; move(part, out) } finally { part.delete() }
            }
            done(listOf(out.name))
        }
    }

    /** The text as PDF pages for the preview; null if it cannot be made. */
    suspend fun preview(): List<DocPage>? {
        val d = doc ?: return null
        return withContext(Dispatchers.IO) {
            val f = fresh("pdf")
            runCatching { PlainDocument.toPdf(paragraphs(d), f) { n -> if (n > 200) throw CancellationException("enough") ; if (!isActive) throw CancellationException("newer text") } }
            (if (f.isFile) PdfFile.prepare(f, null) as? OpenResult.Ok else null)?.pages
        }
    }

    suspend fun closeAll() {
        job?.cancel(); job?.join()
        images?.close(); images = null
        withContext(Dispatchers.IO) { folder?.deleteRecursively() }
        folder = null
    }

    companion object {
        const val MAX_EDIT = 400_000
        private const val MAX_STEPS = 200
        val extensions = setOf("pdf", "txt", "md", "markdown", "docx") + PhotoFormat.readableExtensions
    }
}

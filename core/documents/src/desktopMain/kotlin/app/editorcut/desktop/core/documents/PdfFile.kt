package app.editorcut.desktop.core.documents

import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.io.MemoryUsageSetting
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm
import org.apache.pdfbox.pdmodel.interactive.form.PDButton
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox
import org.apache.pdfbox.pdmodel.interactive.form.PDChoice
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField
import org.apache.pdfbox.text.PDFTextStripper
import org.apache.pdfbox.text.TextPosition
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.apache.pdfbox.Loader
import java.io.Writer
import kotlin.math.max

enum class FieldKind { Line, Lines, Check, Radio, Choice }

/** One box of a PDF form on a page. [onValue] is what a check box or radio button writes when it is ticked. */
data class FormBox(
    val name: String, val kind: FieldKind, val page: Int, val area: Area, val value: String,
    val options: List<String> = emptyList(), val onValue: String = ""
)

/** One word as it stands on the page. */
data class Word(val text: String, val area: Area)

data class WebLink(val area: Area, val address: String)

sealed interface OpenResult {
    data class Ok(val pages: List<DocPage>, val form: List<FormBox>) : OpenResult
    data object NeedsPassword : OpenResult
    data object TooBig : OpenResult
    data object Broken : OpenResult
}

object PdfFile {
    const val MAX_BYTES = 400L * 1024 * 1024
    const val MAX_PAGES = 3_000
    private const val MAX_FIELDS = 2_000
    private const val MEMORY = 24L * 1024 * 1024

    fun load(file: File, password: String = ""): PDDocument =
        Loader.loadPDF(file, password, MemoryUsageSetting.setupMixed(MEMORY).setTempDir(file.parentFile).streamCache)

    /**
     * Checks [file] and lists its pages. A file with a password is replaced by a private copy without it (the user's own
     * file is never touched). Anything that can start by itself is taken out of the private copy.
     */
    fun prepare(file: File, password: String?): OpenResult = guarded {
        if (file.length() > MAX_BYTES) return@guarded OpenResult.TooBig
        load(file, password.orEmpty()).use { doc ->
            if (doc.numberOfPages > MAX_PAGES) return@guarded OpenResult.TooBig
            if (doc.numberOfPages == 0) return@guarded OpenResult.Broken
            val locked = doc.isEncrypted
            // The page count is the file's own claim: count what is really there.
            if (doc.pages.asSequence().take(MAX_PAGES + 1).count() > MAX_PAGES) return@guarded OpenResult.TooBig
            val active = removeActiveContent(doc)
            val pages = doc.pages.mapIndexed { i, page ->
                val (w, h) = shownSize(page)
                DocPage(id = "${file.nameWithoutExtension}-$i", source = file.name, index = i, width = w, height = h)
            }
            val form = runCatching { fields(doc) }.getOrDefault(emptyList())
            if (locked || active) {
                doc.isAllSecurityToBeRemoved = true
                val clean = File(file.parentFile, file.name + ".part")
                doc.save(clean)
                doc.close()
                Files.move(clean.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            OpenResult.Ok(pages, form)
        }
    }

    private inline fun guarded(block: () -> OpenResult): OpenResult = try {
        block()
    } catch (_: InvalidPasswordException) {
        OpenResult.NeedsPassword
    } catch (e: kotlin.coroutines.cancellation.CancellationException) {
        throw e
    } catch (_: OutOfMemoryError) {
        OpenResult.TooBig
    } catch (_: Throwable) { // also StackOverflowError from endlessly nested files
        OpenResult.Broken
    }

    private val AA = COSName.getPDFName("AA")
    private val JAVASCRIPT = COSName.getPDFName("JavaScript")
    private val EMBEDDED = COSName.getPDFName("EmbeddedFiles")
    private val PA = COSName.getPDFName("PA")
    private val XFA = COSName.getPDFName("XFA")
    private val AF = COSName.getPDFName("AF")
    private val OUTLINES = COSName.getPDFName("Outlines")
    private val NEXT = COSName.getPDFName("Next")
    private const val MAX_BOOKMARKS = 50_000

    /** Scripts, "open this when the file opens", embedded files and dynamic XFA forms. True if there was anything. */
    fun removeActiveContent(doc: PDDocument): Boolean {
        var found = false
        fun COSDictionary.drop(name: COSName) {
            if (containsKey(name)) {
                removeItem(name)
                found = true
            }
        }
        val catalog = doc.documentCatalog.cosObject
        catalog.drop(COSName.OPEN_ACTION)
        catalog.drop(AA)
        catalog.drop(AF)
        // Only web links and jumps inside the document stay; launching programs, scripts and form posts go.
        fun COSDictionary.cleanAction() {
            val action = getDictionaryObject(COSName.A) ?: return
            val fine = action is COSDictionary && when (action.getNameAsString(COSName.S)) {
                "GoTo" -> true
                "URI" -> isSafeAddress(action.getString(COSName.URI).orEmpty().trim())
                else -> false
            }
            if (fine) (action as COSDictionary).drop(NEXT) else drop(COSName.A)
        }
        // Bookmarks can carry actions too. They form a tree that a hostile file can make endless.
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<COSDictionary, Boolean>())
        val todo = ArrayDeque<COSDictionary>()
        (catalog.getDictionaryObject(OUTLINES) as? COSDictionary)?.let(todo::add)
        while (todo.isNotEmpty()) {
            val one = todo.removeLast()
            if (!seen.add(one)) continue
            if (seen.size > MAX_BOOKMARKS) {
                catalog.drop(OUTLINES)
                break
            }
            one.cleanAction()
            listOf(COSName.FIRST, NEXT).forEach { name -> (one.getDictionaryObject(name) as? COSDictionary)?.let(todo::add) }
        }
        (catalog.getDictionaryObject(COSName.NAMES) as? COSDictionary)?.apply { drop(JAVASCRIPT); drop(EMBEDDED) }
        (catalog.getDictionaryObject(COSName.ACRO_FORM) as? COSDictionary)?.drop(XFA)
        runCatching { doc.documentCatalog.acroForm?.fieldTree?.take(MAX_FIELDS)?.forEach { it.cosObject.drop(AA); it.cosObject.cleanAction() } }
        doc.pages.forEach { page ->
            page.cosObject.drop(AA)
            page.cosObject.drop(AF)
            val annotations = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? org.apache.pdfbox.cos.COSArray ?: return@forEach
            for (i in annotations.size() - 1 downTo 0) {
                val one = annotations.getObject(i) as? COSDictionary ?: continue
                one.drop(AA)
                one.drop(AF)
                one.drop(PA)
                if (one.getNameAsString(COSName.SUBTYPE) in setOf("FileAttachment", "RichMedia", "Screen", "Movie", "3D")) {
                    annotations.remove(i)
                    found = true
                    continue
                }
                one.cleanAction()
            }
        }
        return found
    }

    /** Width and height as the reader sees the page (after the file's own rotation). */
    fun shownSize(page: PDPage): Pair<Float, Float> {
        val box = safeCrop(page)
        return if (turnOf(page) % 2 == 0) box.width to box.height else box.height to box.width
    }

    fun safeCrop(page: PDPage): PDRectangle = page.cropBox.takeIf { it.width >= 1f && it.height >= 1f } ?: PDRectangle.A4

    /** The file's own quarter turns clockwise, 0..3. */
    fun turnOf(page: PDPage): Int = Math.floorMod(page.rotation / 90, 4)

    /** From the page's own coordinates (bottom left, before rotation) to shares of the shown page. */
    private fun shown(page: PDPage, r: PDRectangle): Area {
        val box = safeCrop(page)
        val x1 = r.lowerLeftX - box.lowerLeftX
        val x2 = r.upperRightX - box.lowerLeftX
        val y1 = r.lowerLeftY - box.lowerLeftY
        val y2 = r.upperRightY - box.lowerLeftY
        val w = box.width
        val h = box.height
        val area = when (turnOf(page)) {
            0 -> Area(x1 / w, 1 - y2 / h, x2 / w, 1 - y1 / h)
            1 -> Area(y1 / h, x1 / w, y2 / h, x2 / w)
            2 -> Area(1 - x2 / w, y1 / h, 1 - x1 / w, y2 / h)
            else -> Area(1 - y2 / h, 1 - x2 / w, 1 - y1 / h, 1 - x1 / w)
        }
        return Area(
            minOf(area.left, area.right).coerceIn(0f, 1f), minOf(area.top, area.bottom).coerceIn(0f, 1f),
            maxOf(area.left, area.right).coerceIn(0f, 1f), maxOf(area.top, area.bottom).coerceIn(0f, 1f)
        )
    }

    fun formOf(file: File): List<FormBox> = runCatching { load(file).use(::fields) }.getOrDefault(emptyList())

    private fun acroForm(doc: PDDocument): PDAcroForm? = doc.documentCatalog.getAcroForm(null)

    private fun fields(doc: PDDocument): List<FormBox> {
        val form = acroForm(doc) ?: return emptyList()
        val pageOf = HashMap<COSDictionary, Int>()
        doc.pages.forEachIndexed { i, page ->
            runCatching { page.annotations.forEach { pageOf[it.cosObject] = i } }
        }
        return form.fieldTree.asSequence().take(MAX_FIELDS).flatMap { field ->
            runCatching {
                if (field.isReadOnly) return@runCatching emptyList()
                val name = field.fullyQualifiedName ?: return@runCatching emptyList()
                field.widgets.mapNotNull { widget ->
                    val index = pageOf[widget.cosObject] ?: return@mapNotNull null
                    val rect = widget.rectangle ?: return@mapNotNull null
                    val area = shown(doc.getPage(index), rect)
                    if (area.width <= 0f || area.height <= 0f) return@mapNotNull null
                    when (field) {
                        is PDTextField -> FormBox(name, if (field.isMultiline) FieldKind.Lines else FieldKind.Line, index, area, field.value.orEmpty())
                        is PDChoice -> FormBox(
                            name, FieldKind.Choice, index, area, field.value.firstOrNull().orEmpty(), options = field.optionsDisplayValues.take(500)
                        )
                        is PDCheckBox, is PDRadioButton -> {
                            val on = widget.appearance?.normalAppearance?.takeIf { it.isSubDictionary }?.subDictionary?.keys
                                ?.map { it.name }?.firstOrNull { it != MarkPainter.OFF } ?: (field as? PDCheckBox)?.onValue.orEmpty()
                            FormBox(
                                name, if (field is PDCheckBox) FieldKind.Check else FieldKind.Radio, index, area,
                                (field as PDButton).value.orEmpty(), onValue = on
                            ).takeIf { on.isNotEmpty() }
                        }
                        else -> null
                    }
                }
            }.getOrDefault(emptyList())
        }.toList()
    }

    /** The words of one page with their places, in reading order; empty for scanned pages. */
    fun words(doc: PDDocument, index: Int): List<Word> = runCatching {
        val page = doc.getPage(index)
        val (w, h) = shownSize(page)
        val words = mutableListOf<Word>()
        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String, positions: MutableList<TextPosition>) {
                var from = 0
                fun flush(to: Int) {
                    val part = positions.subList(from, to)
                    if (part.isEmpty()) return
                    val height = part.maxOf { max(it.heightDir, it.fontSizeInPt * 0.55f) }
                    val bottom = part.maxOf { it.y } + height * 0.22f
                    words += Word(
                        part.joinToString("") { it.unicode.orEmpty() },
                        Area(
                            (part.minOf { it.x } / w).coerceIn(0f, 1f), ((bottom - height * 1.4f) / h).coerceIn(0f, 1f),
                            (part.maxOf { it.x + it.width } / w).coerceIn(0f, 1f), (bottom / h).coerceIn(0f, 1f)
                        )
                    )
                }
                positions.forEachIndexed { i, p ->
                    if (p.unicode.isNullOrBlank()) {
                        flush(i)
                        from = i + 1
                    }
                }
                flush(positions.size)
            }
        }
        stripper.sortByPosition = true
        stripper.startPage = index + 1
        stripper.endPage = index + 1
        stripper.writeText(doc, object : Writer() {
            override fun write(chars: CharArray, offset: Int, count: Int) = Unit
            override fun flush() = Unit
            override fun close() = Unit
        })
        words.filter { it.area.width > 0f && it.area.height > 0f }
    }.getOrDefault(emptyList())

    /** Web addresses on a page. They are only ever opened after the user said yes to the full address. */
    fun links(doc: PDDocument, index: Int): List<WebLink> = runCatching {
        val page = doc.getPage(index)
        page.annotations.filterIsInstance<PDAnnotationLink>().mapNotNull { link ->
            val address = (link.action as? PDActionURI)?.uri?.trim() ?: return@mapNotNull null
            if (!isSafeAddress(address)) return@mapNotNull null
            WebLink(shown(page, link.rectangle ?: return@mapNotNull null), address)
        }
    }.getOrDefault(emptyList())

    fun isSafeAddress(address: String): Boolean =
        address.length <= 2_000 && // Invisible and direction-changing characters could make the shown address look like another one.
            address.none { it.isISOControl() || it.category == CharCategory.FORMAT || it.isWhitespace() } &&
            (address.startsWith("mailto:", ignoreCase = true) || isPlainWebAddress(address))

    /**
     * "https://bank.com@evil.example" and "https://evil.example\@bank.com" lead to evil.example, and a letter from another
     * alphabet can look just like a Latin one: the name of the website must be plain. (Real ones are written "xn--..." in files.)
     */
    private fun isPlainWebAddress(address: String): Boolean {
        if (listOf("https://", "http://").none { address.startsWith(it, ignoreCase = true) }) return false
        val site = address.substringAfter("//").substringBefore('/').substringBefore('?').substringBefore('#')
        return site.isNotEmpty() && site.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it in ".-:[]_" }
    }
}

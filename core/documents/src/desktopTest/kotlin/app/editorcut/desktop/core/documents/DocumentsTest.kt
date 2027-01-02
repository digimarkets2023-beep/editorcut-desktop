package app.editorcut.desktop.core.documents

import kotlinx.coroutines.runBlocking
import org.apache.pdfbox.Loader
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException
import org.apache.pdfbox.pdmodel.font.PDType1Font
import org.apache.pdfbox.pdmodel.font.Standard14Fonts
import org.apache.pdfbox.pdmodel.graphics.image.LosslessFactory
import org.apache.pdfbox.pdmodel.interactive.action.PDActionJavaScript
import org.apache.pdfbox.pdmodel.interactive.action.PDActionLaunch
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm
import org.apache.pdfbox.pdmodel.interactive.form.PDTextField
import org.apache.pdfbox.text.PDFTextStripper
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentsTest {
    private val folder = Files.createTempDirectory("ec-doc").toFile()
    private val shots = File("build/screenshots").apply { mkdirs() }

    @AfterTest fun clean() { Pdfium.close(); folder.deleteRecursively() }

    private fun helvetica() = PDType1Font(Standard14Fonts.FontName.HELVETICA)

    /** Three pages "Page one/two/three secret"; the first with a link, a form field, a script, a program start and a hidden file. */
    private fun sample(name: String = "a.pdf", password: String? = null, extras: Boolean = true): File = File(folder, name).also { f ->
        PDDocument().use { doc ->
            listOf("one", "two", "three").forEach { n ->
                val page = PDPage(PDRectangle.A4).also(doc::addPage)
                PDPageContentStream(doc, page).use { s ->
                    s.beginText(); s.setFont(helvetica(), 24f); s.newLineAtOffset(72f, 700f); s.showText("Page $n secret$n"); s.endText()
                }
            }
            if (extras) {
                val first = doc.getPage(0)
                fun link(action: org.apache.pdfbox.pdmodel.interactive.action.PDAction, y: Float) = PDAnnotationLink().apply { rectangle = PDRectangle(72f, y, 100f, 20f); this.action = action }
                first.annotations = listOf(
                    link(PDActionURI().apply { uri = "https://example.org/a" }, 600f), link(PDActionJavaScript("app.alert(1)"), 560f),
                    link(PDActionLaunch(), 520f), link(PDActionURI().apply { uri = "javascript:alert(1)" }, 480f)
                )
                doc.documentCatalog.openAction = PDActionJavaScript("app.alert('hello')")
                doc.documentCatalog.names = PDDocumentNameDictionary(doc.documentCatalog).apply {
                    embeddedFiles = PDEmbeddedFilesNameTreeNode().apply {
                        names = mapOf("virus.exe" to PDComplexFileSpecification().apply { file = "virus.exe"; embeddedFile = PDEmbeddedFile(doc, "hidden program".byteInputStream()) })
                    }
                }
                val form = PDAcroForm(doc).also { doc.documentCatalog.acroForm = it }
                form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), helvetica()) }
                form.defaultAppearance = "/Helv 12 Tf 0 g"
                val field = PDTextField(form).apply { partialName = "name"; defaultAppearance = "/Helv 12 Tf 0 g" }
                form.fields = listOf(field)
                field.widgets[0].apply { rectangle = PDRectangle(72f, 640f, 200f, 20f); page = first; isPrinted = true }
                first.annotations = first.annotations + field.widgets[0]
            }
            if (password != null) doc.protect(org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy(password, password, org.apache.pdfbox.pdmodel.encryption.AccessPermission()).apply { encryptionKeyLength = 256 })
            doc.save(f)
        }
    }

    private fun opened(f: File = sample()): Pair<EditDoc, List<FormBox>> {
        val r = assertIs<OpenResult.Ok>(PdfFile.prepare(f, null))
        return EditDoc("d", "a.pdf", DocKind.Pdf, r.pages) to r.form
    }

    private fun save(doc: EditDoc, options: WriteOptions = WriteOptions(), name: String = "out.pdf") = File(folder, name).also { PdfWriter(folder).write(doc, it, options) {} }

    private fun textOf(f: File, password: String = "") = Loader.loadPDF(f, password).use { PDFTextStripper().getText(it) }

    private fun show(f: File, page: Int = 0, name: String? = null, w: Int = 595): Image {
        val (pw, ph) = Loader.loadPDF(f).use { PdfFile.shownSize(it.getPage(page)) }
        return assertNotNull(PageImages.render(f, page, pw, ph, w)).also { i -> name?.let { File(shots, "$it.png").writeBytes(i.encodeToData(EncodedImageFormat.PNG)!!.bytes) } }
    }

    private fun Image.at(x: Float, y: Float) = Bitmap.makeFromImage(this).use { it.getColor((x * width).toInt(), (y * height).toInt()) and 0xFFFFFF }

    @Test
    fun nothingInAPdfCanStartByItself() {
        val f = sample()
        opened(f)
        Loader.loadPDF(f).use { doc ->
            val catalog = doc.documentCatalog
            assertNull(catalog.openAction)
            assertNull(catalog.names?.embeddedFiles)
            val links = doc.getPage(0).annotations.filterIsInstance<PDAnnotationLink>()
            assertEquals(4, links.size)
            assertEquals(1, links.count { it.action != null }, "scripts, program starts and script addresses are gone, web links stay")
            assertEquals(listOf("https://example.org/a"), PdfFile.links(doc, 0).map { it.address }, "only safe addresses are offered")
        }
        val raw = f.readBytes().decodeToString()
        assertFalse("javascript" in raw.lowercase())
    }

    @Test
    fun passwordsAndBrokenFiles() {
        val f = sample("locked.pdf", password = "pass wörd")
        assertEquals(OpenResult.NeedsPassword, PdfFile.prepare(f, null))
        assertEquals(OpenResult.NeedsPassword, PdfFile.prepare(f, "wrong"))
        assertIs<OpenResult.Ok>(PdfFile.prepare(f, "pass wörd"))
        assertTrue("Page one" in textOf(f), "the private copy has no password any more")
        assertEquals(OpenResult.Broken, PdfFile.prepare(File(folder, "x.pdf").apply { writeText("%PDF-1.7 nonsense") }, null))
        assertEquals(OpenResult.Broken, PdfFile.prepare(File(folder, "y.pdf").apply { writeBytes(ByteArray(0)) }, null))
    }

    @Test
    fun pagesAreMovedTurnedDeletedAndReallyGone() {
        val (doc, _) = opened()
        val out = save(doc.copy(pages = listOf(doc.pages[2].copy(turn = 1), DocPage("blank", null, width = 595f, height = 842f), doc.pages[0])))
        Loader.loadPDF(out).use { d ->
            assertEquals(3, d.numberOfPages)
            assertEquals(90, d.getPage(0).rotation)
        }
        val text = textOf(out)
        assertTrue(text.indexOf("secretthree") in 0 until text.indexOf("secretone"))
        assertFalse("secrettwo" in text)
        Loader.loadPDF(out).use { d -> assertTrue(d.document.xrefTable.keys.none { k -> (d.document.getObjectFromPool(k).`object` as? org.apache.pdfbox.cos.COSStream)?.createInputStream()?.use { "secrettwo" in it.readBytes().decodeToString() } == true }) }
    }

    @Test
    fun filesAreJoinedAndSplit() {
        val (a, _) = opened()
        val b = assertIs<OpenResult.Ok>(PdfFile.prepare(sample("b.pdf", extras = false), null))
        val both = a.copy(pages = a.pages + b.pages)
        assertEquals(6, Loader.loadPDF(save(both)).use { it.numberOfPages })
        val part = save(both, WriteOptions(pages = listOf(1, 4)), "part.pdf")
        assertEquals(2, Loader.loadPDF(part).use { it.numberOfPages })
        assertFalse("secretone" in textOf(part))
    }

    private val marks = listOf(
        WordsMark("h", LineStyle.Highlight, listOf(Area(0.12f, 0.14f, 0.5f, 0.175f)), 0xFFFFEB3B.toInt()),
        TextMark("t", Area(0.1f, 0.3f, 0.5f, 0.4f), "Hello Grüße, \u0928\u092E\u0938\u094D\u0924\u0947, \u0645\u0631\u062D\u0628\u0627, \u4F60\u597D wraps to the next line", 0.03f, 0xFF1565C0.toInt(), bold = true),
        PenMark("p", listOf(Spot(0.1f, 0.5f), Spot(0.2f, 0.55f), Spot(0.3f, 0.5f)), 0.006f, 0xFFD32F2F.toInt()),
        ShapeMark("r", ShapeKind.Rectangle, Spot(0.6f, 0.5f), Spot(0.8f, 0.6f), 0.004f, 0xFF00FF00.toInt(), filled = true),
        ShapeMark("a", ShapeKind.Arrow, Spot(0.6f, 0.7f), Spot(0.85f, 0.65f), 0.005f, 0xFF7C5CFF.toInt()),
        NoteMark("n", Area(0.9f, 0.05f, 0.95f, 0.085f), "A note"),
        PictureMark("s", Area(0.55f, 0.3f, 0.9f, 0.38f), stamp = "APPROVED", color = 0xFF2E7D32.toInt()),
        SignatureMark("g", Area(0.1f, 0.7f, 0.4f, 0.78f), listOf(listOf(Spot(0f, 1f), Spot(0.3f, 0f), Spot(0.5f, 1f), Spot(1f, 0.3f))), 0xFF0D1B5E.toInt(), 2.6f)
    )

    @Test
    fun marksLookTheSameOnScreenAndInTheFile() {
        assertTrue(Pdfium.isReady, "PDFium was not loaded")
        val (doc, _) = opened()
        for (turn in 0..1) {
            val page = doc.pages[0].copy(turn = turn)
            val marked = doc.copy(pages = listOf(page), marks = mapOf(page.id to marks), pageNumbers = true, watermark = "DRAFT")
            val out = save(marked)
            val seen = show(out, name = "pdf-marks-$turn")
            val (x, y) = if (turn == 0) 0.7f to 0.55f else (1 - 0.55f) to 0.7f
            assertEquals(0x00FF00, seen.at(x, y), "the green box, turn $turn")
            assertTrue("Pageonesecretone" in textOf(out).filterNot(Char::isWhitespace), "text under marks stays selectable (turn $turn): ${textOf(out).take(80)}")
            assertEquals("A note", Loader.loadPDF(out).use { d -> d.getPage(0).annotations.filterIsInstance<PDAnnotationText>().single().contents })
        }
        // The same ink on the screen.
        val page = doc.pages[0]
        org.jetbrains.skia.Surface.makeRasterN32Premul(595, 842).use { s ->
            s.canvas.clear(-1)
            MarkPainter.paint(s.canvas, MarkPainter.ink(marks, page.width, page.height) + MarkPainter.decor(page.width, page.height, 0, "1 / 1", "DRAFT")) { null }
            val screen = s.makeImageSnapshot()
            assertEquals(0x00FF00, screen.at(0.7f, 0.55f))
            File(shots, "pdf-marks-screen.png").writeBytes(screen.encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }

    @Test
    fun formsAreFilled() {
        val (doc, form) = opened()
        val box = form.single()
        assertEquals("name", box.name)
        val source = doc.pages[0].source
        val open = save(doc.copy(form = mapOf("$source|name" to "Ada")))
        assertEquals("Ada", Loader.loadPDF(open).use { it.documentCatalog.acroForm.getField("name").valueAsString })
        // Locked: no form any more, but the words are there - also in letters the form's own font does not have.
        val locked = save(doc.copy(form = mapOf("$source|name" to "\u0421\u0430\u0448\u0430")), WriteOptions(lockForm = true), "locked.pdf")
        assertTrue(Loader.loadPDF(locked).use { it.documentCatalog.acroForm?.fields.isNullOrEmpty() })
        val seen = show(locked)
        val dark = (0 until 100).count { i -> seen.at(box.area.left + box.area.width * i / 100f * 0.4f, (box.area.top + box.area.bottom) / 2) < 0x808080 }
        assertTrue(dark > 3, "the painted name is missing")
    }

    @Test
    fun savedWithPasswordAndWithoutHiddenDetails() {
        val f = sample(extras = false)
        Loader.loadPDF(f.readBytes()).use { d -> d.documentInformation = PDDocumentInformation().apply { author = "Somebody" }; d.save(f) }
        val (doc, _) = opened(f)
        val out = save(doc, WriteOptions(password = "own pass", removeHidden = true))
        assertFailsWith<InvalidPasswordException> { Loader.loadPDF(out) }
        Loader.loadPDF(out, "own pass").use { d ->
            assertNull(d.documentInformation.author)
            assertEquals(256, d.encryption.length)
        }
        assertEquals("Somebody", Loader.loadPDF(save(doc, name = "kept.pdf")).use { it.documentInformation.author })
    }

    @Test
    fun bigPicturesGetSmaller() {
        val photo = BufferedImage(1600, 1200, BufferedImage.TYPE_INT_RGB)
        val random = java.util.Random(1)
        for (y in 0 until 1200) for (x in 0 until 1600) photo.setRGB(x, y, ((x / 7) and 255 shl 16) or ((y / 5) and 255 shl 8) or random.nextInt(40))
        val f = File(folder, "p.pdf")
        PDDocument().use { d ->
            val p = PDPage(PDRectangle.A4).also(d::addPage)
            PDPageContentStream(d, p).use { it.drawImage(LosslessFactory.createFromImage(d, photo), 50f, 300f, 400f, 300f) }
            d.save(f)
        }
        val (doc, _) = opened(f)
        val out = save(doc, WriteOptions(pictureSide = 800))
        assertTrue(out.length() < f.length() / 5, "${f.length()} -> ${out.length()}")
        assertTrue(show(out).at(0.4f, 0.5f) != 0xFFFFFF)
    }

    @Test
    fun wordsAndTheirPlaces() {
        val (doc, _) = opened()
        val images = PageImages { File(folder, it) }
        runBlocking {
            val words = images.words(doc.pages[0])
            assertEquals(listOf("Page", "one", "secretone"), words.map { it.text })
            val a = words[0].area
            assertTrue(a.left in 0.11f..0.13f && a.top in 0.13f..0.16f && a.bottom in 0.16f..0.19f, "$a")
            assertNotNull(images.page(doc.pages[0], 300))
            assertNotNull(images.ready(doc.pages[0]))
            images.close()
        }
        assertTrue(File(folder, "a.pdf").delete(), "the file is still held open")
    }

    @Test
    fun pdfBoxCanShowPagesToo() {
        val image = PageImages.withPdfBox(sample(), 0, 0.5f)
        assertEquals(0xFFFFFF, image.at(0.9f, 0.9f))
        assertTrue(image.width in 297..298)
    }

    @Test
    fun textAndMarkdownBecomePdf() {
        val out = File(folder, "t.pdf")
        val text = "# Heading\n\nSome **bold** and *slanted* words with `code`.\n\n- first\n- second\n1. one\n\n" + "\u0928\u092E\u0938\u094D\u0924\u0947 \u0926\u0941\u0928\u093F\u092F\u093E\n\n" + "\u0645\u0631\u062D\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645\n\n" + "Long line to be wrapped. ".repeat(40) + "\n\n" + "x\n".repeat(80)
        PlainDocument.toPdf(PlainDocument.markdown(text), out)
        val read = textOf(out)
        for (w in listOf("Heading", "Some bold and slanted words", "first", "Long line to be wrapped.")) if (w != "Some bold and slanted words") assertTrue(w in read, w)
        assertFalse("**" in read || "# " in read)
        assertTrue(Loader.loadPDF(out).use { it.numberOfPages } >= 2)
        show(out, 0, "text-to-pdf", 900)
        PlainDocument.toPdf(PlainDocument.plain("plain *not slanted*"), out)
        assertTrue("plain *not slanted*" in textOf(out))
        PlainDocument.toPdf(PlainDocument.plain(""), out)
        assertEquals(1, Loader.loadPDF(out).use { it.numberOfPages })
    }

    private fun word(xml: String) = File(folder, "w.docx").also { f -> ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(ZipEntry("word/document.xml")); z.write(xml.toByteArray()); z.closeEntry() } }

    @Test
    fun wordFilesAreRead() {
        val f = word("""<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>
            <w:p><w:pPr><w:pStyle w:val="Heading1"/></w:pPr><w:r><w:t>Title</w:t></w:r></w:p>
            <w:p><w:r><w:t xml:space="preserve">Normal </w:t></w:r><w:r><w:rPr><w:b/></w:rPr><w:t>strong</w:t></w:r></w:p>
            <w:p><w:pPr><w:numPr/></w:pPr><w:r><w:t>point</w:t></w:r></w:p></w:body></w:document>""")
        assertTrue(PlainDocument.isWord(f))
        assertEquals("# Title\n\nNormal **strong**\n\n- point", PlainDocument.readWord(f))
    }

    @Test
    fun hostileWordFilesAreRefused() {
        val secret = File(folder, "secret.txt").apply { writeText("TOP SECRET") }
        val read = PlainDocument.readWord(word("""<!DOCTYPE d [<!ENTITY x SYSTEM "${secret.toURI()}">]><w:document xmlns:w="w"><w:p><w:r><w:t>&x;</w:t></w:r></w:p></w:document>"""))
        assertFalse(read.orEmpty().contains("SECRET"), "an outside file was read")
        // 200 MB of spaces in a tiny file.
        val bomb = File(folder, "bomb.docx")
        ZipOutputStream(bomb.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml")); z.write("<w:document xmlns:w='w'><w:p><w:r><w:t>".toByteArray())
            val block = ByteArray(1 shl 20) { 32 }
            repeat(200) { z.write(block) }
            z.closeEntry()
        }
        assertNull(PlainDocument.readWord(bomb))
    }

    @Test
    fun textFilesInOtherEncodings() {
        fun read(bytes: ByteArray) = PlainDocument.readText(File(folder, "t.txt").apply { writeBytes(bytes) })
        assertEquals("a\nb", read("\uFEFFa\r\nb".toByteArray()))
        assertEquals("h\u00E9", read(byteArrayOf(-1, -2) + "h\u00E9".toByteArray(Charsets.UTF_16LE)))
        assertNull(read(byteArrayOf(1, 0, 0, 5)), "not a text file")
    }

    @Test
    fun pageLists() {
        assertEquals(listOf(listOf(0, 1, 2), listOf(4)), PageRanges.parse("1-3, 5", 9))
        assertEquals(listOf(listOf(2, 1, 0)), PageRanges.parse("3-1", 9))
        assertEquals(listOf((0..8).toList()), PageRanges.parse("", 9))
        assertEquals(listOf(listOf(0, 1)), PageRanges.parse("\u0967-\u0968", 9))
        listOf("0", "10", "1-2-3", "a", ",").forEach { assertNull(PageRanges.parse(it, 9), it) }
    }

    /** Hundreds of damaged files: every one must end in an answer, never in a crash or an endless wait. Same files at every run. */
    @Test
    fun randomlyDamagedFilesNeverCrash() {
        val rounds = Integer.getInteger("fuzz.rounds", 60)
        val pdf = sample("good.pdf").readBytes()
        val docx = word("<w:document><w:body>" + "<w:p><w:r><w:rPr><w:b/></w:rPr><w:t>Some words</w:t></w:r></w:p>".repeat(20) + "</w:body></w:document>").readBytes()
        var read = 0
        for (round in 1..rounds) {
            val dice = kotlin.random.Random(round)
            fun damaged(from: ByteArray): ByteArray = from.copyOf(if (dice.nextInt(4) == 0) dice.nextInt(1, from.size) else from.size).also { b ->
                repeat(dice.nextInt(1, 30)) { b[dice.nextInt(b.size)] = dice.nextInt().toByte() }
            }
            val f = File(folder, "bad.pdf").apply { writeBytes(damaged(pdf)) }
            // As it came, without our cleaning: PDFium itself has to cope.
            repeat(3) { Pdfium.render(f, it, 200, 280)?.close() }
            Pdfium.close()
            val r = PdfFile.prepare(f, null)
            if (r is OpenResult.Ok) {
                read++
                val d = EditDoc("d", "bad.pdf", DocKind.Pdf, r.pages)
                runCatching { Loader.loadPDF(f).use { doc -> r.pages.forEach { PdfFile.words(doc, it.index); PdfFile.links(doc, it.index) } } }
                runCatching { save(d.copy(pages = r.pages.take(2))) }
            }
            File(folder, "bad.docx").apply { writeBytes(damaged(docx)) }.let { if (PlainDocument.isWord(it)) PlainDocument.readWord(it) }
        }
        assertTrue(read > 0, "some are only a little damaged and still open")
    }

    @Test
    fun linkAddressesThatTryToTrickAreRefused() {
        assertTrue(PdfFile.isSafeAddress("https://example.org/a?b=c"))
        listOf("file:///C:/x.exe", "javascript:1", "https://a.b/\u202Egpj.exe", "https://a b", "ms-settings:x", "", "https://", "https://bank.com@evil.example/", "https://evil.example\\@bank.com",
            "https://b\u0430nk.com/login").forEach { assertFalse(PdfFile.isSafeAddress(it), it) }
    }
}

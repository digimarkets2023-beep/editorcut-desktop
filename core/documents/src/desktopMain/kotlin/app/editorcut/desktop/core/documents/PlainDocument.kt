package app.editorcut.desktop.core.documents

import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamReader
import java.awt.geom.AffineTransform
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.font.PDType0Font
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode
import org.apache.pdfbox.util.Matrix
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * Plain text, Markdown and Word (.docx). Word files are read only (words, headings, lists, bold, italic): no small library
 * changes them without losing parts of the file. Their words can be edited as a text and saved as a PDF.
 */
object PlainDocument {
    const val MAX_TEXT = 2_000_000
    private const val MAX_WORD = 100L * 1024 * 1024
    private const val MAX_XML = 40L * 1024 * 1024

    fun readText(file: File): String? {
        if (file.length() > MAX_TEXT * 4L) return null
        val bytes = file.readBytes()
        val text = when {
            bytes.size > 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> String(bytes, Charsets.UTF_16LE)
            bytes.size > 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> String(bytes, Charsets.UTF_16BE)
            else -> String(bytes, Charsets.UTF_8)
        }.removePrefix("\uFEFF")
        if (text.take(4000).count { it == '\u0000' } > 0) return null // not a text file
        return text.replace("\r\n", "\n").take(MAX_TEXT)
    }

    fun isWord(file: File): Boolean = runCatching {
        file.length() <= MAX_WORD && ZipFile(file).use { it.getEntry(WORD_PART) != null }
    }.getOrDefault(false)

    /** The words of a .docx as Markdown, so headings, lists, bold and italic survive. Null if it is broken. */
    fun readWord(file: File): String? = runCatching {
        if (file.length() > MAX_WORD) return null
        // Only this one part is unpacked; nothing else in the file is touched.
        ZipFile(file).use { zip -> zip.getEntry(WORD_PART)?.let { part -> zip.getInputStream(part).use { parseWord(Limited(it)) } } }
    }.getOrNull()

    /** A small file can unpack to gigabytes ("zip bomb"): stop long before that. */
    private class Limited(private val inner: InputStream) : InputStream() {
        private var left = MAX_XML
        override fun read(): Int = inner.read().also { spend(1) }
        override fun read(b: ByteArray, off: Int, len: Int): Int = inner.read(b, off, len).also { spend(it.toLong()) }
        private fun spend(n: Long) {
            left -= n
            if (left < 0) throw java.io.IOException("too big")
        }
    }

    private fun parseWord(input: InputStream): String {
        val factory = XMLInputFactory.newDefaultFactory().apply { // never loads anything from outside the file
            setProperty(XMLInputFactory.SUPPORT_DTD, false)
            setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
            setProperty(XMLInputFactory.IS_NAMESPACE_AWARE, false)
        }
        val xml = factory.createXMLStreamReader(input)
        val out = StringBuilder()
        val line = StringBuilder()
        var prefix = ""
        var bold = false
        var italic = false
        var inRunStyle = false
        while (xml.hasNext() && out.length + line.length < MAX_TEXT) {
            when (xml.next()) {
                XMLStreamConstants.START_ELEMENT -> when (xml.localName) {
                    "w:p" -> { line.clear(); prefix = "" }
                    "w:pStyle" -> {
                        val style = xml.value().orEmpty()
                        val level = style.lowercase().removePrefix("heading").trim().toIntOrNull()
                        prefix = when {
                            style.equals("Title", true) -> "# "
                            style.startsWith("heading", true) && level != null -> "#".repeat(level.coerceIn(1, 6)) + " "
                            else -> prefix
                        }
                    }
                    "w:numPr" -> if (prefix.isEmpty()) prefix = "- "
                    "w:r" -> { bold = false; italic = false }
                    "w:rPr" -> inRunStyle = true
                    "w:b" -> if (inRunStyle) bold = xml.value() !in setOf("0", "false")
                    "w:i" -> if (inRunStyle) italic = xml.value() !in setOf("0", "false")
                    "w:tab" -> if (!inRunStyle) line.append('\t')
                    "w:br" -> line.append('\n')
                    "w:t" -> {
                        val words = xml.elementText
                        val mark = (if (bold) "**" else "") + (if (italic) "*" else "")
                        if (mark.isEmpty() || words.isBlank() || prefix.startsWith("#")) line.append(words)
                        else {
                            val core = words.trim()
                            line.append(words.takeWhile { it.isWhitespace() }).append(mark).append(core).append(mark.reversed())
                                .append(words.takeLastWhile { it.isWhitespace() })
                        }
                    }
                }
                XMLStreamConstants.END_ELEMENT -> when (xml.localName) {
                    "w:rPr" -> inRunStyle = false
                    "w:p" -> out.append(prefix).append(line).append('\n').also { if (prefix != "- ") out.append('\n') }
                }
            }
        }
        return out.append(if (out.length + line.length >= MAX_TEXT) line else "").take(MAX_TEXT).toString().replace("****", "").trim()
    }

    private fun XMLStreamReader.value(): String? = (0 until attributeCount).firstOrNull { getAttributeLocalName(it) in setOf("w:val", "val") }?.let(::getAttributeValue)

    /** A paragraph ready to be set: [size] is a multiple of the normal letter size. */
    class Paragraph(val runs: List<Run>, val size: Float = 1f, val bullet: String? = null)

    fun plain(text: String): Sequence<Paragraph> = text.lineSequence().map { Paragraph(listOf(Run(it))) }

    /** Headings, lists, bold, italic and code of Markdown. */
    fun markdown(text: String): Sequence<Paragraph> = sequence {
        var code = false
        for (raw in text.lineSequence()) {
            if (raw.trimStart().startsWith("```")) { code = !code; continue }
            if (code) { yield(Paragraph(listOf(Run(raw, font = DocFont.Mono)), 0.92f)); continue }
            val level = raw.takeWhile { it == '#' }.length
            val bullet = BULLET.find(raw)
            yield(
                when {
                    level in 1..6 && raw.getOrNull(level) == ' ' -> Paragraph(inline(raw.drop(level + 1)).map { it.copy(bold = true) }, HEADING_SIZES[level - 1])
                    bullet != null -> Paragraph(inline(raw.drop(bullet.value.length)), bullet = bullet.groupValues[1].let { if (it in "-*+") "\u2022" else it })
                    else -> Paragraph(inline(raw))
                }
            )
        }
    }

    internal fun inline(line: String): List<Run> {
        val out = ArrayList<Run>()
        var at = 0
        INLINE.findAll(line).forEach { m ->
            if (m.range.first > at) out += Run(line.substring(at, m.range.first))
            out += when {
                m.value.startsWith("**") || m.value.startsWith("__") -> Run(m.value.drop(2).dropLast(2), bold = true)
                m.value.startsWith("`") -> Run(m.value.drop(1).dropLast(1), font = DocFont.Mono)
                else -> Run(m.value.drop(1).dropLast(1), italic = true)
            }
            at = m.range.last + 1
        }
        if (at < line.length) out += Run(line.substring(at))
        return out
    }

    /** Writes the text on A4 pages. [onPage] gets the number of pages so far and may throw to cancel. */
    fun toPdf(paragraphs: Sequence<Paragraph>, out: File, onPage: (Int) -> Unit = {}) = PDDocument().use { doc ->
        val font = DocText.fontFile()?.let { runCatching { PDType0Font.load(doc, it.inputStream(), true) }.getOrNull() }
        val width = A4.width - 2 * MARGIN
        val bottom = A4.height - MARGIN
        var stream: PDPageContentStream? = null
        var y = 0f
        fun nextPage() {
            stream?.close()
            stream = PDPageContentStream(doc, PDPage(A4).also(doc::addPage))
            y = MARGIN
            onPage(doc.numberOfPages)
        }
        try {
            nextPage()
            for (p in paragraphs) {
                val size = SIZE * p.size
                if (p.size > 1f && y > MARGIN) y += size * 0.4f
                // Very long paragraphs in parts: setting one of two million letters would need too much memory.
                val parts = if (p.runs.sumOf { it.text.length } <= PART) listOf(p.runs) else p.runs.flatMap { r -> r.text.chunked(PART).map { listOf(r.copy(text = it)) } }
                parts.forEachIndexed { part, runs ->
                    DocText.paragraph(runs, size, width, 0f, if (p.bullet != null) INDENT else 0f).forEachIndexed { i, line ->
                        if (y + line.height > bottom && y > MARGIN) nextPage()
                        val s = stream!!
                        if (p.bullet != null && i == 0 && part == 0) {
                            val (mark, _) = DocText.single(p.bullet, false, size)
                            val x = if (line.isRightToLeft) A4.width - MARGIN - INDENT * 0.7f else MARGIN + 2f
                            ink(s, AffineTransform.getTranslateInstance(x.toDouble(), (y + line.baseline - line.top).toDouble()).createTransformedShape(mark))
                        }
                        if (font != null && line.runs.isNotEmpty() && line.runs.all(DocText::isSimple)) words(s, font, line, size, y)
                        else line.outline()?.let { ink(s, AffineTransform.getTranslateInstance(MARGIN.toDouble(), (y - line.top).toDouble()).createTransformedShape(it)) }
                        y += line.height
                    }
                }
            }
        } finally {
            stream?.close()
        }
        doc.save(out)
    }

    private fun ink(s: PDPageContentStream, shape: java.awt.Shape) {
        s.saveGraphicsState()
        s.transform(Matrix(1f, 0f, 0f, -1f, 0f, A4.height))
        InkWriter.write(s, listOf(Ink.Line(shape, 0xFF000000.toInt()))) { null }
        s.restoreGraphicsState()
    }

    /** Real letters, so the text in the PDF can be searched and copied. */
    private fun words(s: PDPageContentStream, font: PDType0Font, line: DocText.Line, size: Float, y: Float) {
        var x = MARGIN + line.left
        val base = A4.height - (y + line.baseline - line.top)
        line.runs.forEach { r ->
            s.beginText()
            s.setFont(font, size)
            // The font file has one weight and no slant: both are made the usual way.
            s.setRenderingMode(if (r.bold) RenderingMode.FILL_STROKE else RenderingMode.FILL)
            if (r.bold) s.setLineWidth(size * 0.035f)
            s.setTextMatrix(Matrix(1f, 0f, if (r.italic) 0.2f else 0f, 1f, x, base))
            s.showText(r.text)
            s.endText()
            x += font.getStringWidth(r.text) / 1000f * size
        }
    }

    private const val WORD_PART = "word/document.xml"
    private val A4 = PDRectangle.A4
    private const val MARGIN = 56f
    private const val INDENT = 16f
    private const val SIZE = 11.5f
    private const val PART = 20_000
    private val HEADING_SIZES = floatArrayOf(1.9f, 1.6f, 1.35f, 1.2f, 1.1f, 1.05f)
    private val BULLET = Regex("^\\s*([-*+]|\\d{1,4}[.)]) ")
    private val INLINE = Regex("\\*\\*[^*]+?\\*\\*|__[^_]+?__|`[^`]+?`|(?<![\\w*])\\*[^*\\s][^*]*?\\*(?![\\w*])")
}

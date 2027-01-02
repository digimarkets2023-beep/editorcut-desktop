package app.editorcut.desktop.core.documents

import java.awt.Font
import java.awt.GraphicsEnvironment
import java.awt.Shape
import java.awt.font.FontRenderContext
import java.awt.font.LineBreakMeasurer
import java.awt.font.TextAttribute
import java.awt.font.TextLayout
import java.awt.geom.AffineTransform
import java.text.AttributedString

/** A piece of a paragraph in one style. */
data class Run(val text: String, val bold: Boolean = false, val italic: Boolean = false, val font: DocFont = DocFont.Sans)

/**
 * Breaks text into lines and turns letters into outlines, in every writing system the computer has letters for. The same
 * outlines are drawn on screen and written into the PDF, so a saved page looks like the page that was edited.
 */
object DocText {
    private val context = FontRenderContext(null, true, true)
    private val interBytes: ByteArray? by lazy {
        DocText::class.java.getResourceAsStream("/composeResources/app.editorcut.desktop.core.designsystem.resources/font/inter_variable.ttf")?.use { it.readBytes() }
    }
    private val inter: Font? by lazy { runCatching { interBytes?.inputStream()?.use { Font.createFont(Font.TRUETYPE_FONT, it) } }.getOrNull() }
    private val installed: List<Font> by lazy { runCatching { GraphicsEnvironment.getLocalGraphicsEnvironment().allFonts.toList() }.getOrDefault(emptyList()) }
    private val fallbacks = java.util.concurrent.ConcurrentHashMap<Character.UnicodeScript, Font>()

    /** The app's own font, to put into a PDF. */
    fun fontFile(): ByteArray? = interBytes

    private val simple = setOf(
        Character.UnicodeScript.LATIN, Character.UnicodeScript.GREEK, Character.UnicodeScript.CYRILLIC, Character.UnicodeScript.COMMON, Character.UnicodeScript.INHERITED
    )

    /** Can be written as real letters of the app's own font (left to right, one letter after the other). */
    fun isSimple(run: Run): Boolean {
        val f = inter ?: return false
        return run.font == DocFont.Sans && run.text.codePoints().allMatch { Character.UnicodeScript.of(it) in simple && f.canDisplay(it) && !Character.isISOControl(it) && Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    }

    private fun fontFor(code: Int, kind: DocFont): Font {
        val wanted = when (kind) {
            DocFont.Sans -> inter ?: Font(Font.SANS_SERIF, Font.PLAIN, 12)
            DocFont.Serif -> Font(Font.SERIF, Font.PLAIN, 12)
            DocFont.Mono -> Font(Font.MONOSPACED, Font.PLAIN, 12)
        }
        if (wanted.canDisplay(code) || Character.isWhitespace(code)) return wanted
        val logical = Font(Font.SANS_SERIF, Font.PLAIN, 12)
        if (logical.canDisplay(code)) return logical
        val script = Character.UnicodeScript.of(code)
        fallbacks[script]?.let { if (it.canDisplay(code)) return it }
        // One font for a whole script, so its letters join properly.
        return (installed.firstOrNull { it.canDisplay(code) && PREFERRED.any(it.family::startsWith) } ?: installed.firstOrNull { it.canDisplay(code) })
            ?.also { fallbacks[script] = it } ?: logical
    }

    /** One line: [top] and [height] in the units of the size; [runs] are its pieces in order. */
    class Line(private val layout: TextLayout?, val top: Float, val height: Float, private val width: Float, val runs: List<Run>, private val indent: Float) {
        val baseline: Float get() = top + (layout?.ascent ?: 0f)
        val left: Float get() = if (layout == null || layout.isLeftToRight) indent else width - layout.advance - indent
        val isRightToLeft: Boolean get() = layout?.isLeftToRight == false
        fun outline(): Shape? = layout?.getOutline(AffineTransform.getTranslateInstance(left.toDouble(), baseline.toDouble()))
    }

    fun lines(text: String, font: DocFont, bold: Boolean, size: Float, width: Float): List<Line> {
        val out = ArrayList<Line>()
        text.split('\n').forEach { p ->
            out += paragraph(listOf(Run(p, bold, font = font)), size, width, out.lastOrNull()?.let { it.top + it.height } ?: 0f)
        }
        return out
    }

    /** One paragraph (no line breaks in it) set into lines no wider than [width], the first one starting at [top]. */
    fun paragraph(runs: List<Run>, size: Float, width: Float, top: Float, indent: Float = 0f): List<Line> {
        val pieces = runs.map { r -> r.copy(text = r.text.replace("\t", "    ").filterNot { it.isISOControl() }) }.filter { it.text.isNotEmpty() }
        val text = pieces.joinToString("") { it.text }
        if (text.isEmpty()) return listOf(Line(null, top, size * 1.35f, width, emptyList(), indent))
        val styled = AttributedString(text)
        var at = 0
        pieces.forEach { run ->
            var i = 0
            while (i < run.text.length) {
                val font = fontFor(run.text.codePointAt(i), run.font)
                var j = i + Character.charCount(run.text.codePointAt(i))
                while (j < run.text.length) {
                    val code = run.text.codePointAt(j)
                    val joins = Character.isWhitespace(code) || Character.UnicodeScript.of(code) == Character.UnicodeScript.INHERITED
                    if (!(joins && font.canDisplay(code)) && fontFor(code, run.font) != font) break
                    j += Character.charCount(code)
                }
                val attributes = HashMap<TextAttribute, Any>()
                if (run.bold) attributes[TextAttribute.WEIGHT] = TextAttribute.WEIGHT_BOLD
                if (run.italic) attributes[TextAttribute.POSTURE] = TextAttribute.POSTURE_OBLIQUE
                styled.addAttribute(TextAttribute.FONT, font.deriveFont(size).deriveFont(attributes), at + i, at + j)
                i = j
            }
            at += run.text.length
        }
        val measure = LineBreakMeasurer(styled.iterator, context)
        val out = ArrayList<Line>()
        var y = top
        while (measure.position < text.length) {
            val from = measure.position
            val layout = measure.nextLayout((width - indent).coerceAtLeast(size))
            val height = maxOf(layout.ascent + layout.descent + layout.leading, size * 1.35f)
            out += Line(layout, y, height, width, cut(pieces, from, measure.position), indent)
            y += height
        }
        return out
    }

    private fun cut(runs: List<Run>, from: Int, to: Int): List<Run> {
        var at = 0
        return runs.mapNotNull { r ->
            val a = maxOf(from - at, 0)
            val b = minOf(to - at, r.text.length)
            at += r.text.length
            if (a < b) r.copy(text = r.text.substring(a, b)) else null
        }
    }

    /** The outline of one line of text with its left end at 0 and its baseline at 0, and its width. */
    fun single(text: String, bold: Boolean, size: Float): Pair<Shape, Float> {
        val line = paragraph(listOf(Run(text, bold)), size, 1e7f, 0f).first()
        val shape = line.outline() ?: return java.awt.geom.Path2D.Float() to 0f
        val box = shape.bounds2D
        return AffineTransform.getTranslateInstance(-box.x, -line.baseline.toDouble()).createTransformedShape(shape) to box.width.toFloat()
    }

    private val PREFERRED = listOf("Nirmala UI", "Segoe UI", "Microsoft", "Yu Gothic", "Malgun", "Leelawadee", "Noto Sans", "Lohit", "DejaVu", "Kohinoor", "PingFang", "Hiragino", "Apple SD", "Geeza", "Thonburi")
}

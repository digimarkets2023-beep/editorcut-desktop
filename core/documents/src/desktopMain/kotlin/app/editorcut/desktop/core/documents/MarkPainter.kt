package app.editorcut.desktop.core.documents

import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeCap
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.PathBuilder
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import java.awt.Shape
import java.awt.geom.AffineTransform
import java.awt.geom.Ellipse2D
import java.awt.geom.Path2D
import java.awt.geom.PathIterator
import java.awt.geom.Rectangle2D
import java.awt.geom.RoundRectangle2D
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * One thing to draw, in page units from the top left corner. [width] 0 = filled. [marker] = like a marker pen: what is
 * under it stays readable. Colours are 0xAARRGGBB.
 */
sealed interface Ink {
    class Line(val shape: Shape, val color: Int, val width: Float = 0f, val marker: Boolean = false) : Ink
    class Picture(val file: String, val x: Float, val y: Float, val w: Float, val h: Float) : Ink
}

/** Turns marks into [Ink]. The screen and the saved PDF draw exactly the same ink. */
object MarkPainter {
    const val OFF = "Off"
    private const val BOARD = 2000f
    private const val NOTE_PAPER = 0xFFFFE278.toInt()
    private const val NOTE_INK = 0xFF966E0A.toInt()
    private const val BLACK = 0xFF000000.toInt()

    /** Letters take longest to work out, and a page is drawn again for every mouse movement. */
    private val known = object : LinkedHashMap<Any, Any>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Any, Any>?) = size > 300
    }
    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> remembered(key: Any, make: () -> T): T = synchronized(known) { known.getOrPut(key, make) as T }

    fun ink(marks: List<Mark>, w: Float, h: Float, notes: Boolean = true): List<Ink> = marks.flatMap { m ->
        when (m) {
            is WordsMark -> words(m, w, h)
            is PenMark -> listOf(Ink.Line(smooth(m.points.map { it.x * w to it.y * h }), m.color, m.width * w))
            is SignatureMark -> {
                val a = m.area
                m.strokes.filter { it.isNotEmpty() }.map { s ->
                    Ink.Line(smooth(s.map { (a.left + it.x * a.width) * w to (a.top + it.y * a.height) * h }), m.color, a.height * h * 0.03f)
                }
            }
            is ShapeMark -> shape(m, w, h)
            is TextMark -> text(m, w, h)
            is NoteMark -> if (notes) note(m.area, w, h) else emptyList()
            is PictureMark -> picture(m, w, h)
        }
    }

    private fun words(m: WordsMark, w: Float, h: Float): List<Ink> = m.lines.map { a ->
        val height = a.height * h
        if (m.style == LineStyle.Highlight) Ink.Line(box(a, w, h), m.color, marker = true)
        else {
            val y = if (m.style == LineStyle.Underline) a.bottom * h + height * 0.06f else (a.top + a.bottom) / 2 * h
            Ink.Line(line(a.left * w, y, a.right * w, y), m.color, max(height * 0.07f, w * 0.0012f))
        }
    }

    private fun box(a: Area, w: Float, h: Float) = Rectangle2D.Float(a.left * w, a.top * h, a.width * w, a.height * h)

    private fun line(x1: Float, y1: Float, x2: Float, y2: Float) = Path2D.Float().apply { moveTo(x1, y1); lineTo(x2, y2) }

    private fun smooth(p: List<Pair<Float, Float>>): Shape = Path2D.Float().apply {
        moveTo(p[0].first, p[0].second)
        for (i in 1 until p.size) quadTo(p[i - 1].first, p[i - 1].second, (p[i - 1].first + p[i].first) / 2, (p[i - 1].second + p[i].second) / 2)
        lineTo(p.last().first + if (p.size == 1) 0.01f else 0f, p.last().second)
    }

    private fun shape(m: ShapeMark, w: Float, h: Float): List<Ink> {
        val stroke = m.width * w
        val x1 = m.from.x * w; val y1 = m.from.y * h; val x2 = m.to.x * w; val y2 = m.to.y * h
        val a = m.area
        return listOf(
            when (m.kind) {
                ShapeKind.Rectangle -> Ink.Line(box(a, w, h), m.color, if (m.filled) 0f else stroke)
                ShapeKind.Oval -> Ink.Line(Ellipse2D.Float(a.left * w, a.top * h, a.width * w, a.height * h), m.color, if (m.filled) 0f else stroke)
                ShapeKind.Line -> Ink.Line(line(x1, y1, x2, y2), m.color, stroke)
                ShapeKind.Arrow -> {
                    val angle = atan2(y2 - y1, x2 - x1)
                    val head = min(max(stroke * 5f, w * 0.02f), hypot(x2 - x1, y2 - y1) * 0.6f)
                    val path = line(x1, y1, x2, y2)
                    for (side in listOf(-1, 1)) {
                        val back = angle + side * 2.62f // 150 degrees
                        path.moveTo(x2, y2); path.lineTo(x2 + cos(back) * head, y2 + sin(back) * head)
                    }
                    Ink.Line(path, m.color, stroke)
                }
            }
        )
    }

    private fun scaled(s: Shape, scale: Float, x: Float, y: Float): Shape =
        AffineTransform(scale.toDouble(), 0.0, 0.0, scale.toDouble(), x.toDouble(), y.toDouble()).createTransformedShape(s)

    private class Block(val shape: Shape, val height: Float)

    /** Lines are always broken on a page [BOARD] units wide, so they break at the same words at every zoom and in the PDF. */
    private fun block(text: String, font: DocFont, bold: Boolean, size: Float, width: Float): Block = remembered(listOf(text, font, bold, size, width)) {
        val lines = DocText.lines(text, font, bold, size, width)
        val all = Path2D.Float()
        lines.forEach { l -> l.outline()?.let { all.append(it, false) } }
        Block(all, lines.last().let { it.top + it.height })
    }

    private fun text(m: TextMark, w: Float, h: Float): List<Ink> {
        if (m.text.isBlank()) return emptyList()
        val b = block(m.text, m.font, m.bold, m.size * BOARD, m.area.width * BOARD)
        return listOf(Ink.Line(scaled(b.shape, w / BOARD, m.area.left * w, m.area.top * h), m.color))
    }

    /** How high the text box must be, as a share of the page height. */
    fun textHeight(m: TextMark, w: Float, h: Float): Float =
        block(m.text.ifEmpty { " " }, m.font, m.bold, m.size * BOARD, m.area.width * BOARD).height * (w / BOARD) / h

    private fun note(a: Area, w: Float, h: Float): List<Ink> {
        val x = a.left * w; val y = a.top * h; val nw = a.width * w; val nh = a.height * h
        val frame = RoundRectangle2D.Float(x, y, nw, nh, nw * 0.24f, nw * 0.24f)
        return listOf(Ink.Line(frame, NOTE_PAPER), Ink.Line(frame, NOTE_INK, nw * 0.06f)) + (1..3).map { i ->
            val at = y + nh * i / 4f
            Ink.Line(line(x + nw * 0.22f, at, x + nw * (if (i == 3) 0.55f else 0.78f), at), NOTE_INK, nw * 0.06f)
        }
    }

    private fun picture(m: PictureMark, w: Float, h: Float): List<Ink> {
        val x = m.area.left * w; val y = m.area.top * h; val pw = m.area.width * w; val ph = m.area.height * h
        m.stamp?.let { words ->
            val edge = ph * 0.07f
            val (letters, width) = remembered(listOf("stamp", words)) { DocText.single(words, true, 100f) }
            val scale = min(ph * 0.5f / 100f, pw * 0.84f / max(width, 1f))
            return listOf(
                Ink.Line(RoundRectangle2D.Float(x + edge, y + edge, pw - 2 * edge, ph - 2 * edge, ph * 0.32f, ph * 0.32f), m.color, edge),
                Ink.Line(scaled(letters, scale, x + (pw - width * scale) / 2, y + ph / 2 + 36f * scale), m.color)
            )
        }
        return listOfNotNull(m.file?.let { Ink.Picture(it, x, y, pw, ph) })
    }

    /** Page number and watermark, upright for the reader after the user's own quarter turns. */
    fun decor(w: Float, h: Float, turn: Int, number: String?, watermark: String): List<Ink> {
        if (number == null && watermark.isBlank()) return emptyList()
        val seenW = if (turn % 2 == 0) w else h
        val seenH = if (turn % 2 == 0) h else w
        val place = AffineTransform().apply {
            translate(w / 2.0, h / 2.0); rotate(-PI / 2 * turn); translate(-seenW / 2.0, -seenH / 2.0)
        }
        val out = ArrayList<Ink>()
        if (watermark.isNotBlank()) {
            val (letters, width) = remembered(listOf("watermark", watermark)) { DocText.single(watermark.trim(), true, 100f) }
            val scale = min(hypot(seenW, seenH) * 0.62f / max(width, 1f), seenH * 0.2f / 100f).toDouble()
            val at = AffineTransform(place).apply {
                translate(seenW / 2.0, seenH / 2.0); rotate(-atan2(seenH, seenW).toDouble()); scale(scale, scale); translate(-width / 2.0, 36.0)
            }
            out += Ink.Line(at.createTransformedShape(letters), 0x2E5A5A64)
        }
        number?.let {
            val side = min(seenW, seenH)
            val (letters, width) = DocText.single(it, false, side * 0.018f)
            val at = AffineTransform(place).apply { translate((seenW - width) / 2.0, (seenH - side * 0.03f).toDouble()) }
            out += Ink.Line(at.createTransformedShape(letters), 0xFF464650.toInt())
        }
        return out
    }

    /** A filled-in form field. [paper] hides what the file itself shows there (on screen). */
    fun field(a: Area, value: String, kind: FieldKind, w: Float, h: Float, paper: Boolean): List<Ink> {
        val out = ArrayList<Ink>()
        if (paper) out += Ink.Line(box(a, w, h), -1)
        val x = a.left * w; val y = a.top * h; val fw = a.width * w; val fh = a.height * h
        if (kind == FieldKind.Check || kind == FieldKind.Radio) {
            if (value.isEmpty() || value == OFF) return out
            val r = min(fw, fh)
            out += if (kind == FieldKind.Radio) Ink.Line(Ellipse2D.Float(x + fw / 2 - r * 0.27f, y + fh / 2 - r * 0.27f, r * 0.54f, r * 0.54f), BLACK)
            else Ink.Line(Path2D.Float().apply { moveTo(x + fw * 0.22f, y + fh * 0.52f); lineTo(x + fw * 0.43f, y + fh * 0.74f); lineTo(x + fw * 0.79f, y + fh * 0.28f) }, BLACK, r * 0.12f)
            return out
        }
        if (value.isBlank()) return out
        val many = kind == FieldKind.Lines
        val size = if (many) w * 0.018f else min(fh * 0.68f, w * 0.022f)
        val pad = w * 0.003f
        val lines = DocText.lines(if (many) value else value.replace('\n', ' '), DocFont.Sans, false, size, if (many) fw - 2 * pad else 1e6f)
        val all = Path2D.Float()
        lines.takeWhile { !many || it.top + it.height <= fh + pad }.forEach { l -> l.outline()?.let { all.append(it, false) } }
        val top = if (many) y + pad else y + (fh - lines.first().height) / 2
        // Cut off at the edge of the field.
        val shape = AffineTransform.getTranslateInstance((x + pad).toDouble(), top.toDouble()).createTransformedShape(all)
        val inside = if (shape.bounds2D.maxX <= x + fw) shape else java.awt.geom.Area(shape).apply { intersect(java.awt.geom.Area(box(a, w, h))) }
        out += Ink.Line(inside, BLACK)
        return out
    }

    /** Draws on the screen; the page is [Canvas] units big as given to [ink]. */
    fun paint(canvas: Canvas, ink: List<Ink>, picture: (String) -> Image?) = Paint().use { p ->
        p.isAntiAlias = true
        p.strokeCap = PaintStrokeCap.ROUND
        p.strokeJoin = PaintStrokeJoin.ROUND
        ink.forEach { i ->
            when (i) {
                is Ink.Line -> {
                    p.color = i.color
                    p.mode = if (i.width > 0f) PaintMode.STROKE else PaintMode.FILL
                    p.strokeWidth = i.width
                    p.blendMode = if (i.marker) BlendMode.MULTIPLY else BlendMode.SRC_OVER
                    skiaPath(i.shape).use { canvas.drawPath(it, p) }
                }
                is Ink.Picture -> picture(i.file)?.let { image ->
                    canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeXYWH(i.x, i.y, i.w, i.h), SamplingMode.MITCHELL, null, true)
                }
            }
        }
    }

    private fun skiaPath(s: Shape): org.jetbrains.skia.Path = PathBuilder().use { b ->
        val c = FloatArray(6)
        val it = s.getPathIterator(null)
        b.setFillType(if (it.windingRule == PathIterator.WIND_EVEN_ODD) org.jetbrains.skia.PathFillMode.EVEN_ODD else org.jetbrains.skia.PathFillMode.WINDING)
        while (!it.isDone) {
            when (it.currentSegment(c)) {
                PathIterator.SEG_MOVETO -> b.moveTo(c[0], c[1])
                PathIterator.SEG_LINETO -> b.lineTo(c[0], c[1])
                PathIterator.SEG_QUADTO -> b.quadTo(c[0], c[1], c[2], c[3])
                PathIterator.SEG_CUBICTO -> b.cubicTo(c[0], c[1], c[2], c[3], c[4], c[5])
                PathIterator.SEG_CLOSE -> b.closePath()
            }
            it.next()
        }
        b.detach()
    }
}

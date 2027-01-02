package app.editorcut.desktop.core.documents


enum class DocKind { Pdf, Text, Markdown, Word }

/**
 * Nothing here changes the user's file: [pages] point into private copies, and everything drawn is kept as [marks] until
 * "Save a copy". All positions are shares (0..1) of the page as it is shown, before the user's own [DocPage.turn].
 */
data class EditDoc(
    val id: String,
    val name: String,
    val kind: DocKind,
    val pages: List<DocPage> = emptyList(),
    val marks: Map<String, List<Mark>> = emptyMap(),
    val form: Map<String, String> = emptyMap(),
    val pageNumbers: Boolean = false,
    val watermark: String = "",
    /** Text, Markdown and Word: the words themselves. */
    val text: String = ""
) {
    fun marksOn(page: DocPage): List<Mark> = marks[page.id].orEmpty()

    fun withMarks(page: DocPage, list: List<Mark>): EditDoc = copy(marks = if (list.isEmpty()) marks - page.id else marks + (page.id to list))
}

data class DocPage(
    val id: String,
    /** File name in the document's folder; null = an empty page. */
    val source: String?,
    val index: Int = 0,
    /** Size in points (1/72 inch) as shown, before [turn]. */
    val width: Float,
    val height: Float,
    /** Quarter turns clockwise added by the user, 0..3. */
    val turn: Int = 0
)

data class Spot(val x: Float, val y: Float)

data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    fun contains(p: Spot, slack: Float = 0f) = p.x in left - slack..right + slack && p.y in top - slack..bottom + slack
    fun moved(dx: Float, dy: Float): Area {
        val x = dx.coerceIn(-left, 1f - right)
        val y = dy.coerceIn(-top, 1f - bottom)
        return Area(left + x, top + y, right + x, bottom + y)
    }
}

enum class LineStyle { Highlight, Underline, Strike }

enum class ShapeKind { Rectangle, Oval, Line, Arrow }

sealed interface Mark {
    val id: String
    val area: Area

    fun moved(dx: Float, dy: Float): Mark
}

/** [size] is the letter height as a share of the page width, so it looks the same at every zoom. */
data class TextMark(
    override val id: String, override val area: Area, val text: String, val size: Float, val color: Int,
    val font: DocFont = DocFont.Sans, val bold: Boolean = false
) : Mark {
    override fun moved(dx: Float, dy: Float) = copy(area = area.moved(dx, dy))
}

enum class DocFont { Sans, Serif, Mono }

/** Over words: one box for each line of text. */
data class WordsMark(override val id: String, val style: LineStyle, val lines: List<Area>, val color: Int) : Mark {
    override val area: Area
        get() = Area(lines.minOf { it.left }, lines.minOf { it.top }, lines.maxOf { it.right }, lines.maxOf { it.bottom })

    override fun moved(dx: Float, dy: Float): WordsMark {
        val to = area.moved(dx, dy)
        val x = to.left - area.left
        val y = to.top - area.top
        return copy(lines = lines.map { Area(it.left + x, it.top + y, it.right + x, it.bottom + y) })
    }
}

/** [width] is a share of the page width. */
data class PenMark(override val id: String, val points: List<Spot>, val width: Float, val color: Int) : Mark {
    override val area: Area
        get() = Area(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })

    override fun moved(dx: Float, dy: Float): PenMark {
        val to = area.moved(dx, dy)
        return copy(points = points.map { Spot(it.x + to.left - area.left, it.y + to.top - area.top) })
    }
}

data class ShapeMark(
    override val id: String, val kind: ShapeKind, val from: Spot, val to: Spot, val width: Float, val color: Int, val filled: Boolean = false
) : Mark {
    override val area: Area get() = Area(minOf(from.x, to.x), minOf(from.y, to.y), maxOf(from.x, to.x), maxOf(from.y, to.y))

    override fun moved(dx: Float, dy: Float): ShapeMark {
        val a = area.moved(dx, dy)
        val x = a.left - area.left
        val y = a.top - area.top
        return copy(from = Spot(from.x + x, from.y + y), to = Spot(to.x + x, to.y + y))
    }
}

/** A small yellow note; its words are also kept as a real PDF note, so other apps can show them. */
data class NoteMark(override val id: String, override val area: Area, val text: String) : Mark {
    override fun moved(dx: Float, dy: Float) = copy(area = area.moved(dx, dy))
}

/** A photo, a signature, or a stamp ([stamp] text in a frame instead of a file). [file] is in the document's folder. */
data class PictureMark(
    override val id: String, override val area: Area, val file: String? = null, val stamp: String? = null, val color: Int = 0
) : Mark {
    override fun moved(dx: Float, dy: Float) = copy(area = area.moved(dx, dy))
}

/** A signature or other drawing that is moved and sized as one: [strokes] are shares of [area]. */
data class SignatureMark(
    override val id: String, override val area: Area, val strokes: List<List<Spot>>, val color: Int, val shape: Float
) : Mark {
    override fun moved(dx: Float, dy: Float) = copy(area = area.moved(dx, dy))
}

/** The same mark with its lower right corner at [x], [y]; pictures and signatures keep their shape. [page] = width / height. */
fun Mark.sized(x: Float, y: Float, page: Float): Mark {
    val w = (x - area.left).coerceIn(0.02f, 1f - area.left)
    fun kept(ratio: Float): Area { // ratio = width / height as seen
        val width = minOf(w, (1f - area.top) * ratio / page)
        return Area(area.left, area.top, area.left + width, area.top + width * page / ratio)
    }
    return when (this) {
        is TextMark -> copy(area = area.copy(right = area.left + w))
        is PictureMark -> copy(area = kept(area.width * page / area.height))
        is SignatureMark -> copy(area = kept(shape))
        is ShapeMark -> copy(to = Spot(x.coerceIn(0f, 1f), y.coerceIn(0f, 1f)))
        else -> this
    }
}

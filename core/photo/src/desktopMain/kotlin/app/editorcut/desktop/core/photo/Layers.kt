package app.editorcut.desktop.core.photo

import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.FontMgr
import org.jetbrains.skia.FontStyle
import org.jetbrains.skia.FontVariation
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.PaintMode
import org.jetbrains.skia.PaintStrokeJoin
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import org.jetbrains.skia.paragraph.Alignment
import org.jetbrains.skia.paragraph.FontCollection
import org.jetbrains.skia.paragraph.Paragraph
import org.jetbrains.skia.paragraph.ParagraphBuilder
import org.jetbrains.skia.paragraph.ParagraphStyle
import org.jetbrains.skia.paragraph.Shadow
import org.jetbrains.skia.paragraph.TextStyle
import org.jetbrains.skia.paragraph.TypefaceFontProvider
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A picture placed on top of the photo by the user. Kept as one object so that every undo step
 * can point to the same pixels (equality is by object, not by pixels).
 */
class LayerImage(val name: String, val image: Image) {
    override fun toString() = "LayerImage($name, ${image.width}x${image.height})"
}

enum class TextAlign { Left, Center, Right }

/**
 * Text or a picture on top of the photo. Position is the centre, as a fraction of the finished
 * picture (0..1, so layers follow crops and resizes). Size is relative to the shorter side.
 */
sealed interface Layer {
    val id: Long
    val x: Float
    val y: Float
    /** 1 = default size. */
    val scale: Float
    /** Degrees, clockwise. */
    val rotation: Float
    /** 0..1. */
    val opacity: Float
    val visible: Boolean

    fun with(x: Float = this.x, y: Float = this.y, scale: Float = this.scale, rotation: Float = this.rotation,
             opacity: Float = this.opacity, visible: Boolean = this.visible): Layer = when (this) {
        is TextLayer -> copy(x = x, y = y, scale = scale, rotation = rotation, opacity = opacity, visible = visible)
        is ImageLayer -> copy(x = x, y = y, scale = scale, rotation = rotation, opacity = opacity, visible = visible)
    }.sanitized()

    /** Keeps every value in a safe range (also used for values that came from outside). */
    fun sanitized(): Layer {
        fun f(v: Float, d: Float, lo: Float, hi: Float) = if (v.isFinite()) v.coerceIn(lo, hi) else d
        val r = if (rotation.isFinite()) ((rotation % 360f) + 540f) % 360f - 180f else 0f
        return when (this) {
            is TextLayer -> copy(
                x = f(x, 0.5f, -0.5f, 1.5f), y = f(y, 0.5f, -0.5f, 1.5f), scale = f(scale, 1f, Layers.MIN_SCALE, Layers.MAX_SCALE),
                rotation = r, opacity = f(opacity, 1f, 0f, 1f), text = Layers.safeText(text),
                outlineWidth = f(outlineWidth, 0.06f, 0f, 0.3f), shadowBlur = f(shadowBlur, 0.08f, 0f, 0.5f)
            )
            is ImageLayer -> copy(
                x = f(x, 0.5f, -0.5f, 1.5f), y = f(y, 0.5f, -0.5f, 1.5f), scale = f(scale, 1f, Layers.MIN_SCALE, Layers.MAX_SCALE),
                rotation = r, opacity = f(opacity, 1f, 0f, 1f)
            )
        }
    }
}

data class TextLayer(
    override val id: Long,
    val text: String = "Your text",
    val font: String = LayerFonts.DEFAULT,
    val bold: Boolean = true,
    val italic: Boolean = false,
    /** ARGB. */
    val color: Int = 0xFFFFFFFF.toInt(),
    val align: TextAlign = TextAlign.Center,
    val outline: Boolean = false,
    val outlineColor: Int = 0xFF000000.toInt(),
    /** Outline thickness as a fraction of the letter size. */
    val outlineWidth: Float = 0.06f,
    val shadow: Boolean = true,
    val shadowColor: Int = 0x99000000.toInt(),
    /** Shadow softness as a fraction of the letter size. */
    val shadowBlur: Float = 0.08f,
    override val x: Float = 0.5f,
    override val y: Float = 0.5f,
    override val scale: Float = 1f,
    override val rotation: Float = 0f,
    override val opacity: Float = 1f,
    override val visible: Boolean = true
) : Layer

data class ImageLayer(
    override val id: Long,
    val image: LayerImage,
    override val x: Float = 0.5f,
    override val y: Float = 0.5f,
    override val scale: Float = 1f,
    override val rotation: Float = 0f,
    override val opacity: Float = 1f,
    override val visible: Boolean = true
) : Layer

/** Fonts for text layers: fonts shipped with the app first, then the computer's own fonts. */
object LayerFonts {
    const val DEFAULT = "Inter"

    /** Held while building, measuring or drawing text: Skia's font lookup is not safe across threads. */
    val lock = Any()

    private val provider = TypefaceFontProvider()
    private val bundled = LinkedHashSet<String>()

    @Volatile
    private var collectionRef: FontCollection? = null

    /** All fonts that text can use. */
    val collection: FontCollection
        get() = collectionRef ?: synchronized(lock) {
            collectionRef ?: FontCollection().apply {
                setAssetFontManager(provider)
                setDefaultFontManager(FontMgr.default)
                setEnableFallback(true) // letters the font lacks (emoji, other scripts) come from system fonts
            }.also { collectionRef = it }
        }

    /**
     * Adds a font file shipped with the app under [family]. Variable fonts get a regular and a bold
     * version. Returns false if the file is not a usable font.
     */
    fun register(family: String, bytes: ByteArray): Boolean = synchronized(lock) {
        val face = runCatching { FontMgr.default.makeFromData(Data.makeFromBytes(bytes)) }.getOrNull() ?: return@synchronized false
        val axes = runCatching { face.variationAxes }.getOrNull()
        if (axes != null && axes.any { it.tag == "wght" }) {
            for (w in listOf(400f, 700f)) provider.registerTypeface(face.makeClone(FontVariation("wght", w)), family)
        } else {
            provider.registerTypeface(face, family)
        }
        bundled += family
        collectionRef?.paragraphCache?.reset()
        true
    }

    private val systemFamilies: List<String> by lazy {
        val mgr = FontMgr.default
        (0 until min(mgr.familiesCount, 2000)).mapNotNull { i -> runCatching { mgr.getFamilyName(i) }.getOrNull() }
            .filter { it.isNotBlank() && !it.startsWith(".") && !it.startsWith("@") }
            .distinct().sortedBy { it.lowercase() }
    }

    /** Font names to offer: the app's own fonts, then the computer's fonts. */
    fun families(): List<String> = synchronized(lock) { bundled.toList() }.let { b -> b + systemFamilies.filter { it !in b } }
}

object Layers {
    const val MAX_LAYERS = 50
    const val MAX_TEXT = 2000
    const val MIN_SCALE = 0.05f
    const val MAX_SCALE = 20f
    /** Letter size at scale 1, as a fraction of the picture's shorter side. */
    const val TEXT_SIZE = 0.08f
    /** Longest side of a picture layer at scale 1, as a fraction of the picture's shorter side. */
    const val IMAGE_SIZE = 0.4f
    /** Longest side a picture layer is stored at (bigger ones are shrunk when added). */
    const val MAX_IMAGE_SIDE = 3072
    /** Most picture-layer pixels one photo can hold (all picture layers together). */
    const val MAX_IMAGE_PIXELS = 120_000_000L

    /** Callers must hold [LayerFonts.lock]. */
    private fun textParagraph(t: TextLayer, fontPx: Float, stroke: Boolean): Paragraph {
        val style = TextStyle()
        val ps = ParagraphStyle()
        val strokePaint = if (stroke) Paint().apply {
            mode = PaintMode.STROKE
            strokeWidth = max(1f, t.outlineWidth * fontPx * 2f) // half of it is hidden under the letters
            strokeJoin = PaintStrokeJoin.ROUND
            color = t.outlineColor
            isAntiAlias = true
        } else null
        try {
            style.fontFamilies = arrayOf(t.font, LayerFonts.DEFAULT)
            style.fontSize = fontPx
            style.fontStyle = when {
                t.bold && t.italic -> FontStyle.BOLD_ITALIC
                t.bold -> FontStyle.BOLD
                t.italic -> FontStyle.ITALIC
                else -> FontStyle.NORMAL
            }
            if (strokePaint != null) style.foreground = strokePaint else style.color = t.color
            // The shadow goes under the outline if there is one, otherwise under the letters.
            if (t.shadow && (stroke || !t.outline)) {
                style.addShadow(Shadow(t.shadowColor, fontPx * 0.04f, fontPx * 0.05f, shadowSigma(t, fontPx).toDouble()))
            }
            ps.textStyle = style
            ps.alignment = when (t.align) { TextAlign.Left -> Alignment.LEFT; TextAlign.Center -> Alignment.CENTER; TextAlign.Right -> Alignment.RIGHT }
            val b = ParagraphBuilder(ps, LayerFonts.collection)
            try {
                b.pushStyle(style)
                b.addText(safeText(t.text).ifEmpty { " " })
                val p = b.build()
                try {
                    p.layout(1_000_000f)
                    p.layout(ceil(p.maxIntrinsicWidth) + 1f)
                } catch (e: Throwable) {
                    p.close(); throw e
                }
                return p
            } finally {
                b.close()
            }
        } finally {
            ps.close()
            style.close()
            strokePaint?.close()
        }
    }

    private fun shadowSigma(t: TextLayer, fontPx: Float) = t.shadowBlur * fontPx / 2f

    /** Cuts text to [MAX_TEXT] without splitting a two-part character (such as an emoji). */
    fun safeText(text: String): String {
        if (text.length <= MAX_TEXT) return text
        val n = if (Character.isHighSurrogate(text[MAX_TEXT - 1])) MAX_TEXT - 1 else MAX_TEXT
        return text.take(n)
    }

    // Measuring text is slow-ish and is asked for on every frame while dragging, so recent answers are kept.
    private val sizeCache = object : LinkedHashMap<Triple<Layer, Float, Float>, Pair<Float, Float>>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<Layer, Float, Float>, Pair<Float, Float>>?) = size > 64
    }

    // Letters are at most as tall as the picture's shorter side (keeps outline and shadow work bounded).
    private fun fontPx(t: TextLayer, frameW: Float, frameH: Float) = min(TEXT_SIZE * t.scale, 1f) * min(frameW, frameH)

    /** Width and height (before rotation) of [layer] on a picture of [frameW] x [frameH]. */
    fun size(layer: Layer, frameW: Float, frameH: Float): Pair<Float, Float> = when (layer) {
        is TextLayer -> {
            val key = Triple<Layer, Float, Float>(layer, frameW, frameH)
            synchronized(sizeCache) { sizeCache[key] } ?: synchronized(LayerFonts.lock) {
                val p = textParagraph(layer, fontPx(layer, frameW, frameH), stroke = false)
                try { Pair(p.maxWidth, p.height) } finally { p.close() }
            }.also { synchronized(sizeCache) { sizeCache[key] = it } }
        }
        is ImageLayer -> {
            val img = layer.image.image
            val long = IMAGE_SIZE * layer.scale * min(frameW, frameH)
            val k = long / max(img.width, img.height)
            Pair(img.width * k, img.height * k)
        }
    }

    /** Draws the visible [layers] (bottom first) on a canvas of [frameW] x [frameH]. */
    fun draw(canvas: Canvas, layers: List<Layer>, frameW: Float, frameH: Float) {
        for (layer in layers) {
            if (!layer.visible || layer.opacity <= 0f) continue
            val l = layer.sanitized()
            canvas.save()
            try {
                canvas.translate(l.x * frameW, l.y * frameH)
                canvas.rotate(l.rotation)
                when (l) {
                    is TextLayer -> drawText(canvas, l, frameW, frameH)
                    is ImageLayer -> drawImage(canvas, l, frameW, frameH)
                }
            } finally {
                canvas.restore()
            }
        }
    }

    private fun drawText(canvas: Canvas, t: TextLayer, frameW: Float, frameH: Float) = synchronized(LayerFonts.lock) {
        val px = fontPx(t, frameW, frameH)
        val fill = textParagraph(t, px, stroke = false)
        val outline = try { if (t.outline) textParagraph(t, px, stroke = true) else null } catch (e: Throwable) { fill.close(); throw e }
        // Opacity is applied to outline and letters together, so the overlap does not show.
        val alpha = if (t.opacity < 1f) Paint().apply { alpha = (t.opacity * 255f).toInt().coerceIn(0, 255) } else null
        val saved = canvas.saveCount
        try {
            val left = -fill.maxWidth / 2f
            val top = -fill.height / 2f
            if (alpha != null) {
                // Only as big as the text with its outline and shadow, not the whole picture.
                val pad = (if (t.outline) t.outlineWidth * px else 0f) + (if (t.shadow) shadowSigma(t, px) * 3f + px * 0.06f else 0f) + 2f
                canvas.saveLayer(Rect(left - pad, top - pad, -left + pad, -top + pad), alpha)
            }
            outline?.paint(canvas, left, top)
            fill.paint(canvas, left, top)
        } finally {
            canvas.restoreToCount(saved)
            alpha?.close()
            fill.close()
            outline?.close()
        }
    }

    private fun drawImage(canvas: Canvas, l: ImageLayer, frameW: Float, frameH: Float) {
        val (w, h) = size(l, frameW, frameH)
        val img = l.image.image
        val sampling = if (w < img.width * 0.5f) FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR) else SamplingMode.MITCHELL
        Paint().use { p ->
            p.alpha = (l.opacity * 255f).toInt().coerceIn(0, 255)
            canvas.drawImageRect(img, Rect.makeWH(img.width.toFloat(), img.height.toFloat()), Rect(-w / 2f, -h / 2f, w / 2f, h / 2f), sampling, p, true)
        }
    }

    /** Returns [base] with [layers] drawn on top (or [base] itself if nothing is visible). Never closes [base]. */
    fun drawOn(base: Image, layers: List<Layer>): Image {
        if (layers.none { it.visible && it.opacity > 0f }) return base
        val w = base.width
        val h = base.height
        val surface = Surface.makeRaster(ImageInfo(w, h, ColorType.N32, ColorAlphaType.PREMUL, base.colorSpace ?: ColorSpace.sRGB))
        return surface.use { s ->
            s.canvas.clear(0)
            s.canvas.drawImage(base, 0f, 0f)
            draw(s.canvas, layers, w.toFloat(), h.toFloat())
            s.makeImageSnapshot()
        }
    }

    // ---- Geometry for the on-picture handles (all in the same units as frameW / frameH) ----

    /** The four corners of [layer] (top-left, top-right, bottom-right, bottom-left) after rotation. */
    fun corners(layer: Layer, frameW: Float, frameH: Float, pad: Float = 0f): List<Pair<Float, Float>> {
        val (w0, h0) = size(layer, frameW, frameH)
        val w = w0 + pad * 2
        val h = h0 + pad * 2
        val cx = layer.x * frameW
        val cy = layer.y * frameH
        val a = Math.toRadians(layer.rotation.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        return listOf(-w / 2 to -h / 2, w / 2 to -h / 2, w / 2 to h / 2, -w / 2 to h / 2).map { (dx, dy) ->
            Pair(cx + dx * c - dy * s, cy + dx * s + dy * c)
        }
    }

    /** Point [px],[py] in the layer's own (unrotated, centred) coordinates. */
    fun toLocal(layer: Layer, px: Float, py: Float, frameW: Float, frameH: Float): Pair<Float, Float> {
        val dx = px - layer.x * frameW
        val dy = py - layer.y * frameH
        val a = Math.toRadians(-layer.rotation.toDouble())
        val c = cos(a).toFloat()
        val s = sin(a).toFloat()
        return Pair(dx * c - dy * s, dx * s + dy * c)
    }

    /** Index of the top-most visible layer under the point, or -1. [pad] widens the hit area. */
    fun hit(layers: List<Layer>, px: Float, py: Float, frameW: Float, frameH: Float, pad: Float = 0f): Int {
        for (i in layers.indices.reversed()) {
            val l = layers[i]
            if (!l.visible) continue
            val (w, h) = size(l, frameW, frameH)
            val (lx, ly) = toLocal(l, px, py, frameW, frameH)
            if (abs(lx) <= w / 2 + pad && abs(ly) <= h / 2 + pad) return i
        }
        return -1
    }

    /** New scale when a corner is dragged from [startX],[startY] to [px],[py]. */
    fun scaleFor(layer: Layer, startScale: Float, startX: Float, startY: Float, px: Float, py: Float, frameW: Float, frameH: Float): Float {
        val cx = layer.x * frameW
        val cy = layer.y * frameH
        val d0 = sqrt((startX - cx) * (startX - cx) + (startY - cy) * (startY - cy))
        val d1 = sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy))
        if (d0 < 1e-3f) return startScale
        return (startScale * d1 / d0).coerceIn(MIN_SCALE, MAX_SCALE)
    }

    /** Rotation (degrees) for a rotate handle dragged to [px],[py]; snaps to straight within 3 degrees. */
    fun rotationFor(layer: Layer, px: Float, py: Float, frameW: Float, frameH: Float): Float {
        val deg = Math.toDegrees(atan2((py - layer.y * frameH).toDouble(), (px - layer.x * frameW).toDouble())).toFloat() + 90f
        val norm = ((deg % 360f) + 540f) % 360f - 180f
        for (snap in listOf(-180f, -90f, 0f, 90f, 180f)) if (abs(norm - snap) < 3f) return if (snap == -180f) 180f else snap
        return norm
    }

    /** Shrinks a picture for use as a layer, if it is bigger than [MAX_IMAGE_SIDE]. */
    fun prepareImage(name: String, image: Image): LayerImage {
        val long = max(image.width, image.height)
        val img = if (long <= MAX_IMAGE_SIDE) image else PhotoRenderer.render(image, PhotoEdits(resize = Resize.LongSide(MAX_IMAGE_SIDE)))
        return LayerImage(name.take(200), img)
    }
}

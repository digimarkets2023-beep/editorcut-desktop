package app.editorcut.desktop.core.photo

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Crop box as fractions (0..1) of the rotated and straightened picture. */
data class CropRect(val left: Float = 0f, val top: Float = 0f, val right: Float = 1f, val bottom: Float = 1f) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val isFull: Boolean get() = left <= 0f && top <= 0f && right >= 1f && bottom >= 1f

    /** Same box after the picture turns 90 degrees clockwise. */
    fun rotatedRight() = CropRect(1f - bottom, left, 1f - top, right)
    fun rotatedLeft() = CropRect(top, 1f - right, bottom, 1f - left)
    fun flippedHorizontally() = CropRect(1f - right, top, 1f - left, bottom)
    fun flippedVertically() = CropRect(left, 1f - bottom, right, 1f - top)

    /** Keeps the box inside the picture and at least [minSize] wide and tall. */
    fun normalized(minSize: Float = 0.01f): CropRect {
        var l = left.coerceIn(0f, 1f - minSize)
        var t = top.coerceIn(0f, 1f - minSize)
        val r = right.coerceIn(l + minSize, 1f)
        val b = bottom.coerceIn(t + minSize, 1f)
        if (r - l < minSize) l = r - minSize
        if (b - t < minSize) t = b - minSize
        return CropRect(l, t, r, b)
    }
}

/** How the final picture is resized after cropping. */
sealed interface Resize {
    data class Percent(val percent: Int) : Resize
    /** Width in pixels; height follows the picture's shape. */
    data class Width(val px: Int) : Resize
    /** Height in pixels; width follows the picture's shape. */
    data class Height(val px: Int) : Resize
    /** Both sides; the picture is stretched if the shape differs. */
    data class Exact(val width: Int, val height: Int) : Resize
    /** Longest side at most [px] (never enlarges). Used by batch convert. */
    data class LongSide(val px: Int) : Resize
}

/** Fixed crop shapes offered to the user. `ratio` = width / height; null = free. */
enum class CropAspect(val label: String, val ratio: Float?) {
    Free("Free", null),
    Original("Original", null),
    Square("1:1", 1f),
    FourThree("4:3", 4f / 3f),
    ThreeTwo("3:2", 3f / 2f),
    SixteenNine("16:9", 16f / 9f),
    NineSixteen("9:16", 9f / 16f),
    FourFive("4:5", 4f / 5f)
}

/**
 * Every edit of a photo as plain values. Edits never change the original pixels: the picture is
 * drawn again from the original each time, so quality is lost only once (at save) and undo is free.
 *
 * Order: rotate by quarter turns, flip, straighten (fine rotation, zoomed so no empty corners show),
 * crop, resize.
 */
data class PhotoEdits(
    val quarterTurns: Int = 0,
    val flipH: Boolean = false,
    val flipV: Boolean = false,
    /** Fine rotation in degrees, -45..45. */
    val straighten: Float = 0f,
    val crop: CropRect = CropRect(),
    val resize: Resize? = null,
    /** Light and colour sliders. */
    val adjust: Adjustments = Adjustments.NONE,
    val curves: Curves = Curves(),
    /** Chosen look ([Looks] id) and how strongly it is applied (0..1). */
    val look: String? = null,
    val lookStrength: Float = 1f,
    /** Text and picture layers on top, bottom first. Drawn last, so colour edits do not change them. */
    val layers: List<Layer> = emptyList(),
    /**
     * A picture made by an AI tool (background removed, upscaled) that replaces the original. The
     * shape edits before it were built into it, so it is drawn with the edits that follow.
     */
    val base: LayerImage? = null
) {
    val isIdentity: Boolean
        get() = isGeometryIdentity && isColorIdentity && layers.isEmpty() && base == null

    /** These edits with [newBase] as the picture: shape edits reset (they are inside [newBase]). */
    fun withBase(newBase: LayerImage) = copy(
        quarterTurns = 0, flipH = false, flipV = false, straighten = 0f, crop = CropRect(), resize = null, base = newBase
    )

    val isGeometryIdentity: Boolean
        get() = quarterTurns % 4 == 0 && !flipH && !flipV && straighten == 0f && crop.isFull && resize == null

    val isColorIdentity: Boolean
        get() = adjust.isIdentity && curves.isIdentity && (look == null || Looks.byId(look) == null || !(lookStrength > 0f))

    /** Only the colour part (sliders, curves, look) of these edits. */
    fun colorOnly() = PhotoEdits(adjust = adjust, curves = curves, look = look, lookStrength = lookStrength)

    /** Only the shape part (crop, turns, straighten, size) of these edits. */
    fun geometryOnly() = copy(adjust = Adjustments.NONE, curves = Curves(), look = null, lookStrength = 1f, layers = emptyList())

    fun rotateRight(): PhotoEdits {
        // Flips are applied after rotation, so with one flip active the turn goes the other way.
        val step = if (flipH != flipV) 3 else 1
        return copy(quarterTurns = (quarterTurns + step) % 4, crop = crop.rotatedRight(), resize = resize?.swapped())
    }

    fun rotateLeft(): PhotoEdits {
        val step = if (flipH != flipV) 1 else 3
        return copy(quarterTurns = (quarterTurns + step) % 4, crop = crop.rotatedLeft(), resize = resize?.swapped())
    }

    fun flipHorizontally() = copy(flipH = !flipH, straighten = -straighten, crop = crop.flippedHorizontally())
    fun flipVertically() = copy(flipV = !flipV, straighten = -straighten, crop = crop.flippedVertically())

    private fun Resize.swapped(): Resize = when (this) {
        is Resize.Width -> Resize.Height(px)
        is Resize.Height -> Resize.Width(px)
        is Resize.Exact -> Resize.Exact(height, width)
        else -> this
    }
}

/** Pixel maths for [PhotoEdits]; pure functions, no drawing. */
object PhotoGeometry {
    /** Largest picture the app makes or opens (pixels). 120 MP covers every current camera. */
    const val MAX_PIXELS = 120_000_000L
    const val MAX_SIDE = 65_000

    data class Size(val width: Int, val height: Int) {
        val pixels: Long get() = width.toLong() * height
        override fun toString() = "$width x $height"
    }

    /** Size after quarter turns (and straighten, which keeps the size). */
    fun frameSize(sourceW: Int, sourceH: Int, edits: PhotoEdits): Size =
        if (edits.quarterTurns % 2 == 1) Size(sourceH, sourceW) else Size(sourceW, sourceH)

    /** Zoom applied to a straightened picture so its corners stay covered. */
    fun straightenScale(frameW: Int, frameH: Int, degrees: Float): Float {
        if (degrees == 0f) return 1f
        val r = Math.toRadians(abs(degrees.toDouble()))
        val c = cos(r)
        val s = sin(r)
        return max((frameW * c + frameH * s) / frameW, (frameW * s + frameH * c) / frameH).toFloat()
    }

    /** Crop box in pixels of the frame: left, top, width, height (at least 1 x 1). */
    fun cropPixels(frame: Size, crop: CropRect): IntArray {
        val c = crop.normalized(0f)
        val l = (c.left * frame.width).roundToInt().coerceIn(0, frame.width - 1)
        val t = (c.top * frame.height).roundToInt().coerceIn(0, frame.height - 1)
        val r = (c.right * frame.width).roundToInt().coerceIn(l + 1, frame.width)
        val b = (c.bottom * frame.height).roundToInt().coerceIn(t + 1, frame.height)
        return intArrayOf(l, t, r - l, b - t)
    }

    fun croppedSize(sourceW: Int, sourceH: Int, edits: PhotoEdits): Size {
        val c = cropPixels(frameSize(sourceW, sourceH, edits), edits.crop)
        return Size(c[2], c[3])
    }

    /** Final size of the saved picture, limited to [MAX_SIDE] and [MAX_PIXELS]. */
    fun outputSize(sourceW: Int, sourceH: Int, edits: PhotoEdits): Size {
        val c = croppedSize(sourceW, sourceH, edits)
        val w = c.width.toDouble()
        val h = c.height.toDouble()
        val (ow, oh) = when (val r = edits.resize) {
            null -> w to h
            is Resize.Percent -> w * r.percent / 100.0 to h * r.percent / 100.0
            is Resize.Width -> r.px.toDouble() to r.px * h / w
            is Resize.Height -> r.px * w / h to r.px.toDouble()
            is Resize.Exact -> r.width.toDouble() to r.height.toDouble()
            is Resize.LongSide -> {
                val f = min(1.0, r.px / max(w, h))
                w * f to h * f
            }
        }
        return clamp(ow, oh)
    }

    /** Rounds and keeps a size within the app's limits, keeping its shape. */
    fun clamp(w: Double, h: Double): Size {
        var f = 1.0
        f = min(f, MAX_SIDE / max(w, 1.0))
        f = min(f, MAX_SIDE / max(h, 1.0))
        val px = w * h
        if (px > MAX_PIXELS) f = min(f, kotlin.math.sqrt(MAX_PIXELS / px))
        // Round down when shrinking to a limit, so the result never ends up 1 pixel over it.
        fun side(v: Double) = max(1, if (f < 1.0) kotlin.math.floor(v * f).toInt() else (v * f).roundToInt())
        return Size(side(w), side(h))
    }

    /**
     * A crop box of [ratio] (width/height, in pixels) as large as possible inside the frame,
     * centred on [around] (the current box's centre).
     */
    fun cropForRatio(frame: Size, ratio: Float, around: CropRect = CropRect()): CropRect {
        val frameRatio = frame.width.toFloat() / frame.height
        // Box size in fractions of the frame.
        val (fw, fh) = if (ratio >= frameRatio) 1f to frameRatio / ratio else ratio / frameRatio to 1f
        val cx = ((around.left + around.right) / 2f).coerceIn(fw / 2f, 1f - fw / 2f)
        val cy = ((around.top + around.bottom) / 2f).coerceIn(fh / 2f, 1f - fh / 2f)
        return CropRect(cx - fw / 2f, cy - fh / 2f, cx + fw / 2f, cy + fh / 2f)
    }
}

/** Undo / redo list of values. Oldest steps are dropped after [limit]. */
class History<T>(initial: T, private val limit: Int = 200) {
    private val past = ArrayDeque<T>()
    private val future = ArrayDeque<T>()
    var current: T = initial
        private set

    val canUndo: Boolean get() = past.isNotEmpty()
    val canRedo: Boolean get() = future.isNotEmpty()

    /** Records a new step; does nothing if [value] equals the current one. */
    fun push(value: T): Boolean {
        if (value == current) return false
        past.addLast(current)
        if (past.size > limit) past.removeFirst()
        future.clear()
        current = value
        return true
    }

    fun undo(): T? {
        val v = past.removeLastOrNull() ?: return null
        future.addLast(current)
        current = v
        return v
    }

    fun redo(): T? {
        val v = future.removeLastOrNull() ?: return null
        past.addLast(current)
        current = v
        return v
    }

    fun reset(value: T) {
        past.clear(); future.clear(); current = value
    }

    /** Every kept step: oldest undo step first, then the current one, then the redo steps. */
    fun values(): List<T> = past + current + future.reversed()

    /** Forgets the oldest undo step; false if there is none. */
    fun dropOldest(): Boolean = past.removeFirstOrNull() != null
}

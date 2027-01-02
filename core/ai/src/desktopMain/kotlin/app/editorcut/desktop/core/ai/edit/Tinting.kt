package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Brightness (Y) and colour (Cb, Cr) are handled apart: the colour becomes the wanted one, the brightness is moved towards
 * it as a whole, so folds, clouds and shadows keep their shape.
 *
 * If the thing has a clear colour of its own (the paint of a car), only that colour changes: windows, tyres and chrome stay.
 */
class Tinting(rgb: Int, pixels: IntArray, selection: Selection) {
    private val wantY = y(rgb)
    private val wantCb = (rgb and 255) - wantY
    private val wantCr = (rgb shr 16 and 255) - wantY
    private val shift: Float
    private val squeeze: Float
    private val middle: Float

    /** The thing's own colour as an angle; null: it has none, so everything takes the new one. */
    private val own: Float? = ownColour(pixels, selection)

    init {
        var sum = 0.0
        var n = 0
        for (i in pixels.indices step 7) if (selection.on[i] != Selection.ZERO && share(pixels[i]) > 0.5f) { sum += y(pixels[i]); n++ }
        val mean = if (n == 0) wantY else (sum / n).toFloat()
        // White and black must really become white and black; a colour may keep more of the old brightness.
        val plain = abs(wantCb) + abs(wantCr) < 24
        shift = (wantY - mean) * if (plain) 0.9f else 0.6f
        squeeze = if (plain) 0.75f else 1f
        middle = mean
    }

    fun of(p: Int): Int {
        val share = share(p)
        if (share <= 0f) return p
        val new = tinted(p)
        if (share >= 1f) return new
        fun mix(at: Int) = ((p shr at and 255) + ((new shr at and 255) - (p shr at and 255)) * share).roundToInt() shl at
        return (p and (0xFF shl 24)) or mix(16) or mix(8) or mix(0)
    }

    /** How much of the new colour this pixel takes, 0..1. */
    private fun share(p: Int): Float {
        val own = own ?: return 1f
        val away = abs(turn(angle(p) - own))
        return smooth((strength(p) - 0.10f) / 0.16f) * smooth((1.15f - away) / 0.45f)
    }

    private fun ownColour(pixels: IntArray, selection: Selection): Float? {
        val bins = IntArray(BINS)
        var n = 0
        for (i in pixels.indices step 3) if (selection.on[i] != Selection.ZERO) {
            n++
            if (strength(pixels[i]) > 0.22f) bins[((angle(pixels[i]) + PI.toFloat()) / (2 * PI.toFloat()) * BINS).toInt().coerceIn(0, BINS - 1)]++
        }
        if (n < 50) return null
        fun near(i: Int) = bins[(i + BINS - 1) % BINS] + bins[i] + bins[(i + 1) % BINS]
        val top = bins.indices.maxBy(::near)
        return if (near(top) >= n * 0.3f) ((top + 0.5f) / BINS * 2 - 1) * PI.toFloat() else null
    }

    private fun angle(p: Int): Float { val y = y(p); return atan2((p shr 16 and 255) - y, (p and 255) - y) }

    /** Colour compared with brightness: dark paint still counts as paint. */
    private fun strength(p: Int): Float { val y = y(p); return (abs((p shr 16 and 255) - y) + abs((p and 255) - y)) / (y + 25f) }

    private fun turn(a: Float): Float = when {
        a > PI.toFloat() -> a - 2 * PI.toFloat()
        a < -PI.toFloat() -> a + 2 * PI.toFloat()
        else -> a
    }

    private fun smooth(v: Float): Float { val t = v.coerceIn(0f, 1f); return t * t * (3 - 2 * t) }

    private fun tinted(p: Int): Int {
        val y = middle + (y(p) - middle) * squeeze + shift
        // Dark places carry less colour, and the brightest ones stay light: that is what makes it look real.
        val k = (y / wantY.coerceAtLeast(40f)).coerceIn(0.25f, 1.15f) * if (y > 215) ((255 - y) / 40f).coerceIn(0.25f, 1f) else 1f
        val r = y + wantCr * k
        val b = y + wantCb * k
        val g = (y - 0.299f * r - 0.114f * b) / 0.587f
        return (p and (0xFF shl 24)) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    private fun y(p: Int) = 0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255)
    private fun c(v: Float) = v.roundToInt().coerceIn(0, 255)

    private companion object { const val BINS = 24 }
}

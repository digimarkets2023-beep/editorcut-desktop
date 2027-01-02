package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

internal object Shrink {
    /** Packed ARGB pixels at another size: averaged when made smaller, smooth when made larger. Result is opaque. */
    fun resize(src: IntArray, w: Int, h: Int, tw: Int, th: Int): IntArray {
        require(src.size >= w * h && tw > 0 && th > 0)
        if (w == tw && h == th) return src.copyOf(w * h)
        val (xi, xw) = kernel(w, tw)
        val (yi, yw) = kernel(h, th)
        val mid = FloatArray(tw * h * 3)
        for (y in 0 until h) for (x in 0 until tw) {
            var r = 0f; var g = 0f; var b = 0f
            val ws = xw[x]
            for (k in ws.indices) {
                val p = src[y * w + (xi[x] + k).coerceIn(0, w - 1)]
                r += (p shr 16 and 255) * ws[k]; g += (p shr 8 and 255) * ws[k]; b += (p and 255) * ws[k]
            }
            val o = (y * tw + x) * 3
            mid[o] = r; mid[o + 1] = g; mid[o + 2] = b
        }
        val out = IntArray(tw * th)
        for (y in 0 until th) {
            val ws = yw[y]
            for (x in 0 until tw) {
                var r = 0f; var g = 0f; var b = 0f
                for (k in ws.indices) {
                    val o = ((yi[y] + k).coerceIn(0, h - 1) * tw + x) * 3
                    r += mid[o] * ws[k]; g += mid[o + 1] * ws[k]; b += mid[o + 2] * ws[k]
                }
                out[y * tw + x] = (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
            }
        }
        return out
    }

    private fun c(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)

    /** First source index and weights per target pixel (triangle filter). */
    private fun kernel(from: Int, to: Int): Pair<IntArray, Array<FloatArray>> {
        val ratio = from.toFloat() / to
        val radius = max(1f, ratio)
        val first = IntArray(to)
        val weights = Array(to) { i ->
            val centre = (i + 0.5f) * ratio - 0.5f
            val a = ceil(centre - radius).toInt(); val b = floor(centre + radius).toInt()
            first[i] = a
            val v = FloatArray(b - a + 1) { max(0f, 1f - kotlin.math.abs(a + it - centre) / radius) }
            val sum = v.sum()
            if (sum > 0f) for (k in v.indices) v[k] /= sum else v[min(v.lastIndex, 0)] = 1f
            v
        }
        return first to weights
    }
}

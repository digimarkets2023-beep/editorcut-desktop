package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One area sent to the fill model: [crop] of the full photo. */
data class FillArea(val crop: Box, val large: Boolean)

object Fill {
    /** The fill model works at this size. */
    const val MODEL_SIDE = 512

    /** A crop larger than this is shrunk so much for the model that the fill looks soft: it is made in tiles. */
    const val LARGE_CROP = 1536

    /**
     * Square-ish crops around the parts of [selection] (already grown), in photo pixels ([photoW] x [photoH]).
     * [attempt] 0, 1, 2...: "Try again" looks at more or less of the surroundings, so the fill comes out different.
     */
    fun plan(selection: Selection, photoW: Int, photoH: Int, attempt: Int = 0): List<FillArea> {
        val sx = photoW.toFloat() / selection.width; val sy = photoH.toFloat() / selection.height
        val gap = max(4, (min(selection.width, selection.height) * 0.04f).roundToInt())
        val context = when (attempt % 3) { 0 -> 0.5f; 1 -> 1.0f; else -> 0.28f }
        return selection.parts(gap).mapNotNull { it.bounds() }.map { b ->
            val full = Box(
                floor(b.left * sx).toInt().coerceAtLeast(0), floor(b.top * sy).toInt().coerceAtLeast(0),
                ceil(b.right * sx).toInt().coerceAtMost(photoW), ceil(b.bottom * sy).toInt().coerceAtMost(photoH)
            )
            val crop = squareAround(full, context, photoW, photoH, attempt)
            FillArea(crop, large = max(crop.width, crop.height) > LARGE_CROP || full.area > photoW.toLong() * photoH / 4)
        }
    }

    /** A square around [b] with [context] x its longer side on each side, moved inside the photo; as square as fits. */
    private fun squareAround(b: Box, context: Float, w: Int, h: Int, attempt: Int): Box {
        val longer = max(b.width, b.height)
        val pad = max(48, (longer * context).roundToInt())
        val side = max(min(MODEL_SIDE, max(w, h)), longer + 2 * pad)
        val cw = min(side, w); val ch = min(side, h)
        // "Try again" also looks from a slightly different place.
        val shift = if (attempt == 0) 0 else (pad * 0.35f * (if (attempt % 2 == 0) -1 else 1)).roundToInt()
        val left = ((b.left + b.right - cw) / 2 + shift).coerceIn(max(0, b.right - cw), min(b.left, w - cw).coerceAtLeast(max(0, b.right - cw))).coerceIn(0, w - cw)
        val top = ((b.top + b.bottom - ch) / 2 + shift).coerceIn(max(0, b.bottom - ch), min(b.top, h - ch).coerceAtLeast(max(0, b.bottom - ch))).coerceIn(0, h - ch)
        return Box(left, top, left + cw, top + ch)
    }

    /**
     * Overlapping tiles for the second, sharper pass over a large area, outermost first. Each is [side] px and
     * overlaps its neighbour by a quarter.
     */
    fun tiles(area: Box, photoW: Int, photoH: Int, side: Int): List<Box> {
        val tw = min(side, photoW); val th = min(side, photoH)
        fun starts(from: Int, to: Int, tile: Int, limit: Int): List<Int> {
            val lead = tile / 4
            val first = (from - lead).coerceIn(0, limit - tile)
            val last = (to + lead - tile).coerceIn(0, limit - tile)
            if (last <= first) return listOf(((from + to - tile) / 2).coerceIn(0, limit - tile))
            val n = ceil((last - first) / (tile * 0.75f)).toInt() + 1
            return List(n) { first + ((last - first).toLong() * it / (n - 1)).toInt() }.distinct()
        }
        val xs = starts(area.left, area.right, tw, photoW); val ys = starts(area.top, area.bottom, th, photoH)
        val cx = (area.left + area.right) / 2f; val cy = (area.top + area.bottom) / 2f
        return ys.flatMap { y -> xs.map { x -> Box(x, y, x + tw, y + th) } }.sortedByDescending {
            val dx = (it.left + it.right) / 2f - cx; val dy = (it.top + it.bottom) / 2f - cy
            sqrt(dx * dx + dy * dy)
        }
    }

    /**
     * How strongly each pixel of [crop] is replaced (0 = photo stays, 1 = all fill): 0 everywhere outside
     * [selection], rising over [feather] photo pixels from its edge inwards.
     */
    fun weights(selection: Selection, crop: Box, photoW: Int, photoH: Int, feather: Float): FloatArray {
        val w = crop.width; val h = crop.height
        val sx = selection.width.toFloat() / photoW; val sy = selection.height.toFloat() / photoH
        val on = ByteArray(w * h)
        for (y in 0 until h) {
            val fy = (y + crop.top + 0.5f) * sy - 0.5f
            for (x in 0 until w) {
                if (selection.sample((x + crop.left + 0.5f) * sx - 0.5f, fy) >= 0.5f) on[y * w + x] = Selection.ONE
            }
        }
        val out = FloatArray(w * h)
        if (feather < 1f) {
            for (i in out.indices) out[i] = on[i].toFloat()
            return out
        }
        val d2 = distanceSquared(on, w, h, toOn = false)
        for (i in out.indices) if (on[i] != Selection.ZERO) {
            val t = (sqrt(d2[i]) / feather).coerceIn(0f, 1f)
            out[i] = t * t * (3f - 2f * t)
        }
        return out
    }

    /** [photo] with [fill] mixed in by [weights]. Weight 0 keeps the pixel's exact value; transparency is kept. */
    fun blend(photo: IntArray, fill: IntArray, weights: FloatArray): IntArray {
        require(photo.size == fill.size && photo.size == weights.size)
        return IntArray(photo.size) { i ->
            val a = weights[i]
            val p = photo[i]
            if (a <= 0f) p else {
                val f = fill[i]
                fun mix(shift: Int): Int {
                    val from = p shr shift and 255; val to = f shr shift and 255
                    return (from + (to - from) * a + 0.5f).toInt().coerceIn(0, 255) shl shift
                }
                (p and (0xFF shl 24)) or mix(16) or mix(8) or mix(0)
            }
        }
    }

    /** [src] ([side] x [side], covering [crop]) enlarged to the part [part] of the photo. Smooth (bicubic). */
    fun enlarge(src: IntArray, side: Int, crop: Box, part: Box): IntArray {
        val w = part.width; val h = part.height
        val out = IntArray(w * h)
        fun cubic(t: Float, k: Int): Float = when (k) { // Catmull-Rom
            0 -> ((-0.5f * t + 1f) * t - 0.5f) * t
            1 -> (1.5f * t - 2.5f) * t * t + 1f
            2 -> ((-1.5f * t + 2f) * t + 0.5f) * t
            else -> (0.5f * t - 0.5f) * t * t
        }
        val xi = IntArray(w * 4); val xw = FloatArray(w * 4)
        for (x in 0 until w) {
            val f = (x + part.left - crop.left + 0.5f) * side / crop.width - 0.5f
            val b = floor(f).toInt()
            for (k in 0..3) { xi[x * 4 + k] = (b - 1 + k).coerceIn(0, side - 1); xw[x * 4 + k] = cubic(f - b, k) }
        }
        for (y in 0 until h) {
            val f = (y + part.top - crop.top + 0.5f) * side / crop.height - 0.5f
            val b = floor(f).toInt()
            for (x in 0 until w) {
                var r = 0f; var g = 0f; var bl = 0f
                for (j in 0..3) {
                    val row = (b - 1 + j).coerceIn(0, side - 1) * side; val wy = cubic(f - b, j)
                    for (k in 0..3) {
                        val p = src[row + xi[x * 4 + k]]; val m = wy * xw[x * 4 + k]
                        r += (p shr 16 and 255) * m; g += (p shr 8 and 255) * m; bl += (p and 255) * m
                    }
                }
                out[y * w + x] = (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(bl)
            }
        }
        return out
    }

    private fun byte(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)

    /** Strength of the fine grain in [px] (0 = perfectly smooth), looking only at pixels where [use] is true. */
    fun grain(px: IntArray, w: Int, h: Int, use: (Int) -> Boolean): Float {
        fun luma(p: Int) = 0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255)
        // Median of |pixel - average of its left and right neighbour|: grain, not edges.
        val hist = IntArray(256); var n = 0
        for (y in 0 until h step 2) for (x in 1 until w - 1 step 2) {
            val i = y * w + x
            if (use(i) && use(i - 1) && use(i + 1)) {
                val d = kotlin.math.abs(luma(px[i]) - (luma(px[i - 1]) + luma(px[i + 1])) / 2f)
                hist[(d * 8f).toInt().coerceAtMost(255)]++; n++
            }
        }
        if (n < 64) return 0f
        var c = 0
        for (k in hist.indices) { c += hist[k]; if (c * 2 >= n) return k / 8f / 0.83f }
        return 0f
    }

    /**
     * A fill made at a lower size is smoother than the photo around it: adds the missing grain, only where
     * something is filled. [random] continues from strip to strip, so no pattern shows.
     */
    fun addGrain(fill: IntArray, weights: FloatArray, around: Float, inside: Float, random: java.util.Random) {
        val strength = min(sqrt(max(0f, around * around - inside * inside)), 7f)
        if (strength < 0.4f) return
        for (i in fill.indices) if (weights[i] > 0f) {
            val n = (random.nextGaussian() * strength).roundToInt()
            val p = fill[i]
            fill[i] = (0xFF shl 24) or (((p shr 16 and 255) + n).coerceIn(0, 255) shl 16) or
                (((p shr 8 and 255) + n).coerceIn(0, 255) shl 8) or ((p and 255) + n).coerceIn(0, 255)
        }
    }
}

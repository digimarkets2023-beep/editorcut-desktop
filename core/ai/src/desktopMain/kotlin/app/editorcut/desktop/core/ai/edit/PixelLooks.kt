package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Sharper photos and blurred backgrounds. No model needed. */
internal object PixelLooks {
    private const val SMALL = 1280f
    private val KERNEL = intArrayOf(1, 4, 6, 4, 1)
    private fun c(v: Int) = v.coerceIn(0, 255)

    /** Unsharp mask on the brightness only, so no coloured edges; flat places (noise) are left alone. [power] 1..3. */
    fun sharpen(photo: WorkPhoto, power: Int, step: (Float) -> Unit = {}) {
        val w = photo.width; val h = photo.height
        val amount = 0.45f * power
        fun luma(p: Int) = (77 * (p shr 16 and 255) + 150 * (p shr 8 and 255) + 29 * (p and 255)) shr 8
        val px = photo.full
        // Brightness of five rows at a time, read before they are changed.
        val rows = Array(5) { IntArray(w) }
        fun load(y: Int, into: IntArray) { if (y in 0 until h) for (x in 0 until w) into[x] = luma(px[y * w + x]) }
        load(0, rows[2]); load(1, rows[3]); load(2, rows[4])
        for (y in 0 until h) {
            for (x in 0 until w) {
                var sum = 0; var k = 0
                for (dy in -2..2) {
                    if (y + dy !in 0 until h) continue
                    val row = rows[dy + 2]
                    for (dx in -2..2) { val xx = x + dx; if (xx in 0 until w) { val g = KERNEL[dy + 2] * KERNEL[dx + 2]; sum += g * row[xx]; k += g } }
                }
                val d = rows[2][x] - sum.toFloat() / k
                if (d > 2 || d < -2) {
                    val add = (d * amount).coerceIn(-40f, 40f).roundToInt()
                    val i = y * w + x; val p = px[i]
                    px[i] = (p and (0xFF shl 24)) or (c((p shr 16 and 255) + add) shl 16) or (c((p shr 8 and 255) + add) shl 8) or c((p and 255) + add)
                }
            }
            val first = rows[0]
            for (k in 0..3) rows[k] = rows[k + 1]
            rows[4] = first
            load(y + 3, first)
            if (y % 64 == 0) step(y / h.toFloat())
        }
        photo.refreshWork()
    }

    /**
     * Blurs what is behind the subject. [subject]: how much each pixel belongs to it (0..255). The blur is made from background
     * pixels only, so the subject's colours do not leak into it as a halo.
     */
    fun blurBehind(photo: WorkPhoto, subject: (Int) -> Int, power: Int, step: (Float) -> Unit = {}) {
        val w = photo.width; val h = photo.height
        val s = min(1f, SMALL / max(w, h))
        val sw = max(1, (w * s).roundToInt()); val sh = max(1, (h * s).roundToInt())
        val colours = photo.read(Box(0, 0, w, h), sw, sh)
        val planes = Array(4) { FloatArray(sw * sh) }
        for (i in colours.indices) {
            val x = ((i % sw + 0.5f) * w / sw).toInt().coerceAtMost(w - 1); val y = ((i / sw + 0.5f) * h / sh).toInt().coerceAtMost(h - 1)
            val back = (1 - subject(y * w + x) / 255f).let { it * it }
            planes[0][i] = (colours[i] shr 16 and 255) * back; planes[1][i] = (colours[i] shr 8 and 255) * back; planes[2][i] = (colours[i] and 255) * back
            planes[3][i] = back + 1e-4f
        }
        val r = max(2, (max(sw, sh) * 0.011f * power).roundToInt())
        planes.forEach { p -> repeat(3) { boxBlur(p, sw, sh, r) } }
        for (i in colours.indices) for (k in 0..2) planes[k][i] /= planes[3][i]
        val px = photo.full
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * sh / h - 0.5f).coerceIn(0f, sh - 1f); val y0 = fy.toInt(); val y1 = min(sh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) {
                val i = y * w + x
                val a = subject(i) / 255f
                if (a >= 0.996f) continue
                val fx = ((x + 0.5f) * sw / w - 0.5f).coerceIn(0f, sw - 1f); val x0 = fx.toInt(); val x1 = min(sw - 1, x0 + 1); val tx = fx - x0
                val p = px[i]
                var out = p and (0xFF shl 24)
                for (k in 0..2) {
                    val v = planes[k]
                    val soft = (v[y0 * sw + x0] * (1 - tx) + v[y0 * sw + x1] * tx) * (1 - ty) + (v[y1 * sw + x0] * (1 - tx) + v[y1 * sw + x1] * tx) * ty
                    val shift = 16 - 8 * k
                    out = out or (c(((p shr shift and 255) * a + soft * (1 - a)).roundToInt()) shl shift)
                }
                px[i] = out
            }
            if (y % 64 == 0) step(y / h.toFloat())
        }
        photo.refreshWork()
    }

    private fun boxBlur(p: FloatArray, w: Int, h: Int, r: Int) {
        val line = FloatArray(max(w, h))
        fun run(start: Int, step: Int, n: Int) {
            for (i in 0 until n) line[i] = p[start + i * step]
            var sum = 0.0
            for (i in -r..r) sum += line[i.coerceIn(0, n - 1)]
            for (i in 0 until n) {
                p[start + i * step] = (sum / (2 * r + 1)).toFloat()
                sum += line[min(n - 1, i + r + 1)] - line[max(0, i - r)]
            }
        }
        for (y in 0 until h) run(y * w, 1, w)
        for (x in 0 until w) run(x, w, h)
    }
}

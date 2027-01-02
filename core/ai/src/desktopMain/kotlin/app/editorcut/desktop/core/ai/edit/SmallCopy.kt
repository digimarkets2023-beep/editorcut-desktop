package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import kotlin.math.floor
import kotlin.math.min

/** A small picture covering [area] of the photo, readable at any size (smooth). */
internal class SmallCopy(val px: IntArray, val w: Int, val h: Int, private val area: Box) {
    fun rows(part: Box): IntArray {
        val out = IntArray(part.width * part.height)
        for (y in 0 until part.height) {
            val fy = ((y + part.top - area.top + 0.5f) * h / area.height - 0.5f).coerceIn(0f, h - 1f)
            val y0 = floor(fy).toInt(); val y1 = min(y0 + 1, h - 1); val ty = fy - y0
            for (x in 0 until part.width) {
                val fx = ((x + part.left - area.left + 0.5f) * w / area.width - 0.5f).coerceIn(0f, w - 1f)
                val x0 = floor(fx).toInt(); val x1 = min(x0 + 1, w - 1); val tx = fx - x0
                fun c(s: Int): Int {
                    val a = (px[y0 * w + x0] shr s and 255) * (1 - tx) + (px[y0 * w + x1] shr s and 255) * tx
                    val b = (px[y1 * w + x0] shr s and 255) * (1 - tx) + (px[y1 * w + x1] shr s and 255) * tx
                    return (a * (1 - ty) + b * ty + 0.5f).toInt().coerceIn(0, 255) shl s
                }
                out[y * part.width + x] = (0xFF shl 24) or c(16) or c(8) or c(0)
            }
        }
        return out
    }
}

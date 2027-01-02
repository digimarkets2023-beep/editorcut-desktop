package app.editorcut.desktop.core.ai.edit

// Shared with the EditorCut Android app (same owner); in this project under Apache-2.0.

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Left, top (inside) and right, bottom (outside) of a rectangle. */
data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val area get() = width.toLong() * height
    fun clip(o: Box) = Box(max(left, o.left), max(top, o.top), min(right, o.right), min(bottom, o.bottom))
    fun overlaps(o: Box) = left < o.right && o.left < right && top < o.bottom && o.top < bottom
    fun union(o: Box) = Box(min(left, o.left), min(top, o.top), max(right, o.right), max(bottom, o.bottom))
}

class Selection(val width: Int, val height: Int, val on: ByteArray = ByteArray(width * height)) {
    init {
        require(width > 0 && height > 0 && on.size == width * height) { "Bad selection size" }
    }

    operator fun get(x: Int, y: Int): Boolean = on[y * width + x] != ZERO
    fun copy() = Selection(width, height, on.copyOf())
    val isEmpty: Boolean get() = on.all { it == ZERO }
    fun count(): Int = on.count { it != ZERO }

    fun plus(o: Selection): Selection = combine(o) { a, b -> a || b }
    fun minus(o: Selection): Selection = combine(o) { a, b -> a && !b }

    private inline fun combine(o: Selection, f: (Boolean, Boolean) -> Boolean): Selection {
        require(o.width == width && o.height == height)
        return Selection(width, height, ByteArray(on.size) { if (f(on[it] != ZERO, o.on[it] != ZERO)) ONE else ZERO })
    }

    /** Only what lies inside [crop] of a photo of [photoW] x [photoH] pixels. */
    fun within(crop: Box, photoW: Int, photoH: Int): Selection {
        val l = (crop.left.toLong() * width / photoW).toInt(); val r = ceil(crop.right.toFloat() * width / photoW).toInt()
        val t = (crop.top.toLong() * height / photoH).toInt(); val b = ceil(crop.bottom.toFloat() * height / photoH).toInt()
        return Selection(width, height, ByteArray(on.size) { i -> if (i % width in l until r && i / width in t until b) on[i] else ZERO })
    }

    fun bounds(): Box? {
        var l = width; var t = height; var r = -1; var b = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) if (on[row + x] != ZERO) {
                if (x < l) l = x
                if (x > r) r = x
                if (y < t) t = y
                b = y
            }
        }
        return if (r < 0) null else Box(l, t, r + 1, b + 1)
    }

    /** One brush stroke from (x0, y0) to (x1, y1), a round brush of radius [r]. Changes this selection. */
    fun paint(x0: Float, y0: Float, x1: Float, y1: Float, r: Float, add: Boolean) {
        val value = if (add) ONE else ZERO
        val dx = x1 - x0; val dy = y1 - y0
        val len2 = dx * dx + dy * dy
        for (y in max(0, floor(min(y0, y1) - r).toInt())..min(height - 1, ceil(max(y0, y1) + r).toInt())) {
            for (x in max(0, floor(min(x0, x1) - r).toInt())..min(width - 1, ceil(max(x0, x1) + r).toInt())) {
                val t = if (len2 == 0f) 0f else (((x - x0) * dx + (y - y0) * dy) / len2).coerceIn(0f, 1f)
                val ex = x - (x0 + t * dx); val ey = y - (y0 + t * dy)
                if (ex * ex + ey * ey <= r * r) on[y * width + x] = value
            }
        }
    }

    /** Grown by [radius] pixels (negative: shrunk), round corners. */
    fun grown(radius: Float): Selection {
        if (abs(radius) < 0.5f) return copy()
        val grow = radius > 0
        val d2 = distanceSquared(on, width, height, toOn = grow)
        val limit = radius * radius
        return Selection(width, height, ByteArray(on.size) {
            if (grow) { if (d2[it] <= limit) ONE else ZERO } else { if (d2[it] > limit) ONE else ZERO }
        })
    }

    /** Holes smaller than [maxShare] of the selection are filled (a segmenter leaves pinholes). */
    fun withoutHoles(maxShare: Float = 0.02f): Selection {
        val limit = max(16, (count() * maxShare).roundToInt())
        val out = on.copyOf()
        for (c in components(on, width, height, value = ZERO)) {
            if (c.pixels.size <= limit && !c.touchesEdge) c.pixels.forEach { out[it] = ONE }
        }
        return Selection(width, height, out)
    }

    /** The separate parts, biggest first. Parts closer than [mergeGap] pixels (by their boxes) count as one. */
    fun parts(mergeGap: Int = 0): List<Selection> {
        val comps = components(on, width, height, value = ONE)
        val groups = mutableListOf<Pair<Box, MutableList<Component>>>()
        for (c in comps) {
            var box = c.box
            val members = mutableListOf(c)
            var changed = true
            while (changed) {
                changed = false
                val it = groups.iterator()
                while (it.hasNext()) {
                    val g = it.next()
                    val wide = Box(box.left - mergeGap, box.top - mergeGap, box.right + mergeGap, box.bottom + mergeGap)
                    if (wide.overlaps(g.first)) {
                        box = box.union(g.first); members += g.second; it.remove(); changed = true
                    }
                }
            }
            groups += box to members
        }
        return groups.sortedByDescending { g -> g.second.sumOf { it.pixels.size } }.map { g ->
            Selection(width, height).also { s -> g.second.forEach { c -> c.pixels.forEach { s.on[it] = ONE } } }
        }
    }

    /** 0..1 how much of this selection is at (fx, fy) in this selection's pixels: smooth when scaled up. */
    fun sample(fx: Float, fy: Float): Float {
        val x = fx.coerceIn(0f, width - 1f); val y = fy.coerceIn(0f, height - 1f)
        val x0 = x.toInt(); val y0 = y.toInt()
        val x1 = min(x0 + 1, width - 1); val y1 = min(y0 + 1, height - 1)
        val tx = x - x0; val ty = y - y0
        val top = on[y0 * width + x0] * (1 - tx) + on[y0 * width + x1] * tx
        val bottom = on[y1 * width + x0] * (1 - tx) + on[y1 * width + x1] * tx
        return top * (1 - ty) + bottom * ty
    }

    companion object {
        const val ZERO: Byte = 0
        const val ONE: Byte = 1

        /**
         * From values where "more than [threshold]" means selected, stretched to [w] x [h]. [v] has [stride] values
         * per row; the picture is its top left [spanW] x [spanH] part (a model's square input can have padding).
         */
        fun fromValues(
            v: FloatArray, stride: Int, spanW: Float, spanH: Float, w: Int, h: Int, threshold: Float
        ): Selection {
            val rows = v.size / stride
            val out = ByteArray(w * h)
            for (y in 0 until h) {
                val fy = ((y + 0.5f) * spanH / h - 0.5f).coerceIn(0f, rows - 1f)
                val y0 = fy.toInt(); val y1 = min(y0 + 1, rows - 1); val ty = fy - y0
                for (x in 0 until w) {
                    val fx = ((x + 0.5f) * spanW / w - 0.5f).coerceIn(0f, stride - 1f)
                    val x0 = fx.toInt(); val x1 = min(x0 + 1, stride - 1); val tx = fx - x0
                    val a = v[y0 * stride + x0] * (1 - tx) + v[y0 * stride + x1] * tx
                    val b = v[y1 * stride + x0] * (1 - tx) + v[y1 * stride + x1] * tx
                    if (a * (1 - ty) + b * ty > threshold) out[y * w + x] = ONE
                }
            }
            return Selection(w, h, out)
        }

        /**
         * Thin lines (wires, cables) inside [boxes]: pixels that differ from the smooth picture around them and form
         * something long. A segmenter cannot outline a wire that is two pixels wide; this can, in front of a sky.
         */
        fun thinLines(pixels: IntArray, w: Int, h: Int, boxes: List<Box>): Selection {
            val luma = FloatArray(w * h) { val p = pixels[it]; 0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255) }
            val r = max(4, (max(w, h) * 0.008f).roundToInt())
            val smooth = boxMean(boxMean(luma, w, h, r), w, h, r)
            val out = Selection(w, h)
            for (b in boxes) {
                val diffs = ArrayList<Float>()
                for (y in b.top until b.bottom step 3) for (x in b.left until b.right step 3) diffs += abs(luma[y * w + x] - smooth[y * w + x])
                if (diffs.isEmpty()) continue
                diffs.sort()
                val limit = max(7f, diffs[diffs.size / 2] * 3.5f)
                // Next to a dark wire the smooth picture is darker too, so the sky beside it differs the other way:
                // keep only the side the strong differences are on.
                var lean = 0f
                for (y in b.top until b.bottom step 2) for (x in b.left until b.right) {
                    val d = (luma[y * w + x] - smooth[y * w + x]) / 255f
                    lean += d * d * d
                }
                for (y in b.top until b.bottom) for (x in b.left until b.right) {
                    val i = y * w + x
                    if ((luma[i] - smooth[i]) * (if (lean < 0) -1 else 1) > limit) out.on[i] = ONE
                }
            }
            val long = max(w, h) * 0.04f
            val joined = out.grown(1.5f)
            for (c in components(joined.on, w, h, ONE)) if (max(c.box.width, c.box.height) < long) c.pixels.forEach { joined.on[it] = ZERO }
            return joined
        }

        internal fun boxMean(v: FloatArray, w: Int, h: Int, r: Int): FloatArray {
            val mid = FloatArray(v.size); val out = FloatArray(v.size)
            val n = 2 * r + 1
            for (y in 0 until h) {
                var sum = 0f
                for (k in -r..r) sum += v[y * w + k.coerceIn(0, w - 1)]
                for (x in 0 until w) {
                    mid[y * w + x] = sum / n
                    sum += v[y * w + min(x + r + 1, w - 1)] - v[y * w + max(x - r, 0)]
                }
            }
            for (x in 0 until w) {
                var sum = 0f
                for (k in -r..r) sum += mid[k.coerceIn(0, h - 1) * w + x]
                for (y in 0 until h) {
                    out[y * w + x] = sum / n
                    sum += mid[min(y + r + 1, h - 1) * w + x] - mid[max(y - r, 0) * w + x]
                }
            }
            return out
        }

        /** How much two selections are the same thing: shared pixels / all pixels (0..1). */
        fun overlap(a: Selection, b: Selection): Float {
            var both = 0; var any = 0
            for (i in a.on.indices) {
                val p = a.on[i] != ZERO; val q = b.on[i] != ZERO
                if (p && q) both++
                if (p || q) any++
            }
            return if (any == 0) 0f else both.toFloat() / any
        }

        /** Shared pixels / pixels of the smaller one: 1 = one lies inside the other. */
        fun inside(a: Selection, b: Selection): Float {
            var both = 0; var ca = 0; var cb = 0
            for (i in a.on.indices) {
                val p = a.on[i] != ZERO; val q = b.on[i] != ZERO
                if (p) ca++
                if (q) cb++
                if (p && q) both++
            }
            return if (min(ca, cb) == 0) 0f else both.toFloat() / min(ca, cb)
        }

        /**
         * The shadow under and beside [object_]: pixels near its lower part that are clearly darker than the ground
         * around them. [pixels] is the photo at the same size (packed ARGB). Returns object + shadow.
         */
        fun withShadow(object_: Selection, pixels: IntArray): Selection {
            val box = object_.bounds() ?: return object_.copy()
            val w = object_.width; val h = object_.height
            require(pixels.size == w * h)
            // Where a shadow can be: beside the lower 45 % of the object and a bit under it.
            val zone = Box(
                max(0, box.left - (box.width * 0.9f + box.height * 0.25f).roundToInt()),
                max(0, box.bottom - (box.height * 0.45f).roundToInt()),
                min(w, box.right + (box.width * 0.9f + box.height * 0.25f).roundToInt()),
                min(h, box.bottom + (box.height * 0.3f).roundToInt() + 2)
            )
            fun luma(p: Int) = 0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255)
            // Per row, the usual ground brightness: a median over the zone without the object.
            val candidate = ByteArray(w * h)
            val row = FloatArray(zone.width)
            val medians = FloatArray(zone.height)
            for (y in zone.top until zone.bottom) {
                var n = 0
                for (x in zone.left until zone.right) if (!object_[x, y]) row[n++] = luma(pixels[y * w + x])
                medians[y - zone.top] = if (n == 0) -1f else { row.sort(0, n); row[(n * 0.6f).toInt().coerceAtMost(n - 1)] }
            }
            for (y in zone.top until zone.bottom) {
                val ground = medians[y - zone.top]
                if (ground < 0f) continue
                for (x in zone.left until zone.right) {
                    val i = y * w + x
                    if (!object_[x, y] && luma(pixels[i]) < ground * 0.72f) candidate[i] = ONE
                }
            }
            // Only what touches the object is its shadow; a dark thing further away is not.
            val near = object_.grown(max(2f, min(w, h) * 0.006f))
            val out = object_.copy()
            for (c in components(candidate, w, h, value = ONE)) {
                if (c.pixels.any { near.on[it] != ZERO }) c.pixels.forEach { out.on[it] = ONE }
            }
            return out
        }
    }
}

internal class Component(val pixels: IntArray, val box: Box, val touchesEdge: Boolean)

/** Connected areas (4 neighbours) of [value]. */
internal fun components(on: ByteArray, w: Int, h: Int, value: Byte): List<Component> {
    val seen = BooleanArray(on.size)
    var stack = IntArray(1024)
    val result = mutableListOf<Component>()
    for (start in on.indices) {
        if (seen[start] || (on[start] != value)) continue
        var pixels = IntArray(256); var n = 0
        var top = 0
        stack[top++] = start; seen[start] = true
        var l = w; var t = h; var r = 0; var b = 0
        while (top > 0) {
            val i = stack[--top]
            if (n == pixels.size) pixels = pixels.copyOf(n * 2)
            pixels[n++] = i
            val x = i % w; val y = i / w
            if (x < l) l = x
            if (x > r) r = x
            if (y < t) t = y
            if (y > b) b = y
            if (top + 4 > stack.size) stack = stack.copyOf(stack.size * 2)
            if (x > 0 && !seen[i - 1] && on[i - 1] == value) { seen[i - 1] = true; stack[top++] = i - 1 }
            if (x < w - 1 && !seen[i + 1] && on[i + 1] == value) { seen[i + 1] = true; stack[top++] = i + 1 }
            if (y > 0 && !seen[i - w] && on[i - w] == value) { seen[i - w] = true; stack[top++] = i - w }
            if (y < h - 1 && !seen[i + w] && on[i + w] == value) { seen[i + w] = true; stack[top++] = i + w }
        }
        result += Component(pixels.copyOf(n), Box(l, t, r + 1, b + 1), l == 0 || t == 0 || r == w - 1 || b == h - 1)
    }
    return result
}

/** Squared distance of every pixel to the nearest selected ([toOn]) or unselected pixel (exact, O(pixels)). */
internal fun distanceSquared(on: ByteArray, w: Int, h: Int, toOn: Boolean): FloatArray {
    val far = 1e12f
    val d = FloatArray(w * h) { if ((on[it] != Selection.ZERO) == toOn) 0f else far }
    val n = max(w, h)
    val f = FloatArray(n); val out = FloatArray(n)
    val v = IntArray(n); val z = FloatArray(n + 1)
    fun line(len: Int) {
        var k = 0
        v[0] = 0; z[0] = -far; z[1] = far
        for (q in 1 until len) {
            var s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2f * v[k])
            while (k > 0 && s <= z[k]) {
                k--
                s = ((f[q] + q.toFloat() * q) - (f[v[k]] + v[k].toFloat() * v[k])) / (2f * q - 2f * v[k])
            }
            if (s <= z[k]) { v[k] = q; z[k + 1] = far } else { k++; v[k] = q; z[k] = s; z[k + 1] = far }
        }
        k = 0
        for (q in 0 until len) {
            while (z[k + 1] < q) k++
            val dq = (q - v[k]).toFloat()
            out[q] = dq * dq + f[v[k]]
        }
    }
    for (x in 0 until w) {
        for (y in 0 until h) f[y] = d[y * w + x]
        line(h)
        for (y in 0 until h) d[y * w + x] = out[y]
    }
    for (y in 0 until h) {
        System.arraycopy(d, y * w, f, 0, w)
        line(w)
        System.arraycopy(out, 0, d, y * w, w)
    }
    return d
}


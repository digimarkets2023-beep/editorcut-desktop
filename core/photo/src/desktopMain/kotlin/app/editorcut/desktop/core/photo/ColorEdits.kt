package app.editorcut.desktop.core.photo

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Light and colour sliders. Every value is -1..1 (shown to the user as -100..100); 0 = no change.
 * Exposure is in camera stops x 2 (so -1..1 = -2..+2 stops).
 */
data class Adjustments(
    val exposure: Float = 0f,
    val brightness: Float = 0f,
    val contrast: Float = 0f,
    val highlights: Float = 0f,
    val shadows: Float = 0f,
    val saturation: Float = 0f,
    val vibrance: Float = 0f,
    val temperature: Float = 0f,
    val tint: Float = 0f,
    val fade: Float = 0f,
    val vignette: Float = 0f
) {
    val isIdentity: Boolean get() = this == NONE

    companion object {
        val NONE = Adjustments()

        /** Slider order and labels shown in the editor. */
        val fields: List<Field> = listOf(
            Field("Exposure", { it.exposure }) { a, v -> a.copy(exposure = v) },
            Field("Brightness", { it.brightness }) { a, v -> a.copy(brightness = v) },
            Field("Contrast", { it.contrast }) { a, v -> a.copy(contrast = v) },
            Field("Highlights", { it.highlights }) { a, v -> a.copy(highlights = v) },
            Field("Shadows", { it.shadows }) { a, v -> a.copy(shadows = v) },
            Field("Saturation", { it.saturation }) { a, v -> a.copy(saturation = v) },
            Field("Vibrance", { it.vibrance }) { a, v -> a.copy(vibrance = v) },
            Field("Temperature", { it.temperature }) { a, v -> a.copy(temperature = v) },
            Field("Tint", { it.tint }) { a, v -> a.copy(tint = v) },
            Field("Fade", { it.fade }) { a, v -> a.copy(fade = v) },
            Field("Vignette", { it.vignette }) { a, v -> a.copy(vignette = v) }
        )
    }

    class Field(val label: String, val get: (Adjustments) -> Float, val set: (Adjustments, Float) -> Adjustments)
}

/** A point on a tone curve; x = input, y = output, both 0..1. */
data class CurvePoint(val x: Float, val y: Float)

/** Tone curves: one for all colours, then one per colour. */
data class Curves(
    val rgb: List<CurvePoint> = LINE,
    val red: List<CurvePoint> = LINE,
    val green: List<CurvePoint> = LINE,
    val blue: List<CurvePoint> = LINE
) {
    val isIdentity: Boolean get() = listOf(rgb, red, green, blue).all { isLine(it) }

    fun get(channel: CurveChannel) = when (channel) {
        CurveChannel.Rgb -> rgb; CurveChannel.Red -> red; CurveChannel.Green -> green; CurveChannel.Blue -> blue
    }

    fun with(channel: CurveChannel, points: List<CurvePoint>) = when (channel) {
        CurveChannel.Rgb -> copy(rgb = points); CurveChannel.Red -> copy(red = points)
        CurveChannel.Green -> copy(green = points); CurveChannel.Blue -> copy(blue = points)
    }

    companion object {
        val LINE = listOf(CurvePoint(0f, 0f), CurvePoint(1f, 1f))
        const val MAX_POINTS = 16

        fun isLine(p: List<CurvePoint>) = p.all { abs(it.x - it.y) < 1e-4f }

        /**
         * 256-entry table for [points] using a monotone cubic spline (Fritsch-Carlson), so the curve
         * never overshoots between points. Points are sorted, clamped to 0..1, and the curve is flat
         * before the first and after the last point.
         */
        fun table(points: List<CurvePoint>): FloatArray {
            val p = points.filter { it.x.isFinite() && it.y.isFinite() }
                .map { CurvePoint(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
                .sortedBy { it.x }.distinctBy { (it.x * 1000).roundToInt() }.take(MAX_POINTS)
            val out = FloatArray(256)
            if (p.isEmpty()) { for (i in 0..255) out[i] = i / 255f; return out }
            if (p.size == 1) { out.fill(p[0].y); return out }
            val n = p.size
            val d = FloatArray(n - 1) { (p[it + 1].y - p[it].y) / (p[it + 1].x - p[it].x) }
            val m = FloatArray(n)
            m[0] = d[0]; m[n - 1] = d[n - 2]
            for (i in 1 until n - 1) m[i] = if (d[i - 1] * d[i] <= 0f) 0f else (d[i - 1] + d[i]) / 2f
            for (i in 0 until n - 1) {
                if (d[i] == 0f) { m[i] = 0f; m[i + 1] = 0f; continue }
                val a = m[i] / d[i]
                val b = m[i + 1] / d[i]
                val s = a * a + b * b
                if (s > 9f) {
                    val t = 3f / kotlin.math.sqrt(s)
                    m[i] = t * a * d[i]; m[i + 1] = t * b * d[i]
                }
            }
            var k = 0
            for (i in 0..255) {
                val x = i / 255f
                out[i] = when {
                    x <= p[0].x -> p[0].y
                    x >= p[n - 1].x -> p[n - 1].y
                    else -> {
                        while (k < n - 2 && x > p[k + 1].x) k++
                        val h = p[k + 1].x - p[k].x
                        val t = (x - p[k].x) / h
                        val t2 = t * t
                        val t3 = t2 * t
                        (2 * t3 - 3 * t2 + 1) * p[k].y + (t3 - 2 * t2 + t) * h * m[k] +
                            (-2 * t3 + 3 * t2) * p[k + 1].y + (t3 - t2) * h * m[k + 1]
                    }
                }.coerceIn(0f, 1f)
            }
            return out
        }
    }
}

enum class CurveChannel(val label: String) { Rgb("RGB"), Red("Red"), Green("Green"), Blue("Blue") }

/**
 * Everything the colour shader needs, after mixing the chosen look (at its strength) with the
 * user's own sliders. Additive: look first, then the user's adjustments on top.
 */
data class ColorParams(
    val adjust: Adjustments = Adjustments.NONE,
    /** 0..1 how black-and-white. */
    val mono: Float = 0f,
    /** Colour of the black-and-white result (1,1,1 = neutral). */
    val monoTint: Triple<Float, Float, Float> = Triple(1f, 1f, 1f),
    /** Colour added to shadows / highlights, each component -0.5..0.5. */
    val shadowTint: Triple<Float, Float, Float> = ZERO,
    val highlightTint: Triple<Float, Float, Float> = ZERO,
    /** Final per-channel tables (look curves then user curves); null = none. */
    val red: FloatArray? = null,
    val green: FloatArray? = null,
    val blue: FloatArray? = null
) {
    val isIdentity: Boolean
        get() = adjust.isIdentity && mono == 0f && shadowTint == ZERO && highlightTint == ZERO && red == null

    companion object {
        val ZERO = Triple(0f, 0f, 0f)
    }
}

/** A ready-made look ("filter"): a recipe of the same tools the user has. */
data class Look(
    val id: String,
    val name: String,
    val adjust: Adjustments = Adjustments.NONE,
    val mono: Float = 0f,
    val monoTint: Triple<Float, Float, Float> = Triple(1f, 1f, 1f),
    val shadowTint: Triple<Float, Float, Float> = ColorParams.ZERO,
    val highlightTint: Triple<Float, Float, Float> = ColorParams.ZERO,
    val curves: Curves = Curves()
)

object ColorPipeline {
    /** Mixes a look at [strength] (0..1) with the user's [edits] into shader parameters. */
    fun params(edits: PhotoEdits): ColorParams {
        val look = edits.look?.let { Looks.byId(it) }
        val s = if (look == null) 0f else finite(edits.lookStrength, 1f).coerceIn(0f, 1f)
        fun mix(a: Float, b: Float) = (a * s + finite(b, 0f)).coerceIn(-1f, 1f)
        val la = look?.adjust ?: Adjustments.NONE
        val u = edits.adjust
        val adjust = Adjustments(
            mix(la.exposure, u.exposure), mix(la.brightness, u.brightness), mix(la.contrast, u.contrast),
            mix(la.highlights, u.highlights), mix(la.shadows, u.shadows), mix(la.saturation, u.saturation),
            mix(la.vibrance, u.vibrance), mix(la.temperature, u.temperature), mix(la.tint, u.tint),
            mix(la.fade, u.fade), mix(la.vignette, u.vignette)
        )
        fun scaled(t: Triple<Float, Float, Float>) = Triple(t.first * s, t.second * s, t.third * s)

        // Curves: look curve (faded by strength) then the user's curve, per channel.
        val needTables = (look != null && s > 0f && !look.curves.isIdentity) || !edits.curves.isIdentity
        var r: FloatArray? = null
        var g: FloatArray? = null
        var b: FloatArray? = null
        if (needTables) {
            fun channel(lookCurve: List<CurvePoint>, lookRgb: List<CurvePoint>, user: List<CurvePoint>, userRgb: List<CurvePoint>): FloatArray {
                val l1 = Curves.table(lookRgb)
                val l2 = Curves.table(lookCurve)
                val u1 = Curves.table(userRgb)
                val u2 = Curves.table(user)
                return FloatArray(256) { i ->
                    val x = i / 255f
                    val lookOut = l2[idx(l1[i])]
                    val faded = x + (lookOut - x) * s
                    u2[idx(u1[idx(faded)])]
                }
            }
            val lc = look?.curves ?: Curves()
            val uc = edits.curves
            r = channel(lc.red, lc.rgb, uc.red, uc.rgb)
            g = channel(lc.green, lc.rgb, uc.green, uc.rgb)
            b = channel(lc.blue, lc.rgb, uc.blue, uc.rgb)
        }
        return ColorParams(
            adjust = adjust,
            mono = (look?.mono ?: 0f) * s,
            monoTint = look?.monoTint?.let { Triple(1f + (it.first - 1f) * s, 1f + (it.second - 1f) * s, 1f + (it.third - 1f) * s) } ?: Triple(1f, 1f, 1f),
            shadowTint = look?.shadowTint?.let(::scaled) ?: ColorParams.ZERO,
            highlightTint = look?.highlightTint?.let(::scaled) ?: ColorParams.ZERO,
            red = r, green = g, blue = b
        )
    }

    private fun idx(v: Float) = if (v.isFinite()) (v * 255f).roundToInt().coerceIn(0, 255) else 0

    private fun finite(v: Float, default: Float) = if (v.isFinite()) v else default

    /** Luminance histogram (256 bins) of ARGB pixels, for the curves panel. */
    fun histogram(argb: IntArray): IntArray {
        val h = IntArray(256)
        for (c in argb) {
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            h[min(255, max(0, (r * 54 + g * 183 + b * 19) shr 8))]++
        }
        return h
    }
}

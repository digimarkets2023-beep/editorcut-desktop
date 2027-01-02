package app.editorcut.desktop.core.ai.edit

import app.editorcut.desktop.core.ai.AiException
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A photo as plain ARGB numbers (colours not multiplied by alpha, in the photo's own colour space), changed in place: only the
 * pixels a tool replaces are written, everything else stays exactly as it was.
 */
class WorkPhoto(val width: Int, val height: Int, val full: IntArray, private val space: ColorSpace = ColorSpace.sRGB) {
    val workW: Int
    val workH: Int

    /** The photo as it is now, at most [WORK_MAX] px on the long side. A new array after every change. */
    var work: IntArray
        private set

    init {
        require(width > 0 && height > 0 && full.size == width * height)
        val s = min(1f, WORK_MAX.toFloat() / max(width, height))
        workW = max(1, (width * s).roundToInt()); workH = max(1, (height * s).roundToInt())
        work = read(Box(0, 0, width, height), workW, workH)
    }

    fun refreshWork() { work = read(Box(0, 0, width, height), workW, workH) }

    val hasAlpha: Boolean by lazy { full.any { it ushr 24 != 255 } }

    fun pixels(b: Box): IntArray {
        val out = IntArray(b.width * b.height)
        for (y in 0 until b.height) System.arraycopy(full, (b.top + y) * width + b.left, out, y * b.width, b.width)
        return out
    }

    fun write(b: Box, px: IntArray) {
        for (y in 0 until b.height) System.arraycopy(px, y * b.width, full, (b.top + y) * width + b.left, b.width)
    }

    /** [box] of the photo at [tw] x [th], averaged (no jagged edges). See-through places count as white. Result is opaque. */
    fun read(box: Box, tw: Int, th: Int): IntArray {
        val step = max(1, min(box.width / (tw * 2), box.height / (th * 2)))
        if (step == 1) return Shrink.resize(solid(pixels(box)), box.width, box.height, tw, th)
        val mw = max(1, box.width / step); val mh = max(1, box.height / step)
        val mid = IntArray(mw * mh)
        val n = step * step
        for (y in 0 until mh) for (x in 0 until mw) {
            var r = 0; var g = 0; var b = 0
            for (dy in 0 until step) {
                val row = (box.top + y * step + dy) * width + box.left + x * step
                for (dx in 0 until step) { val p = solid(full[row + dx]); r += p shr 16 and 255; g += p shr 8 and 255; b += p and 255 }
            }
            mid[y * mw + x] = (0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or b / n
        }
        return Shrink.resize(mid, mw, mh, tw, th)
    }

    fun toImage(): Image {
        val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.N32, ColorAlphaType.PREMUL, space))
        return surface.use { s ->
            bands { y, n ->
                val info = ImageInfo(width, n, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, space)
                val bytes = ByteArray(width * n * 4)
                ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(full, y * width, width * n)
                Bitmap().use { b -> b.installPixels(info, bytes, width * 4); s.canvas.writePixels(b, 0, y) }
            }
            s.makeImageSnapshot()
        }
    }

    /** The same photo with other pixels. */
    fun with(px: IntArray) = WorkPhoto(width, height, px, space)

    private inline fun bands(f: (Int, Int) -> Unit) { var y = 0; while (y < height) { val n = min(ROWS, height - y); f(y, n); y += n } }

    companion object {
        const val WORK_MAX = 2048
        private const val ROWS = 256

        /** Most pixels the memory of this run allows (the numbers, a second copy, and room for the models). */
        fun maxPixels(memory: Long = Runtime.getRuntime().maxMemory()): Long = (memory / 16).coerceIn(4_000_000L, 120_000_000L)

        fun of(image: Image): WorkPhoto {
            val w = image.width; val h = image.height
            if (w.toLong() * h > maxPixels()) throw AiException("This photo is too large for this tool on this computer. Make it smaller first.")
            val space = image.colorSpace ?: ColorSpace.sRGB
            val out = IntArray(w * h)
            var y = 0
            while (y < h) {
                val n = min(ROWS, h - y)
                val info = ImageInfo(w, n, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, space)
                Bitmap().use { b ->
                    if (!b.allocPixels(info) || !image.readPixels(b, 0, y)) throw AiException("Could not read the picture.")
                    val bytes = b.readPixels(info, w * 4, 0, 0) ?: throw AiException("Could not read the picture.")
                    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(out, y * w, w * n)
                }
                y += n
            }
            return WorkPhoto(w, h, out, space)
        }

        /** On white: the models only know solid photos. */
        fun solid(p: Int): Int {
            val a = p ushr 24
            if (a == 255) return p
            fun c(s: Int) = ((p shr s and 255) * a + 255 * (255 - a) + 127) / 255 shl s
            return (0xFF shl 24) or c(16) or c(8) or c(0)
        }
        private fun solid(px: IntArray): IntArray { for (i in px.indices) px[i] = solid(px[i]); return px }
    }
}

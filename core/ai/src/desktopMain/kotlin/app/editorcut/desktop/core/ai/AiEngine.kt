package app.editorcut.desktop.core.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.editorcut.desktop.core.photo.PhotoEdits
import app.editorcut.desktop.core.photo.PhotoGeometry
import app.editorcut.desktop.core.photo.PhotoRenderer
import app.editorcut.desktop.core.photo.Resize
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Thrown when the user stops an AI task or a download. */
class AiCancelledException : RuntimeException("Cancelled.")

/**
 * Runs models with ONNX Runtime on the processor. Everything happens on this computer: pictures are
 * never sent anywhere. One model is kept loaded at a time (they are large).
 */
class AiEngine(val store: ModelStore) : AutoCloseable {
    private val env: OrtEnvironment by lazy {
        // Usage reporting off before the native library starts, then the remaining events too.
        // Without this switch the engine is not started at all.
        if (!OrtPrivacy.disableTelemetry()) throw AiException("The AI engine could not be started privately on this computer.")
        OrtPrivacy.secureLibrarySearch()
        // The installed app has the native library in its own folder; otherwise (tests) ONNX Runtime
        // unpacks it from its jar into the temp folder.
        System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }
            ?.let { java.io.File(it, "onnxruntime") }?.takeIf { it.isDirectory }
            ?.let { System.setProperty("onnxruntime.native.path", it.absolutePath) }
        try {
            OrtEnvironment.getEnvironment().also { runCatching { it.setTelemetry(false) } }
        } catch (e: LinkageError) {
            // Its library needs Microsoft's C++ runtime, which nearly every Windows PC has.
            throw AiException(
                if (System.getProperty("os.name").lowercase().startsWith("windows"))
                    "The AI tools cannot start. Please install the free \"Microsoft Visual C++ Redistributable (x64)\" from microsoft.com, then restart EditorCut."
                else "The AI tools cannot start on this computer.", e
            )
        }
    }
    private var loaded: Pair<String, OrtSession>? = null

    /** ONNX Runtime version (also proves its native library loads on this computer). */
    val runtimeVersion: String get() = env.version

    /** True once usage reporting is off in this process (for the self-check). */
    val reportingIsOff: Boolean get() = OrtPrivacy.isDisabled()

    @Synchronized
    private fun session(m: AiModel): OrtSession {
        loaded?.let { (id, s) -> if (id == m.id) return s }
        close()
        // First of all: only this tells ONNX Runtime where its library is, and keeps usage reporting off.
        val env = env
        val opts = OrtSession.SessionOptions()
        try {
            opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Leave one core free so the window stays smooth.
            opts.setIntraOpNumThreads(max(1, Runtime.getRuntime().availableProcessors() - 1))
            val s = try {
                env.createSession(store.bytes(m), opts)
            } catch (e: AiException) {
                throw e
            } catch (e: Exception) {
                throw AiException("Could not load ${m.title}.", e)
            }
            loaded = m.id to s
            return s
        } finally {
            opts.close()
        }
    }

    /** Unloads [m] if it is the loaded model (before its file is deleted). */
    @Synchronized
    fun unload(m: AiModel) {
        if (loaded?.first == m.id) close()
    }

    @Synchronized
    override fun close() {
        loaded?.second?.close()
        loaded = null
    }

    /**
     * Gives [block] the loaded model. [isCancelled] is asked all the time and stops even a run that is in the middle of its work.
     */
    @Synchronized
    internal fun <T> withModel(m: AiModel, isCancelled: () -> Boolean, block: (OrtEnvironment, OrtSession, OrtSession.RunOptions) -> T): T {
        if (isCancelled()) throw AiCancelledException()
        val s = session(m)
        return OrtSession.RunOptions().use { options ->
            val gate = Any()
            var done = false
            val watch = watchdogs.scheduleWithFixedDelay({
                synchronized(gate) { if (!done && isCancelled()) runCatching { options.setTerminate(true) } }
            }, 100, 100, java.util.concurrent.TimeUnit.MILLISECONDS)
            try {
                block(env, s, options).also { if (isCancelled()) throw AiCancelledException() }
            } catch (e: ai.onnxruntime.OrtException) {
                if (isCancelled()) throw AiCancelledException()
                throw AiException("${m.title} did not work on this photo.", e)
            } finally {
                watch.cancel(false)
                synchronized(gate) { done = true } // never touches the options after they are closed
            }
        }
    }

    /** Runs [m] on one input tensor and returns the first output as floats with its shape. */
    @Synchronized
    internal fun run(m: AiModel, data: FloatArray, shape: LongArray, isCancelled: () -> Boolean = { false }): Pair<FloatArray, LongArray> = withModel(m, isCancelled) { env, s, options ->
        val inputName = s.inputNames.first()
        // FBCNN also wants to know how damaged the photo is (0..1): the same middle value as on the phone.
        val extra = s.inputNames.drop(1).associateWith { OnnxTensor.createTensor(env, arrayOf(floatArrayOf(DAMAGE))) }
        val half = s.inputInfo[inputName]?.info?.let { it is ai.onnxruntime.TensorInfo && it.type == OnnxJavaType.FLOAT16 } == true
        val tensor = if (half) {
            val buf = ByteBuffer.allocateDirect(data.size * 2).order(ByteOrder.nativeOrder())
            for (v in data) buf.putShort(Half.fromFloat(v))
            buf.rewind()
            OnnxTensor.createTensor(env, buf, shape, OnnxJavaType.FLOAT16)
        } else {
            OnnxTensor.createTensor(env, java.nio.FloatBuffer.wrap(data), shape)
        }
        try {
            s.run(mapOf(inputName to tensor) + extra, options).use { result ->
                val out = result.get(0) as OnnxTensor
                val info = out.info
                val outShape = info.shape
                val n = outShape.fold(1L) { a, b -> a * b }
                if (n <= 0 || n > Int.MAX_VALUE / 2) throw AiException("The model gave an unexpected result.")
                val values = FloatArray(n.toInt())
                if (info.type == OnnxJavaType.FLOAT16) {
                    val raw = out.byteBuffer.order(ByteOrder.nativeOrder())
                    for (i in values.indices) values[i] = Half.toFloat(raw.getShort(i * 2))
                } else {
                    out.floatBuffer.get(values)
                }
                values to outShape
            }
        } finally {
            tensor.close()
            extra.values.forEach { it.close() }
        }
    }

    // ---------------------------------------------------------------- background removal

    /**
     * Returns [image] with the background made transparent, using [m]. The mask is worked out on a
     * small copy and then stretched smoothly over the full picture.
     */
    fun removeBackground(image: Image, m: AiModel, isCancelled: () -> Boolean = { false }): Image {
        require(m.task == AiTask.RemoveBackground)
        val (mw, mh) = when (m.kind) {
            ModelKind.U2Net -> 320 to 320
            ModelKind.Modnet -> modnetSize(image.width, image.height)
            else -> throw AiException("This model cannot remove backgrounds.")
        }
        val small = PhotoRenderer.render(image, PhotoEdits(resize = Resize.Exact(mw, mh)))
        val rgba = try { Pixels.rgba(small) } finally { if (small !== image) small.close() }
        if (isCancelled()) throw AiCancelledException()
        val input = FloatArray(3 * mw * mh)
        val plane = mw * mh
        if (m.kind == ModelKind.U2Net) {
            var maxV = 1
            for (i in 0 until plane) for (c in 0..2) maxV = max(maxV, rgba[i * 4 + c].toInt() and 0xFF)
            val mean = floatArrayOf(0.485f, 0.456f, 0.406f)
            val std = floatArrayOf(0.229f, 0.224f, 0.225f)
            for (i in 0 until plane) for (c in 0..2) {
                input[c * plane + i] = ((rgba[i * 4 + c].toInt() and 0xFF).toFloat() / maxV - mean[c]) / std[c]
            }
        } else {
            for (i in 0 until plane) for (c in 0..2) {
                input[c * plane + i] = ((rgba[i * 4 + c].toInt() and 0xFF) / 255f - 0.5f) / 0.5f
            }
        }
        val (out, shape) = run(m, input, longArrayOf(1, 3, mh.toLong(), mw.toLong()), isCancelled)
        if (shape.size != 4 || shape[0] != 1L || shape[1] < 1L || shape[2] != mh.toLong() || shape[3] != mw.toLong()) throw AiException("The model gave an unexpected result.")
        if (isCancelled()) throw AiCancelledException()
        // U²-Net masks are stretched to the full 0..1 range; MODNet's matte already is 0..1.
        var lo = 0f
        var hi = 1f
        if (m.kind == ModelKind.U2Net) {
            lo = Float.MAX_VALUE; hi = -Float.MAX_VALUE
            for (i in 0 until plane) { val v = out[i]; if (v < lo) lo = v; if (v > hi) hi = v }
            if (hi - lo < 1e-6f) { lo = 0f; hi = 1f }
        }
        val mask = ByteArray(plane) { i -> (((out[i] - lo) / (hi - lo)).coerceIn(0f, 1f) * 255f).roundToInt().toByte() }
        return applyMask(image, mask, mw, mh)
    }

    private fun modnetSize(w: Int, h: Int): Pair<Int, Int> {
        val ref = 512f
        val s = if (max(w, h) < ref || min(w, h) > ref) ref / min(w, h) else 1f
        fun r(v: Int) = max(32, ((v * s).toInt() / 32) * 32).coerceAtMost(1024)
        return r(w) to r(h)
    }

    /** Uses [mask] (one byte per pixel, [mw] x [mh]) as the see-through amount of [image]. */
    private fun applyMask(image: Image, mask: ByteArray, mw: Int, mh: Int): Image {
        val maskImage = Image.makeRaster(ImageInfo(mw, mh, ColorType.ALPHA_8, ColorAlphaType.PREMUL, null), mask, mw)
        try {
            val w = image.width
            val h = image.height
            val surface = Surface.makeRaster(ImageInfo(w, h, ColorType.N32, ColorAlphaType.PREMUL, image.colorSpace ?: ColorSpace.sRGB))
            return surface.use { s ->
                s.canvas.clear(0)
                s.canvas.drawImage(image, 0f, 0f)
                Paint().use { p ->
                    p.blendMode = BlendMode.DST_IN
                    s.canvas.drawImageRect(maskImage, Rect.makeWH(mw.toFloat(), mh.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, p, true)
                }
                s.makeImageSnapshot()
            }
        } finally {
            maskImage.close()
        }
    }

    // ---------------------------------------------------------------- upscaling

    /** Size of the result of upscaling a [w] x [h] picture [times] times, or null if too big. */
    fun upscaledSize(w: Int, h: Int, times: Int): Pair<Int, Int>? {
        val ow = w.toLong() * times
        val oh = h.toLong() * times
        if (ow > PhotoGeometry.MAX_SIDE || oh > PhotoGeometry.MAX_SIDE || ow * oh > PhotoGeometry.MAX_PIXELS) return null
        return ow.toInt() to oh.toInt()
    }

    /**
     * Makes [image] [times] (2 or 4) times bigger with [m], working in small tiles so memory stays
     * low. [progress] gets 0..1. A 4x model used for 2x is scaled down tile by tile.
     */
    fun upscale(image: Image, m: AiModel, times: Int, progress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }): Image {
        require(m.task == AiTask.Upscale)
        if (times != 2 && times != 4) throw AiException("Only 2x and 4x are possible.")
        if (m.scale < times) throw AiException("${m.title} can only make pictures ${m.scale} times bigger.")
        val w = image.width
        val h = image.height
        val (ow, oh) = upscaledSize(w, h, times) ?: throw AiException("The result would be too big. Make the photo smaller first.")
        val rgba = Pixels.rgba(image)
        val hasAlpha = (0 until w * h).any { (rgba[it * 4 + 3].toInt() and 0xFF) != 0xFF }
        val s = m.scale
        // The result keeps the photo's colour space (e.g. Display P3); tiles are converted back into it.
        val surface = Surface.makeRaster(ImageInfo(ow, oh, ColorType.N32, ColorAlphaType.PREMUL, image.colorSpace ?: ColorSpace.sRGB))
        try {
            val canvas = surface.canvas
            canvas.clear(0xFF000000.toInt())
            val tiles = ((w + TILE - 1) / TILE) * ((h + TILE - 1) / TILE)
            var done = 0
            val sampling = if (times == s) SamplingMode.DEFAULT else FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)
            for (ty in 0 until h step TILE) for (tx in 0 until w step TILE) {
                if (isCancelled()) throw AiCancelledException()
                val tw0 = min(TILE, w - tx)
                val th0 = min(TILE, h - ty)
                // The tile plus a margin of real pixels around it (hides seams), made a multiple of 4.
                val x0 = max(0, tx - PAD)
                val y0 = max(0, ty - PAD)
                val x1 = min(w, tx + tw0 + PAD)
                val y1 = min(h, ty + th0 + PAD)
                val iw = (x1 - x0 + 3) / 4 * 4
                val ih = (y1 - y0 + 3) / 4 * 4
                val plane = iw * ih
                val input = FloatArray(3 * plane)
                for (y in 0 until ih) {
                    val sy = min(y0 + y, h - 1)
                    for (x in 0 until iw) {
                        val sx = min(x0 + x, w - 1) // edge pixels repeated for the extra padding
                        val p = (sy * w + sx) * 4
                        val o = y * iw + x
                        input[o] = (rgba[p].toInt() and 0xFF) / 255f
                        input[plane + o] = (rgba[p + 1].toInt() and 0xFF) / 255f
                        input[2 * plane + o] = (rgba[p + 2].toInt() and 0xFF) / 255f
                    }
                }
                val (out, shape) = run(m, input, longArrayOf(1, 3, ih.toLong(), iw.toLong()), isCancelled)
                val outW = iw * s
                val outH = ih * s
                if (shape.size != 4 || shape[0] != 1L || shape[1] != 3L || shape[2] != outH.toLong() || shape[3] != outW.toLong()) throw AiException("The model gave an unexpected result.")
                // Keep only the tile itself (not the margin).
                val cx = (tx - x0) * s
                val cy = (ty - y0) * s
                val cw = tw0 * s
                val chh = th0 * s
                val oplane = outW * outH
                val tileBytes = ByteArray(cw * chh * 4)
                for (y in 0 until chh) for (x in 0 until cw) {
                    val o = (cy + y) * outW + (cx + x)
                    val d = (y * cw + x) * 4
                    tileBytes[d] = byte(out[o])
                    tileBytes[d + 1] = byte(out[oplane + o])
                    tileBytes[d + 2] = byte(out[2 * oplane + o])
                    tileBytes[d + 3] = 0xFF.toByte()
                }
                val tileImage = Image.makeRaster(ImageInfo(cw, chh, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB), tileBytes, cw * 4)
                try {
                    val k = times.toFloat() / s
                    canvas.drawImageRect(
                        tileImage, Rect.makeWH(cw.toFloat(), chh.toFloat()),
                        Rect.makeXYWH(tx * times.toFloat(), ty * times.toFloat(), cw * k, chh * k), sampling, null, true
                    )
                } finally {
                    tileImage.close()
                }
                done++
                progress(done.toFloat() / tiles)
            }
            if (hasAlpha) {
                // Transparency is enlarged smoothly and laid back on.
                val alpha = ByteArray(w * h) { rgba[it * 4 + 3] }
                val a = Image.makeRaster(ImageInfo(w, h, ColorType.ALPHA_8, ColorAlphaType.PREMUL, null), alpha, w)
                try {
                    Paint().use { p ->
                        p.blendMode = BlendMode.DST_IN
                        canvas.drawImageRect(a, Rect.makeWH(w.toFloat(), h.toFloat()), Rect.makeWH(ow.toFloat(), oh.toFloat()), SamplingMode.MITCHELL, p, true)
                    }
                } finally {
                    a.close()
                }
            }
            return surface.makeImageSnapshot()
        } finally {
            surface.close()
        }
    }

    private fun byte(v: Float): Byte = (v.coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()

    companion object {
        /** Tile size in input pixels: small enough for little memory, big enough to be quick. */
        const val TILE = 128
        /** Extra pixels read around each tile so tiles join without seams. */
        const val PAD = 10
        private const val DAMAGE = 0.65f
        private val watchdogs = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "ai-stop-watch").apply { isDaemon = true } }
    }
}

/** Reads pixels as RGBA bytes (not premultiplied, sRGB). */
object Pixels {
    fun rgba(image: Image): ByteArray {
        val info = ImageInfo(image.width, image.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
        val bmp = Bitmap()
        try {
            if (!bmp.allocPixels(info)) throw AiException("Not enough memory for this picture.")
            if (!image.readPixels(bmp, 0, 0)) throw AiException("Could not read the picture.")
            return bmp.readPixels(info, image.width * 4, 0, 0) ?: throw AiException("Could not read the picture.")
        } finally {
            bmp.close()
        }
    }
}

/** IEEE half-precision floats (used by the upscaling models), via the JDK's own conversion. */
internal object Half {
    fun fromFloat(f: Float): Short = java.lang.Float.floatToFloat16(f)
    fun toFloat(h: Short): Float = java.lang.Float.float16ToFloat(h)
}

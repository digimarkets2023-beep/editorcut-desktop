package app.editorcut.desktop.core.photo

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.EncodedOrigin
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.imageio.IIOImage
import javax.imageio.ImageIO
import javax.imageio.ImageWriteParam
import kotlin.math.max

/** A problem the user should see in plain words. */
class PhotoException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** An opened photo, already turned upright. */
class Photo(
    val image: Image,
    val format: PhotoFormat,
    val exif: ExifData?,
    val fileBytes: Long
) {
    val width: Int get() = image.width
    val height: Int get() = image.height
    val hasAlpha: Boolean get() = !image.isOpaque
}

/** Save settings. [quality] 1..100 is used by JPEG and WebP only. */
data class SaveOptions(
    val format: PhotoFormat = PhotoFormat.Jpeg,
    val quality: Int = 92,
    /** Keep camera details (make, model, date, exposure). Never thumbnails or maker notes. */
    val keepCameraDetails: Boolean = false,
    /** Also keep GPS location. Off by default for privacy. */
    val keepLocation: Boolean = false
)

object PhotoIo {
    /** Largest file the app reads (bytes). */
    const val MAX_FILE_BYTES = 512L * 1024 * 1024

    init {
        // ImageIO would otherwise write temporary copies of the user's pictures to the temp folder.
        ImageIO.setUseCache(false)
    }

    fun read(file: File): Photo {
        val size = runCatching { Files.size(file.toPath()) }.getOrElse { throw PhotoException("Can't read this file.", it) }
        if (size > MAX_FILE_BYTES) throw PhotoException("This file is too large (over 512 MB).")
        if (size == 0L) throw PhotoException("This file is empty.")
        val bytes = runCatching { file.readBytes() }.getOrElse { throw PhotoException("Can't read this file.", it) }
        return decode(bytes)
    }

    fun decode(bytes: ByteArray): Photo = try {
        decodeUnchecked(bytes)
    } catch (e: PhotoException) {
        throw e
    } catch (e: Exception) {
        // Decoders can throw anything on a crafted file: always turn it into a plain message.
        throw PhotoException("This file is damaged or not supported.", e)
    }

    private fun decodeUnchecked(bytes: ByteArray): Photo {
        val format = PhotoFormat.sniff(bytes.copyOf(minOf(bytes.size, 32)))
            ?: throw PhotoException("This is not a photo format EditorCut can open.")
        val exif = ExifData.extract(bytes, format)?.let { ExifData.parse(it) }
        val image = if (format == PhotoFormat.Tiff) decodeWithImageIo(bytes) else decodeWithSkia(bytes, format)
        return Photo(image, format, exif, bytes.size.toLong())
    }

    /** [heapPerPixel] = bytes per pixel this path needs on the Java heap at the same time. */
    private fun checkSize(w: Int, h: Int, heapPerPixel: Long = 12) {
        if (w <= 0 || h <= 0) throw PhotoException("This photo has no size.")
        if (w > PhotoGeometry.MAX_SIDE || h > PhotoGeometry.MAX_SIDE || w.toLong() * h > PhotoGeometry.MAX_PIXELS) {
            throw PhotoException("This photo is too large ($w x $h). The limit is 120 megapixels.")
        }
        // Opening needs the picture about 3 times (original, preview, saving): refuse early instead of crashing.
        val rt = Runtime.getRuntime()
        val free = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
        val need = w.toLong() * h * heapPerPixel
        if (need > free) {
            System.gc()
            val again = rt.maxMemory() - (rt.totalMemory() - rt.freeMemory())
            if (need > again) throw PhotoException("Not enough memory to open this photo ($w x $h). Close other photos and try again.")
        }
    }

    private fun decodeWithSkia(bytes: ByteArray, format: PhotoFormat): Image {
        val codec = runCatching { Codec.makeFromData(Data.makeFromBytes(bytes)) }
            .getOrElse { throw PhotoException("This ${format.label} file is damaged or not supported.", it) }
        try {
            // Size is checked from the header, before any pixels are decoded.
            checkSize(codec.width, codec.height)
            val info = ImageInfo(codec.width, codec.height, ColorType.N32, ColorAlphaType.PREMUL, codec.colorSpace ?: ColorSpace.sRGB)
            val bitmap = Bitmap()
            if (!bitmap.allocPixels(info)) throw PhotoException("Not enough memory to open this photo.")
            try {
                codec.readPixels(bitmap, 0) // first frame of a GIF
            } catch (e: Exception) {
                bitmap.close()
                throw PhotoException("This ${format.label} file is damaged or incomplete.", e)
            }
            bitmap.setImmutable()
            val raw = Image.makeFromBitmap(bitmap)
            return upright(raw, codec.encodedOrigin)
        } finally {
            codec.close()
        }
    }

    private fun decodeWithImageIo(bytes: ByteArray): Image {
        val input = ImageIO.createImageInputStream(ByteArrayInputStream(bytes))
        try {
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull()
                ?: throw PhotoException("This TIFF file is not supported.")
            try {
                reader.setInput(input, true, true) // ignore metadata
                // Estimate the decoder's own buffer from the file's sample layout; refuse exotic layouts.
                val sm = reader.getRawImageType(0)?.sampleModel
                val bits = sm?.sampleSize?.sum() ?: 32
                if (sm != null && (sm.numBands > 4 || sm.sampleSize.any { it > 16 })) {
                    throw PhotoException("This TIFF uses a sample format EditorCut can't open (more than 16 bits or 4 channels).")
                }
                // decoder raster + one row buffer + Skia's 4 bytes per pixel
                checkSize(reader.getWidth(0), reader.getHeight(0), heapPerPixel = (bits + 7) / 8L + 4)
                val buffered = runCatching { reader.read(0) }
                    .getOrElse { if (it is OutOfMemoryError) throw it; throw PhotoException("This TIFF file is damaged or not supported.", it) }
                return fromBufferedImage(buffered)
            } finally {
                reader.dispose()
            }
        } finally {
            input?.close()
        }
    }

    /** Applies the camera's orientation so the picture is stored upright. */
    private fun upright(image: Image, origin: EncodedOrigin): Image {
        val edits = when (origin) {
            EncodedOrigin.TOP_LEFT -> return image
            EncodedOrigin.TOP_RIGHT -> PhotoEdits(flipH = true)
            EncodedOrigin.BOTTOM_RIGHT -> PhotoEdits(quarterTurns = 2)
            EncodedOrigin.BOTTOM_LEFT -> PhotoEdits(flipV = true)
            EncodedOrigin.LEFT_TOP -> PhotoEdits(quarterTurns = 1, flipH = true)
            EncodedOrigin.RIGHT_TOP -> PhotoEdits(quarterTurns = 1)
            EncodedOrigin.RIGHT_BOTTOM -> PhotoEdits(quarterTurns = 1, flipV = true)
            EncodedOrigin.LEFT_BOTTOM -> PhotoEdits(quarterTurns = 3)
            else -> return image
        }
        return PhotoRenderer.render(image, edits)
    }

    fun fromBufferedImage(src: BufferedImage): Image {
        val w = src.width
        val h = src.height
        val bytes = ByteArray(Math.multiplyExact(Math.multiplyExact(w, h), 4))
        val row = IntArray(w) // one row at a time: no second full-size copy
        for (y in 0 until h) {
            src.getRGB(0, y, w, 1, row, 0, w)
            var i = y * w * 4
            for (c in row) {
                bytes[i] = c.toByte()                // B
                bytes[i + 1] = (c shr 8).toByte()    // G
                bytes[i + 2] = (c shr 16).toByte()   // R
                bytes[i + 3] = (c ushr 24).toByte()  // A
                i += 4
            }
        }
        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
        return Image.makeRaster(info, bytes, w * 4)
    }

    /** Pixels in sRGB as a BufferedImage, optionally flattened onto white (no transparency). */
    fun toBufferedImage(image: Image, keepAlpha: Boolean): BufferedImage {
        val w = image.width
        val h = image.height
        val src = if (keepAlpha || image.isOpaque) image else flatten(image)
        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
        val bitmap = Bitmap()
        bitmap.allocPixels(info)
        try {
            if (!src.readPixels(bitmap)) throw PhotoException("Could not prepare the picture for saving.")
            val out = BufferedImage(w, h, if (keepAlpha) BufferedImage.TYPE_INT_ARGB else BufferedImage.TYPE_INT_RGB)
            val row = IntArray(w)
            val rowInfo = ImageInfo(w, 1, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
            for (y in 0 until h) { // row by row: never a second full-size copy on the heap
                val bytes = bitmap.readPixels(rowInfo, w * 4, 0, y)?.takeIf { it.size >= w * 4 }
                    ?: throw PhotoException("Could not prepare the picture for saving.")
                for (x in 0 until w) {
                    val i = x * 4
                    row[x] = ((bytes[i + 3].toInt() and 0xFF) shl 24) or ((bytes[i + 2].toInt() and 0xFF) shl 16) or
                        ((bytes[i + 1].toInt() and 0xFF) shl 8) or (bytes[i].toInt() and 0xFF)
                }
                out.setRGB(0, y, w, 1, row, 0, w)
            }
            return out
        } finally {
            bitmap.close()
        }
    }

    /** Draws the picture onto white (for formats without transparency). */
    fun flatten(image: Image): Image {
        val surface = Surface.makeRaster(ImageInfo(image.width, image.height, ColorType.N32, ColorAlphaType.PREMUL, image.colorSpace ?: ColorSpace.sRGB))
        surface.use {
            it.canvas.clear(0xFFFFFFFF.toInt())
            it.canvas.drawImage(image, 0f, 0f)
            return it.makeImageSnapshot()
        }
    }

    /** Encodes [image] (already edited) with [options]; [exif] is the original's camera details. */
    fun encode(image: Image, options: SaveOptions, exif: ExifData? = null): ByteArray {
        val f = options.format
        require(f.canWrite) { "${f.label} can't be saved" }
        val opaque = !f.alpha || image.isOpaque
        val src = if (!f.alpha && !image.isOpaque) flatten(image) else image
        val q = options.quality.coerceIn(1, 100)
        var bytes = when (f) {
            PhotoFormat.Jpeg -> src.encodeToData(EncodedImageFormat.JPEG, q)
            PhotoFormat.Png -> src.encodeToData(EncodedImageFormat.PNG, 100)
            PhotoFormat.Webp -> src.encodeToData(EncodedImageFormat.WEBP, q)
            else -> null
        }?.bytes ?: if (f in listOf(PhotoFormat.Bmp, PhotoFormat.Gif, PhotoFormat.Tiff)) {
            encodeWithImageIo(src, f, keepAlpha = f.alpha && !opaque)
        } else {
            throw PhotoException("Could not save as ${f.label}.")
        }
        if (f.metadata && options.keepCameraDetails && exif != null) {
            exif.sanitized(options.keepLocation)?.let { tiff ->
                bytes = ExifData.embed(bytes, f, tiff, image.width, image.height, alpha = !opaque)
            }
        }
        return bytes
    }

    private fun encodeWithImageIo(image: Image, format: PhotoFormat, keepAlpha: Boolean): ByteArray {
        val name = when (format) {
            PhotoFormat.Bmp -> "bmp"
            PhotoFormat.Gif -> "gif"
            else -> "tiff"
        }
        val buffered = toBufferedImage(image, keepAlpha && format != PhotoFormat.Bmp)
        val writer = ImageIO.getImageWritersByFormatName(name).asSequence().firstOrNull()
            ?: throw PhotoException("Could not save as ${format.label}.")
        val out = ByteArrayOutputStream()
        ImageIO.createImageOutputStream(out).use { ios ->
            writer.output = ios
            val param = writer.defaultWriteParam
            if (format == PhotoFormat.Tiff && param.canWriteCompressed()) {
                param.compressionMode = ImageWriteParam.MODE_EXPLICIT
                param.compressionType = "Deflate" // lossless and much smaller than uncompressed
            }
            writer.write(null, IIOImage(buffered, null, null), param)
            writer.dispose()
        }
        return out.toByteArray()
    }

    private const val PART_PREFIX = ".editorcut-"
    private const val PART_SUFFIX = ".part"

    /** Temporary files left by a crash or power cut more than a day ago. */
    private fun removeStaleParts(dir: File) {
        val dayAgo = System.currentTimeMillis() - 24L * 3600 * 1000
        runCatching {
            dir.listFiles { f -> f.isFile && f.name.startsWith(PART_PREFIX) && f.name.endsWith(PART_SUFFIX) && f.lastModified() < dayAgo }
                ?.take(100)?.forEach { it.delete() }
        }
    }

    /**
     * Temporary files are private (owner-only) on macOS/Linux; give the saved photo the replaced
     * file's permissions, or the usual rw-r--r-- for a new file.
     */
    private fun copyPermissions(target: File, tmp: java.nio.file.Path) {
        val view = Files.getFileAttributeView(tmp, java.nio.file.attribute.PosixFileAttributeView::class.java) ?: return
        runCatching {
            val perms = if (target.exists()) Files.getPosixFilePermissions(target.toPath())
            else java.nio.file.attribute.PosixFilePermissions.fromString("rw-r--r--")
            view.setPermissions(perms)
        }
    }

    /**
     * Writes [bytes] to [target] safely: first to a temporary file in the same folder, then
     * renamed over the target, so a crash or full disk never leaves a half-written photo.
     * With [overwrite] false an existing file is never replaced (returns false).
     */
    fun writeAtomically(target: File, bytes: ByteArray, overwrite: Boolean = true): Boolean {
        val dir = target.absoluteFile.parentFile ?: throw PhotoException("Can't save here.")
        removeStaleParts(dir)
        val tmp = Files.createTempFile(dir.toPath(), PART_PREFIX, PART_SUFFIX)
        try {
            Files.newOutputStream(tmp).use { it.write(bytes) }
            java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.WRITE).use { it.force(true) }
            copyPermissions(target, tmp)
            if (!overwrite) {
                return try {
                    // A hard link fails atomically if the name exists (a plain move can replace on macOS/Linux).
                    Files.createLink(target.toPath(), tmp)
                    true
                } catch (_: java.nio.file.FileAlreadyExistsException) {
                    false
                } catch (_: Exception) {
                    // File systems without hard links (FAT, exFAT, some network drives).
                    try {
                        Files.move(tmp, target.toPath())
                        true
                    } catch (_: java.nio.file.FileAlreadyExistsException) {
                        false
                    }
                }
            }
            try {
                Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp, target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
            return true
        } finally {
            Files.deleteIfExists(tmp)
        }
    }
}

/** Draws a photo with [PhotoEdits] applied, from the original pixels, in one resampling step. */
object PhotoRenderer {
    /**
     * @param maxSide if set, the result is scaled down to fit (used for fast previews).
     * @param ignoreCrop draw the whole rotated picture (the crop tool shows the box on top).
     */
    fun render(
        source: Image, edits: PhotoEdits, maxSide: Int? = null, ignoreCrop: Boolean = false,
        ignoreColor: Boolean = false, skipVignette: Boolean = false, ignoreLayers: Boolean = false
    ): Image {
        // An AI result replaces the original picture. It belongs to the undo history, so it is never
        // handed out (callers may close what they get) and never closed here.
        val base = edits.base?.image
        val src = base ?: source
        val coloured = renderShapeAndColour(src, edits, maxSide, ignoreCrop, ignoreColor, skipVignette)
        val out = if (ignoreLayers || edits.layers.isEmpty()) coloured else {
            val drawn = try {
                Layers.drawOn(coloured, edits.layers)
            } catch (e: Throwable) {
                if (coloured !== src) coloured.close()
                throw e
            }
            // drawOn returns its input when no layer is visible: then that picture is the result.
            if (drawn !== coloured && coloured !== src) coloured.close()
            drawn
        }
        return if (base != null && out === base) copyOf(base) else out
    }

    private fun copyOf(image: Image): Image {
        val surface = Surface.makeRaster(ImageInfo(image.width, image.height, ColorType.N32, ColorAlphaType.PREMUL, image.colorSpace ?: ColorSpace.sRGB))
        return surface.use { s -> s.canvas.clear(0); s.canvas.drawImage(image, 0f, 0f); s.makeImageSnapshot() }
    }

    private fun renderShapeAndColour(
        source: Image, edits: PhotoEdits, maxSide: Int?, ignoreCrop: Boolean, ignoreColor: Boolean, skipVignette: Boolean
    ): Image {
        val shaped = if (edits.isGeometryIdentity && maxSide == null) source else renderGeometry(source, edits, maxSide, ignoreCrop)
        if (ignoreColor || edits.isColorIdentity) return shaped
        var params = ColorPipeline.params(edits)
        if (skipVignette) params = params.copy(adjust = params.adjust.copy(vignette = 0f))
        try {
            return ColorShader.apply(shaped, params)
        } finally {
            // Free the in-between picture at once (native memory is not seen by the Java garbage collector).
            if (shaped !== source) shaped.close()
        }
    }

    private fun renderGeometry(source: Image, edits: PhotoEdits, maxSide: Int?, ignoreCrop: Boolean): Image {
        val sw = source.width
        val sh = source.height
        val frame = PhotoGeometry.frameSize(sw, sh, edits)
        val active = if (ignoreCrop) edits.copy(crop = CropRect(), resize = null) else edits
        val crop = PhotoGeometry.cropPixels(frame, active.crop)
        var out = PhotoGeometry.outputSize(sw, sh, active)
        if (maxSide != null && max(out.width, out.height) > maxSide) {
            val f = maxSide.toDouble() / max(out.width, out.height)
            out = PhotoGeometry.clamp(out.width * f, out.height * f)
        }
        val sx = out.width.toFloat() / crop[2]
        val sy = out.height.toFloat() / crop[3]
        val zoom = PhotoGeometry.straightenScale(frame.width, frame.height, edits.straighten)

        val info = ImageInfo(out.width, out.height, ColorType.N32, ColorAlphaType.PREMUL, source.colorSpace ?: ColorSpace.sRGB)
        val surface = Surface.makeRaster(info)
        surface.use {
            val c = it.canvas
            c.clear(0)
            c.scale(sx, sy)
            c.translate(-crop[0].toFloat(), -crop[1].toFloat())
            c.translate(frame.width / 2f, frame.height / 2f)
            if (edits.straighten != 0f) c.rotate(edits.straighten)
            if (zoom != 1f) c.scale(zoom, zoom)
            c.scale(if (edits.flipH) -1f else 1f, if (edits.flipV) -1f else 1f)
            c.rotate(90f * (edits.quarterTurns % 4))
            c.translate(-sw / 2f, -sh / 2f)
            val scale = minOf(sx, sy) * zoom
            val sampling: SamplingMode = when {
                scale < 0.5f -> FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)
                edits.straighten == 0f && scale == 1f -> SamplingMode.DEFAULT // exact pixel copy
                else -> SamplingMode.MITCHELL
            }
            val paint = Paint().apply { isAntiAlias = edits.straighten != 0f }
            c.drawImageRect(source, Rect.makeWH(sw.toFloat(), sh.toFloat()), Rect.makeWH(sw.toFloat(), sh.toFloat()), sampling, paint, true)
            paint.close()
            return it.makeImageSnapshot()
        }
    }
}

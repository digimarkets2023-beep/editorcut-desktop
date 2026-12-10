package app.editorcut.desktop.core.photo

import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Small helpers to make and read test pictures pixel by pixel (ARGB ints). */
object TestImages {
    fun image(w: Int, h: Int, pixel: (x: Int, y: Int) -> Int): Image {
        val bytes = ByteArray(w * h * 4)
        for (y in 0 until h) for (x in 0 until w) {
            val c = pixel(x, y)
            val i = (y * w + x) * 4
            bytes[i] = c.toByte(); bytes[i + 1] = (c shr 8).toByte(); bytes[i + 2] = (c shr 16).toByte(); bytes[i + 3] = (c ushr 24).toByte()
        }
        return Image.makeRaster(ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB), bytes, w * 4)
    }

    fun pixels(image: Image): Array<IntArray> {
        val w = image.width
        val h = image.height
        val info = ImageInfo(w, h, ColorType.BGRA_8888, ColorAlphaType.UNPREMUL, ColorSpace.sRGB)
        val bmp = Bitmap().apply { allocPixels(info) }
        check(image.readPixels(bmp))
        val b = bmp.readPixels(info, w * 4, 0, 0)!!
        return Array(h) { y ->
            IntArray(w) { x ->
                val i = (y * w + x) * 4
                ((b[i + 3].toInt() and 0xFF) shl 24) or ((b[i + 2].toInt() and 0xFF) shl 16) or
                    ((b[i + 1].toInt() and 0xFF) shl 8) or (b[i].toInt() and 0xFF)
            }
        }
    }

    fun close(a: Int, b: Int, tolerance: Int): Boolean =
        (0..3).all { s -> kotlin.math.abs(((a shr (s * 8)) and 0xFF) - ((b shr (s * 8)) and 0xFF)) <= tolerance }

    /** A TIFF-structured EXIF block (little-endian) like a phone writes: orientation, maker note, GPS, thumbnail IFD. */
    fun exifBlock(orientation: Int = 6, withGps: Boolean = true): ByteArray {
        val b = ByteBuffer.allocate(400).order(ByteOrder.LITTLE_ENDIAN)
        b.put("II".toByteArray()).putShort(42).putInt(8)
        // IFD0 at 8: Make, Orientation, ExifIFD, GPS IFD  (4 entries)
        val ifd0 = 8
        val exifAt = ifd0 + 2 + 4 * 12 + 4         // 62
        val gpsAt = exifAt + 2 + 2 * 12 + 4         // 92
        val ifd1 = gpsAt + 2 + 2 * 12 + 4           // 122
        val data = ifd1 + 2 + 2 * 12 + 4            // 152
        b.position(ifd0)
        b.putShort(if (withGps) 4 else 3)
        b.putShort(0x010F).putShort(2).putInt(6).putInt(data)          // Make -> "Canon\0"
        b.putShort(0x0112).putShort(3).putInt(1).putShort(orientation.toShort()).putShort(0)
        b.putShort(0x8769.toShort()).putShort(4).putInt(1).putInt(exifAt)
        if (withGps) b.putShort(0x8825.toShort()).putShort(4).putInt(1).putInt(gpsAt) else b.put(ByteArray(12))
        b.putInt(ifd1)
        // Exif IFD: ISO 200, MakerNote (secret 8 bytes)
        b.position(exifAt)
        b.putShort(2)
        b.putShort(0x8827.toShort()).putShort(3).putInt(1).putShort(200).putShort(0)
        b.putShort(0x927C.toShort()).putShort(7).putInt(8).putInt(data + 8)
        b.putInt(0)
        // GPS IFD: LatitudeRef "N", Latitude 3 rationals
        b.position(gpsAt)
        b.putShort(2)
        b.putShort(1).putShort(2).putInt(2).put('N'.code.toByte()).put(0).putShort(0)
        b.putShort(2).putShort(5).putInt(3).putInt(data + 16)
        b.putInt(0)
        // IFD1 (thumbnail): JPEGInterchangeFormat + length
        b.position(ifd1)
        b.putShort(2)
        b.putShort(0x0201).putShort(4).putInt(1).putInt(data + 40)
        b.putShort(0x0202).putShort(4).putInt(1).putInt(8)
        b.putInt(0)
        b.position(data)
        b.put("Canon\u0000".toByteArray()).putShort(0)                // 8
        b.put("SECRETMN".toByteArray())                                // maker note 8
        repeat(3) { b.putInt(51).putInt(1) }                           // 24 -> latitude
        b.put("THUMBNAI".toByteArray())                                // thumbnail bytes
        return b.array().copyOf(b.position())
    }
}

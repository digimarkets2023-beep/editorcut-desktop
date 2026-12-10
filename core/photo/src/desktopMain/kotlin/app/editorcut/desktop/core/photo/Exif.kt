package app.editorcut.desktop.core.photo

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Camera details (EXIF) of a photo.
 *
 * Reading is defensive (files are untrusted): every offset is bounds-checked, loops are capped,
 * and anything odd simply ends parsing.
 *
 * Writing never copies the original block. It rebuilds a small new block from an allowlist of
 * harmless tags, so these never leak into a saved file:
 * - the embedded thumbnail (it would still show the uncropped original),
 * - maker notes (may hold previews and serial numbers), XMP, comments, owner and artist names,
 * - the orientation tag (the picture is already saved upright),
 * - location, unless the user asks to keep it.
 */
class ExifData private constructor(
    private val order: ByteOrder,
    private val ifd0: List<Entry>,
    private val exif: List<Entry>,
    private val gps: List<Entry>
) {
    private class Entry(val tag: Int, val type: Int, val count: Int, val value: ByteArray)

    /** 1..8 as in the EXIF standard; 1 = upright. */
    val orientation: Int get() = ifd0.firstOrNull { it.tag == TAG_ORIENTATION }?.let { readShort(it) } ?: 1
    val hasLocation: Boolean get() = gps.any { it.tag in 1..4 }
    val make: String? get() = ascii(ifd0, 0x010F)
    val model: String? get() = ascii(ifd0, 0x0110)
    val dateTaken: String? get() = ascii(exif, 0x9003) ?: ascii(ifd0, 0x0132)

    /** True when saving with [keepLocation] would write anything. */
    fun hasKeepable(keepLocation: Boolean): Boolean =
        ifd0.any { it.tag in IFD0_KEEP } || exif.any { it.tag in EXIF_KEEP } || (keepLocation && gps.isNotEmpty())

    private fun ascii(list: List<Entry>, tag: Int): String? = list.firstOrNull { it.tag == tag && it.type == 2 }
        ?.value?.toString(Charsets.ISO_8859_1)?.trimEnd('\u0000', ' ')?.takeIf { it.isNotEmpty() }

    private fun readShort(e: Entry): Int? =
        if (e.type == 3 && e.value.size >= 2) ByteBuffer.wrap(e.value).order(order).short.toInt() and 0xFFFF else null

    /**
     * A new TIFF-structured EXIF block with only allowlisted tags, or null if nothing is left.
     * The same byte order as the original is used, so values are copied unchanged.
     */
    fun sanitized(keepLocation: Boolean): ByteArray? {
        val keep0 = ifd0.filter { it.tag in IFD0_KEEP && it.value.size <= MAX_KEEP_VALUE }
        val keepExif = exif.filter { it.tag in EXIF_KEEP && it.value.size <= MAX_KEEP_VALUE }
        val keepGps = if (keepLocation) gps.filter { it.value.size <= MAX_KEEP_VALUE } else emptyList()
        if (keep0.isEmpty() && keepExif.isEmpty() && keepGps.isEmpty()) return null

        // Layout: header(8) | IFD0 | ExifIFD | GPS IFD | values. Pointer entries are filled in below.
        val ifd0Entries = keep0.size + (if (keepExif.isNotEmpty()) 1 else 0) + (if (keepGps.isNotEmpty()) 1 else 0)
        fun ifdSize(n: Int) = if (n == 0) 0 else 2 + n * 12 + 4
        val ifd0At = 8
        val exifAt = ifd0At + ifdSize(ifd0Entries)
        val gpsAt = exifAt + ifdSize(keepExif.size)
        var dataAt = gpsAt + ifdSize(keepGps.size)

        val data = ByteArrayOutputStream()
        val out = ByteBuffer.allocate(dataAt).order(order)
        out.put(if (order == ByteOrder.LITTLE_ENDIAN) "II".toByteArray() else "MM".toByteArray())
        out.putShort(42).putInt(ifd0At)

        fun writeIfd(at: Int, entries: List<Entry>, pointers: List<Pair<Int, Int>>) {
            out.position(at)
            val all = (entries.map { it.tag to it } + pointers.map { it.first to null }).sortedBy { it.first }
            out.putShort(all.size.toShort())
            for ((tag, e) in all) {
                out.putShort(tag.toShort())
                if (e == null) {
                    out.putShort(4).putInt(1).putInt(pointers.first { it.first == tag }.second)
                    continue
                }
                out.putShort(e.type.toShort()).putInt(e.count)
                if (e.value.size <= 4) {
                    out.put(e.value.copyOf(4))
                } else {
                    out.putInt(dataAt + data.size())
                    data.write(e.value)
                    if (e.value.size % 2 == 1) data.write(0) // values start on even offsets
                }
            }
            out.putInt(0) // no next IFD: drops the thumbnail IFD
        }
        val pointers = buildList {
            if (keepExif.isNotEmpty()) add(TAG_EXIF_IFD to exifAt)
            if (keepGps.isNotEmpty()) add(TAG_GPS_IFD to gpsAt)
        }
        writeIfd(ifd0At, keep0, pointers)
        if (keepExif.isNotEmpty()) writeIfd(exifAt, keepExif, emptyList())
        if (keepGps.isNotEmpty()) writeIfd(gpsAt, keepGps, emptyList())
        val block = out.array() + data.toByteArray()
        return block.takeIf { it.size <= MAX_BLOCK } // too big: save without camera details rather than fail
    }

    companion object {
        private const val TAG_ORIENTATION = 0x0112
        private const val TAG_EXIF_IFD = 0x8769
        private const val TAG_GPS_IFD = 0x8825
        private const val MAX_ENTRIES = 512
        private const val MAX_VALUE = 64 * 1024

        /** Make, model, date, copyright, resolution. (Artist is not kept: cameras fill in owner names.) */
        private val IFD0_KEEP = setOf(0x010F, 0x0110, 0x0132, 0x8298, 0x011A, 0x011B, 0x0128)

        /** Largest single value written back, and largest block (fits a JPEG segment). */
        private const val MAX_KEEP_VALUE = 4096
        private const val MAX_BLOCK = 60_000

        /** Total bytes one parse may copy (overlapping values can't blow up memory). */
        private const val PARSE_BUDGET = 256 * 1024

        /** Exposure settings, dates, lens. No maker notes, comments, owner or serial numbers. */
        private val EXIF_KEEP = setOf(
            0x829A, 0x829D, 0x8822, 0x8827, 0x8830, 0x8832, 0x9000, 0x9003, 0x9004, 0x9010, 0x9011, 0x9012,
            0x9201, 0x9202, 0x9203, 0x9204, 0x9205, 0x9207, 0x9208, 0x9209, 0x920A, 0x9290, 0x9291, 0x9292,
            0xA001, 0xA402, 0xA403, 0xA404, 0xA405, 0xA406, 0xA408, 0xA409, 0xA40A, 0xA40C, 0xA432, 0xA433, 0xA434
        )

        private val TYPE_SIZE = mapOf(1 to 1, 2 to 1, 3 to 2, 4 to 4, 5 to 8, 6 to 1, 7 to 1, 8 to 2, 9 to 4, 10 to 8, 11 to 4, 12 to 8)

        /** Parses a TIFF-structured EXIF block ("II*\0" / "MM\0*"); null if it is not one. */
        fun parse(tiff: ByteArray): ExifData? = runCatching {
            if (tiff.size < 8) return null
            val order = when {
                tiff[0] == 'I'.code.toByte() && tiff[1] == 'I'.code.toByte() -> ByteOrder.LITTLE_ENDIAN
                tiff[0] == 'M'.code.toByte() && tiff[1] == 'M'.code.toByte() -> ByteOrder.BIG_ENDIAN
                else -> return null
            }
            val buf = ByteBuffer.wrap(tiff).order(order)
            if (buf.getShort(2).toInt() != 42) return null
            val budget = intArrayOf(PARSE_BUDGET)
            val ifd0 = readIfd(buf, buf.getInt(4), budget)
            fun pointer(tag: Int) = ifd0.firstOrNull { it.tag == tag && it.value.size >= 4 }
                ?.let { ByteBuffer.wrap(it.value).order(order).int }
            val exif = pointer(TAG_EXIF_IFD)?.let { readIfd(buf, it, budget) }.orEmpty()
            val gps = pointer(TAG_GPS_IFD)?.let { readIfd(buf, it, budget) }.orEmpty()
            ExifData(order, ifd0.filter { it.tag != TAG_EXIF_IFD && it.tag != TAG_GPS_IFD }, exif, gps)
        }.getOrNull()

        private fun readIfd(buf: ByteBuffer, at: Int, budget: IntArray): List<Entry> {
            if (at < 8 || at > buf.limit() - 2) return emptyList()
            val n = buf.getShort(at).toInt() and 0xFFFF
            if (n > MAX_ENTRIES || at + 2 + n * 12L > buf.limit()) return emptyList()
            val list = ArrayList<Entry>(n)
            val seen = HashSet<Int>()
            for (i in 0 until n) {
                val p = at + 2 + i * 12
                val tag = buf.getShort(p).toInt() and 0xFFFF
                val type = buf.getShort(p + 2).toInt() and 0xFFFF
                val count = buf.getInt(p + 4)
                val unit = TYPE_SIZE[type] ?: continue
                if (count < 0) continue
                val size = count.toLong() * unit
                if (size > MAX_VALUE) continue
                val start = if (size <= 4) p + 8 else buf.getInt(p + 8)
                if (start < 0 || start + size > buf.limit()) continue
                if (!seen.add(tag)) continue // first entry of each tag only
                if (size > budget[0]) break
                budget[0] -= size.toInt()
                val value = ByteArray(size.toInt())
                buf.get(start, value)
                list += Entry(tag, type, count, value)
            }
            return list
        }

        /** Finds the EXIF block inside a JPEG, PNG or WebP file; null if there is none. */
        fun extract(file: ByteArray, format: PhotoFormat): ByteArray? = runCatching {
            when (format) {
                PhotoFormat.Jpeg -> jpegExif(file)
                PhotoFormat.Png -> pngChunk(file, "eXIf")
                PhotoFormat.Webp -> riffChunk(file, "EXIF")?.let { stripExifHeader(it) }
                else -> null
            }
        }.getOrNull()

        private fun stripExifHeader(b: ByteArray): ByteArray =
            if (b.size > 6 && b.copyOfRange(0, 6).contentEquals(EXIF_HEADER)) b.copyOfRange(6, b.size) else b

        private val EXIF_HEADER = byteArrayOf(0x45, 0x78, 0x69, 0x66, 0, 0) // "Exif\0\0"

        private fun jpegExif(f: ByteArray): ByteArray? {
            var p = 2
            while (p + 4 <= f.size) {
                if (f[p].toInt() and 0xFF != 0xFF) return null
                val marker = f[p + 1].toInt() and 0xFF
                if (marker == 0xD8 || marker in 0xD0..0xD7 || marker == 0x01) { p += 2; continue }
                if (marker == 0xDA || marker == 0xD9) return null // image data starts: no more headers
                val len = ((f[p + 2].toInt() and 0xFF) shl 8) or (f[p + 3].toInt() and 0xFF)
                if (len < 2 || p + 2 + len > f.size) return null
                if (marker == 0xE1 && len > 8 && f.copyOfRange(p + 4, p + 10).contentEquals(EXIF_HEADER)) {
                    return f.copyOfRange(p + 10, p + 2 + len)
                }
                p += 2 + len
            }
            return null
        }

        private fun pngChunk(f: ByteArray, type: String): ByteArray? {
            var p = 8
            while (p + 12 <= f.size) {
                val len = ByteBuffer.wrap(f, p, 4).int
                if (len < 0 || p + 12L + len > f.size) return null
                val t = String(f, p + 4, 4, Charsets.ISO_8859_1)
                if (t == type) return f.copyOfRange(p + 8, p + 8 + len)
                if (t == "IDAT" || t == "IEND") return null
                p += 12 + len
            }
            return null
        }

        private fun riffChunk(f: ByteArray, fourcc: String): ByteArray? {
            var p = 12
            while (p + 8 <= f.size) {
                val t = String(f, p, 4, Charsets.ISO_8859_1)
                val len = ByteBuffer.wrap(f, p + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (len < 0 || p + 8L + len > f.size) return null
                if (t == fourcc) return f.copyOfRange(p + 8, p + 8 + len)
                p += 8 + len + (len and 1)
            }
            return null
        }

        // ---- Writing an EXIF block into a freshly encoded file ----

        /** Returns [encoded] with [tiff] added as its EXIF block. Only for formats with `metadata`. */
        fun embed(encoded: ByteArray, format: PhotoFormat, tiff: ByteArray, width: Int, height: Int, alpha: Boolean): ByteArray =
            when (format) {
                PhotoFormat.Jpeg -> embedJpeg(encoded, tiff)
                PhotoFormat.Png -> embedPng(encoded, tiff)
                PhotoFormat.Webp -> embedWebp(encoded, tiff, width, height, alpha)
                else -> encoded
            }

        private fun embedJpeg(f: ByteArray, tiff: ByteArray): ByteArray {
            val payload = EXIF_HEADER + tiff
            if (payload.size + 2 > 0xFFFF) return f // cannot happen (sanitized caps the size); never fail a save over it
            val seg = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), ((payload.size + 2) shr 8).toByte(), (payload.size + 2).toByte()) + payload
            // Right after the JFIF header if present, else right after the start marker.
            var at = 2
            if (f.size > 6 && f[2] == 0xFF.toByte() && f[3] == 0xE0.toByte()) {
                at = 4 + (((f[4].toInt() and 0xFF) shl 8) or (f[5].toInt() and 0xFF))
            }
            return f.copyOfRange(0, at) + seg + f.copyOfRange(at, f.size)
        }

        private fun embedPng(f: ByteArray, tiff: ByteArray): ByteArray {
            // Insert before the first IDAT chunk.
            var p = 8
            while (p + 12 <= f.size) {
                val len = ByteBuffer.wrap(f, p, 4).int
                if (String(f, p + 4, 4, Charsets.ISO_8859_1) == "IDAT") break
                p += 12 + len
            }
            val type = "eXIf".toByteArray(Charsets.ISO_8859_1)
            val crc = CRC32().apply { update(type); update(tiff) }.value
            val chunk = ByteBuffer.allocate(12 + tiff.size).putInt(tiff.size).put(type).put(tiff).putInt(crc.toInt()).array()
            return f.copyOfRange(0, p) + chunk + f.copyOfRange(p, f.size)
        }

        private fun embedWebp(f: ByteArray, tiff: ByteArray, width: Int, height: Int, alpha: Boolean): ByteArray {
            val chunks = ByteArrayOutputStream()
            var p = 12
            var hasVp8x = false
            val body = ByteArrayOutputStream()
            while (p + 8 <= f.size) {
                val t = String(f, p, 4, Charsets.ISO_8859_1)
                val len = ByteBuffer.wrap(f, p + 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
                val end = p + 8 + len + (len and 1)
                if (t == "VP8X") {
                    hasVp8x = true
                    val c = f.copyOfRange(p, end)
                    c[8] = (c[8].toInt() or 0x08).toByte() // EXIF flag
                    body.write(c)
                } else if (t != "EXIF") {
                    body.write(f, p, minOf(end, f.size) - p)
                }
                p = end
            }
            if (!hasVp8x) {
                val x = ByteBuffer.allocate(18).order(ByteOrder.LITTLE_ENDIAN)
                x.put("VP8X".toByteArray()).putInt(10)
                x.put((0x08 or (if (alpha) 0x10 else 0)).toByte()).put(0).put(0).put(0)
                put24(x, width - 1); put24(x, height - 1)
                chunks.write(x.array())
            }
            chunks.write(body.toByteArray())
            val exifChunk = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).put("EXIF".toByteArray()).putInt(tiff.size).array()
            chunks.write(exifChunk); chunks.write(tiff)
            if (tiff.size % 2 == 1) chunks.write(0)
            val all = chunks.toByteArray()
            val head = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(all.size + 4).put("WEBP".toByteArray()).array()
            return head + all
        }

        private fun put24(b: ByteBuffer, v: Int) {
            b.put(v.toByte()).put((v shr 8).toByte()).put((v shr 16).toByte())
        }
    }
}

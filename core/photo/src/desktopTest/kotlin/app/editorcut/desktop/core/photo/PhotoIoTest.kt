package app.editorcut.desktop.core.photo

import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.zip.CRC32
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoIoTest {
    private val red = 0xFFFF0000.toInt()
    private val blue = 0xFF0000FF.toInt()

    /** 40 x 30: left half red, right half blue. */
    private fun halves() = TestImages.image(40, 30) { x, _ -> if (x < 20) red else blue }

    @Test
    fun everyWritableFormatRoundTrips() {
        for (f in PhotoFormat.writable) {
            val bytes = PhotoIo.encode(halves(), SaveOptions(format = f, quality = 95))
            assertEquals(f, PhotoFormat.sniff(bytes), "${f.label} file is recognised")
            val back = PhotoIo.decode(bytes)
            assertEquals(40, back.width, f.label); assertEquals(30, back.height, f.label)
            val px = TestImages.pixels(back.image)
            val tol = if (f.quality || f == PhotoFormat.Gif) 40 else 0
            assertTrue(TestImages.close(px[15][5], red, tol), "${f.label} left is red: ${px[15][5].toUInt().toString(16)}")
            assertTrue(TestImages.close(px[15][35], blue, tol), "${f.label} right is blue")
            assertNull(back.exif, "${f.label}: no camera details unless asked")
        }
    }

    @Test
    fun transparencyIsKeptOrFlattenedOntoWhite() {
        val img = TestImages.image(10, 10) { x, _ -> if (x < 5) 0x00000000 else red }
        for (f in listOf(PhotoFormat.Png, PhotoFormat.Webp, PhotoFormat.Tiff)) {
            val back = PhotoIo.decode(PhotoIo.encode(img, SaveOptions(format = f, quality = 100)))
            assertEquals(0, TestImages.pixels(back.image)[5][1] ushr 24, "${f.label} keeps transparency")
        }
        for (f in listOf(PhotoFormat.Jpeg, PhotoFormat.Bmp)) {
            val px = TestImages.pixels(PhotoIo.decode(PhotoIo.encode(img, SaveOptions(format = f, quality = 100))).image)
            assertTrue(TestImages.close(px[5][1], -1, 8), "${f.label} transparent area becomes white")
        }
    }

    @Test
    fun cameraRotationIsAppliedWhenOpening() {
        val jpeg = PhotoIo.encode(halves(), SaveOptions(Jpeg))
        val rotated = ExifData.embed(jpeg, PhotoFormat.Jpeg, TestImages.exifBlock(orientation = 6), 40, 30, false)
        val photo = PhotoIo.decode(rotated)
        assertEquals(30, photo.width); assertEquals(40, photo.height)
        val px = TestImages.pixels(photo.image)
        // Orientation 6 = turn right: the left (red) half ends up on top.
        assertTrue(TestImages.close(px[5][15], red, 40)); assertTrue(TestImages.close(px[35][15], blue, 40))
        assertEquals(6, photo.exif!!.orientation)
    }

    private val Jpeg = PhotoFormat.Jpeg

    @Test
    fun cameraDetailsAreKeptOnlyWhenAskedAndNeverTheThumbnailOrMakerNote() {
        val source = ExifData.embed(PhotoIo.encode(halves(), SaveOptions(Jpeg)), Jpeg, TestImages.exifBlock(), 40, 30, false)
        val photo = PhotoIo.decode(source)
        assertTrue(photo.exif!!.hasLocation)
        for (f in listOf(PhotoFormat.Jpeg, PhotoFormat.Png, PhotoFormat.Webp)) {
            val none = PhotoIo.encode(photo.image, SaveOptions(f), photo.exif)
            assertNull(PhotoIo.decode(none).exif, "${f.label}: removed by default")

            val kept = PhotoIo.encode(photo.image, SaveOptions(f, keepCameraDetails = true), photo.exif)
            val back = PhotoIo.decode(kept) // the file must still open
            assertEquals("Canon", back.exif?.make, f.label)
            assertFalse(back.exif!!.hasLocation, "${f.label}: location removed")
            assertEquals(1, back.exif.orientation, "${f.label}: saved upright, no rotation tag")
            val text = String(kept, Charsets.ISO_8859_1)
            assertFalse("SECRETMN" in text, "${f.label}: maker note removed")
            assertFalse("THUMBNAI" in text, "${f.label}: old thumbnail removed")
            assertEquals(30, back.width, "${f.label}: not rotated again")

            val withGps = PhotoIo.encode(photo.image, SaveOptions(f, keepCameraDetails = true, keepLocation = true), photo.exif)
            assertTrue(PhotoIo.decode(withGps).exif!!.hasLocation, "${f.label}: location kept when asked")
        }
        // Formats without camera details simply don't write them.
        assertNull(PhotoIo.decode(PhotoIo.encode(photo.image, SaveOptions(PhotoFormat.Bmp, keepCameraDetails = true), photo.exif)).exif)
    }

    @Test
    fun damagedCameraDetailsNeverCrash() {
        val good = TestImages.exifBlock()
        val rnd = Random(1)
        repeat(3000) {
            val b = good.copyOf(rnd.nextInt(0, good.size + 1))
            repeat(rnd.nextInt(1, 8)) { if (b.isNotEmpty()) b[rnd.nextInt(b.size)] = rnd.nextInt(256).toByte() }
            val e = ExifData.parse(b)
            e?.orientation; e?.make; e?.hasLocation
            e?.sanitized(true)?.let { ExifData.parse(it) }
        }
        assertNull(ExifData.parse(ByteArray(3)))
    }

    private fun pngHeader(w: Int, h: Int): ByteArray {
        val ihdr = ByteBuffer.allocate(13).putInt(w).putInt(h).put(8).put(6).put(0).put(0).put(0).array()
        val type = "IHDR".toByteArray()
        val crc = CRC32().apply { update(type); update(ihdr) }.value.toInt()
        // A tiny IDAT so the header is complete; the pixels themselves are never reached.
        val z = java.io.ByteArrayOutputStream().also { java.util.zip.DeflaterOutputStream(it).use { d -> d.write(ByteArray(64)) } }.toByteArray()
        val idat = ByteBuffer.allocate(12 + z.size).putInt(z.size).put("IDAT".toByteArray()).put(z)
            .putInt(CRC32().apply { update("IDAT".toByteArray()); update(z) }.value.toInt()).array()
        val iend = idat + byteArrayOf(0, 0, 0, 0) + "IEND".toByteArray() + ByteBuffer.allocate(4).putInt(CRC32().apply { update("IEND".toByteArray()) }.value.toInt()).array()
        return byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10) +
            ByteBuffer.allocate(25).putInt(13).put(type).put(ihdr).putInt(crc).array() + iend
    }

    @Test
    fun hugeOrBrokenFilesAreRefusedWithAClearMessage() {
        assertFailsWith<PhotoException> { PhotoIo.decode(pngHeader(60_000, 60_000)) }
        val bomb = assertFailsWith<PhotoException> { PhotoIo.decode(pngHeader(20_000, 10_000)) }
        assertTrue("too large" in bomb.message!!, bomb.message)
        assertFailsWith<PhotoException> { PhotoIo.decode("hello, not a photo".toByteArray()) }
        val jpeg = PhotoIo.encode(halves(), SaveOptions(Jpeg))
        assertFailsWith<PhotoException> { PhotoIo.decode(jpeg.copyOf(jpeg.size / 3)) }
        val rnd = Random(3)
        repeat(200) {
            val b = jpeg.copyOf()
            repeat(10) { b[rnd.nextInt(2, b.size)] = rnd.nextInt(256).toByte() }
            try { PhotoIo.decode(b) } catch (_: PhotoException) { }
        }
    }

    @Test
    fun fileNameIsNotTrusted() {
        val dir = Files.createTempDirectory("ec-photo").toFile()
        try {
            val f = dir.resolve("really-a-png.jpg")
            f.writeBytes(PhotoIo.encode(halves(), SaveOptions(PhotoFormat.Png)))
            assertEquals(PhotoFormat.Png, PhotoIo.read(f).format)
            val empty = dir.resolve("empty.png").apply { writeBytes(ByteArray(0)) }
            assertFailsWith<PhotoException> { PhotoIo.read(empty) }
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun savingIsAtomicAndCanRefuseToOverwrite() {
        val dir = Files.createTempDirectory("ec-photo").toFile()
        try {
            val t = dir.resolve("out.png")
            assertTrue(PhotoIo.writeAtomically(t, byteArrayOf(1, 2, 3)))
            assertFalse(PhotoIo.writeAtomically(t, byteArrayOf(9), overwrite = false))
            assertEquals(listOf<Byte>(1, 2, 3), t.readBytes().toList())
            assertTrue(PhotoIo.writeAtomically(t, byteArrayOf(4)))
            assertEquals(listOf<Byte>(4), t.readBytes().toList())
            assertEquals(listOf("out.png"), dir.list()!!.toList(), "no temporary files left")
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun craftedTiffGivesAMessageNotACrash() {
        val bogus = "II*\u0000".toByteArray() + byteArrayOf(0x7F, 0x7F, 0x7F, 0x7F) + ByteArray(40)
        assertFailsWith<PhotoException> { PhotoIo.decode(bogus) }
        val rnd = Random(5)
        val tiff = PhotoIo.encode(halves(), SaveOptions(PhotoFormat.Tiff))
        repeat(200) {
            val b = tiff.copyOf()
            repeat(6) { b[rnd.nextInt(4, b.size)] = rnd.nextInt(256).toByte() }
            try { PhotoIo.decode(b) } catch (_: PhotoException) { }
        }
    }

    @Test
    fun repeatedOrHugeCameraTagsStayBounded() {
        // 300 "Make" entries all pointing at the same 60 KB value.
        val n = 300
        val valueAt = 8 + 2 + n * 12 + 4
        val b = java.nio.ByteBuffer.allocate(valueAt + 60_000).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("II".toByteArray()).putShort(42).putInt(8).putShort(n.toShort())
        repeat(n) { b.putShort(0x010F).putShort(2).putInt(60_000).putInt(valueAt) }
        b.putInt(0)
        val e = ExifData.parse(b.array())!!
        assertNull(e.sanitized(true), "a 60 KB make is dropped, nothing left to write")
        // Saving still works (without camera details) instead of failing.
        val bytes = PhotoIo.encode(halves(), SaveOptions(PhotoFormat.Jpeg, keepCameraDetails = true), e)
        assertNull(PhotoIo.decode(bytes).exif)
    }

    @Test
    fun noOverwriteNeverReplacesEvenWhenRacing() {
        val dir = Files.createTempDirectory("ec-photo").toFile()
        try {
            val t = dir.resolve("x.jpg").apply { writeText("first") }
            assertFalse(PhotoIo.writeAtomically(t, byteArrayOf(1), overwrite = false))
            assertEquals("first", t.readText())
            assertEquals(listOf("x.jpg"), dir.list()!!.toList())
        } finally { dir.deleteRecursively() }
    }

    @Test
    fun sniffing() {
        assertEquals(PhotoFormat.Tiff, PhotoFormat.sniff("II*\u0000".toByteArray()))
        assertEquals(PhotoFormat.Gif, PhotoFormat.sniff("GIF89a".toByteArray()))
        assertNull(PhotoFormat.sniff(ByteArray(0)))
        assertNotNull(PhotoFormat.fromExtension("A.JPEG"))
    }
}

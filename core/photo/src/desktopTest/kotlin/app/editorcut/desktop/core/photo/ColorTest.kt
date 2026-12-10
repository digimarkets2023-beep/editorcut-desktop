package app.editorcut.desktop.core.photo

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ColorTest {
    private fun r(c: Int) = (c shr 16) and 0xFF
    private fun g(c: Int) = (c shr 8) and 0xFF
    private fun b(c: Int) = c and 0xFF
    private fun solid(c: Int, w: Int = 8, h: Int = 8) = TestImages.image(w, h) { _, _ -> c }
    private fun after(c: Int, e: PhotoEdits) = TestImages.pixels(PhotoRenderer.render(solid(c), e))[4][4]

    @Test
    fun curveTables() {
        val line = Curves.table(Curves.LINE)
        for (i in 0..255) assertEquals(i / 255f, line[i], 1e-6f)
        val pts = listOf(CurvePoint(0f, 0f), CurvePoint(0.25f, 0.1f), CurvePoint(0.5f, 0.6f), CurvePoint(1f, 1f))
        val t = Curves.table(pts)
        for (i in 1..255) assertTrue(t[i] >= t[i - 1] - 1e-6f, "monotone at $i") // no overshoot
        assertEquals(0.6f, t[(0.5f * 255).toInt() + 0], 0.01f)
        val flatTop = Curves.table(listOf(CurvePoint(0.2f, 0.3f), CurvePoint(0.8f, 0.7f)))
        assertEquals(0.3f, flatTop[0]); assertEquals(0.7f, flatTop[255])
        assertTrue(Curves().isIdentity)
    }

    @Test
    fun noColourEditMeansThePictureIsUntouched() {
        val img = solid(0xFF123456.toInt())
        assertSame(img, PhotoRenderer.render(img, PhotoEdits()))
        assertSame(img, PhotoRenderer.render(img, PhotoEdits(look = "vivid", lookStrength = 0f)))
    }

    @Test
    fun slidersDoWhatTheySay() {
        val mid = 0xFF808080.toInt()
        val colour = 0xFFCC4422.toInt()
        // Black and white: saturation -100 gives grey.
        val grey = after(colour, PhotoEdits(adjust = Adjustments(saturation = -1f)))
        assertTrue(abs(r(grey) - g(grey)) <= 2 && abs(g(grey) - b(grey)) <= 2, grey.toUInt().toString(16))
        // Exposure: brighter / darker.
        assertTrue(r(after(mid, PhotoEdits(adjust = Adjustments(exposure = 0.5f)))) > 0xA8)
        assertTrue(r(after(mid, PhotoEdits(adjust = Adjustments(exposure = -0.5f)))) < 0x60)
        // +1 stop on linear mid grey (0.2158 -> 0.4317) is about 175 in display values.
        assertEquals(175f, r(after(mid, PhotoEdits(adjust = Adjustments(exposure = 0.5f)))).toFloat(), 3f)
        // Warm adds red and removes blue.
        val warm = after(mid, PhotoEdits(adjust = Adjustments(temperature = 0.6f)))
        assertTrue(r(warm) > 0x80 && b(warm) < 0x80)
        // Contrast pushes away from mid-grey.
        assertTrue(r(after(0xFFB0B0B0.toInt(), PhotoEdits(adjust = Adjustments(contrast = 0.5f)))) > 0xB8)
        // A curve that swaps black and white inverts.
        val inv = Curves(rgb = listOf(CurvePoint(0f, 1f), CurvePoint(1f, 0f)))
        val out = after(0xFF204080.toInt(), PhotoEdits(curves = inv))
        assertTrue(abs(r(out) - 0xDF) <= 2 && abs(g(out) - 0xBF) <= 2 && abs(b(out) - 0x7F) <= 2, out.toUInt().toString(16))
    }

    @Test
    fun vignetteDarkensCornersOnly() {
        val px = TestImages.pixels(PhotoRenderer.render(solid(0xFFC0C0C0.toInt(), 101, 101), PhotoEdits(adjust = Adjustments(vignette = 1f))))
        assertTrue(abs(r(px[50][50]) - 0xC0) <= 2, "centre unchanged")
        assertTrue(r(px[0][0]) < 0x40, "corner dark")
    }

    @Test
    fun transparencyIsKept() {
        val img = TestImages.image(4, 4) { x, _ -> if (x < 2) 0 else 0x80FF0000.toInt() }
        val px = TestImages.pixels(PhotoRenderer.render(img, PhotoEdits(look = "noir")))
        assertEquals(0, px[1][0] ushr 24)
        assertTrue(abs((px[1][3] ushr 24) - 0x80) <= 1)
    }

    @Test
    fun everyLookWorksAndStrengthFades() {
        val img = TestImages.image(16, 16) { x, y -> (0xFF shl 24) or (x * 16 shl 16) or (y * 16 shl 8) or 0x60 }
        val base = TestImages.pixels(img).flatMap { it.toList() }
        assertEquals(30, Looks.all.size)
        assertEquals(Looks.all.size, Looks.all.map { it.id }.toSet().size, "unique ids")
        for (look in Looks.all) {
            val full = TestImages.pixels(PhotoRenderer.render(img, PhotoEdits(look = look.id))).flatMap { it.toList() }
            assertNotEquals(base, full, look.id)
            val half = TestImages.pixels(PhotoRenderer.render(img, PhotoEdits(look = look.id, lookStrength = 0.5f))).flatMap { it.toList() }
            // Half strength lies between the original and the full look (allowing rounding).
            val i = 200
            for (s in listOf(16, 8, 0)) {
                val o = (base[i] shr s) and 0xFF
                val f = (full[i] shr s) and 0xFF
                val h = (half[i] shr s) and 0xFF
                assertTrue(h in minOf(o, f) - 4..maxOf(o, f) + 4, "${look.id}: $o $h $f")
            }
        }
        val mono = TestImages.pixels(PhotoRenderer.render(img, PhotoEdits(look = "mono")))[5][9]
        assertTrue(abs(r(mono) - g(mono)) <= 1 && abs(g(mono) - b(mono)) <= 1)
    }

    @Test
    fun geometryAndColourCombine() {
        val img = solid(0xFF808080.toInt(), 40, 20)
        val out = PhotoRenderer.render(img, PhotoEdits(adjust = Adjustments(exposure = 0.5f)).rotateRight())
        assertEquals(20, out.width)
        assertTrue(r(TestImages.pixels(out)[10][10]) > 0xA8)
        // Colour also applies when saving.
        val saved = PhotoIo.decode(PhotoIo.encode(out, SaveOptions(PhotoFormat.Png)))
        assertTrue(r(TestImages.pixels(saved.image)[10][10]) > 0xA8)
    }

    @Test
    fun histogram() {
        val h = ColorPipeline.histogram(intArrayOf(0xFF000000.toInt(), -1, -1))
        assertEquals(1, h[0]); assertEquals(2, h[255])
    }
}

class ColorSafetyTest {
    @Test
    fun oddValuesAreHarmless() {
        val img = TestImages.image(8, 8) { _, _ -> 0xFF808080.toInt() }
        val bad = PhotoEdits(
            adjust = Adjustments(exposure = Float.NaN, contrast = Float.POSITIVE_INFINITY),
            curves = Curves(rgb = listOf(CurvePoint(Float.NaN, 0.5f), CurvePoint(0f, 0f), CurvePoint(1f, 1f))),
            look = "vivid", lookStrength = Float.NaN
        )
        PhotoRenderer.render(img, bad).close()
        // Unknown look: nothing to do.
        assertTrue(PhotoEdits(look = "no-such-look").isColorIdentity)
        assertTrue(PhotoEdits(look = "vivid", lookStrength = Float.NaN).isColorIdentity)
    }
}

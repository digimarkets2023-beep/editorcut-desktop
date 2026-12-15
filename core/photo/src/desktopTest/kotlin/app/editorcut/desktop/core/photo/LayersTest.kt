package app.editorcut.desktop.core.photo

import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LayersTest {
    private fun r(c: Int) = (c shr 16) and 0xFF
    private fun g(c: Int) = (c shr 8) and 0xFF
    private fun b(c: Int) = c and 0xFF
    private val grey = 0xFF808080.toInt()
    private fun base(w: Int = 200, h: Int = 100) = TestImages.image(w, h) { _, _ -> grey }
    private fun red(w: Int = 40, h: Int = 20) = LayerImage("red", TestImages.image(w, h) { _, _ -> 0xFFFF0000.toInt() })

    @Test
    fun picturesArePlacedSizedAndFaded() {
        // Shorter side 100 -> long side of the layer at scale 1 is 40 px (40 x 20 here), centred at (50, 50).
        val layer = ImageLayer(1, red(), x = 0.25f, y = 0.5f)
        val px = TestImages.pixels(Layers.drawOn(base(), listOf(layer)))
        assertEquals(0xFFFF0000.toInt(), px[50][50])
        assertEquals(0xFFFF0000.toInt(), px[42][33])
        assertEquals(grey, px[50][75])
        assertEquals(grey, px[35][50])
        val half = TestImages.pixels(Layers.drawOn(base(), listOf(layer.with(opacity = 0.5f))))[50][50]
        assertTrue(abs(r(half) - 0xC0) <= 2 && abs(g(half) - 0x40) <= 2, half.toUInt().toString(16))
        // Turned a quarter: now 20 wide, 40 tall.
        val turned = TestImages.pixels(Layers.drawOn(base(), listOf(layer.with(rotation = 90f))))
        assertEquals(0xFFFF0000.toInt(), turned[33][50])
        assertEquals(grey, turned[50][35])
    }

    @Test
    fun hiddenOrEmptyLayersLeaveThePictureAlone() {
        val img = base()
        assertSame(img, Layers.drawOn(img, emptyList()))
        assertSame(img, Layers.drawOn(img, listOf(ImageLayer(1, red(), visible = false))))
        assertSame(img, PhotoRenderer.render(img, PhotoEdits(layers = listOf(ImageLayer(1, red(), opacity = 0f)))))
        assertFalse(PhotoEdits(layers = listOf(ImageLayer(1, red(), visible = false))).isIdentity, "a hidden layer is still an edit")
    }

    @Test
    fun textIsDrawnWithOutlineAndShadow() {
        val text = TextLayer(1, text = "HELLO", color = 0xFFFFFFFF.toInt(), outline = true, outlineColor = 0xFF0000FF.toInt(), scale = 3f)
        val (w, h) = Layers.size(text, 200f, 100f)
        assertTrue(w > 50f && h > 15f, "size $w x $h")
        val px = TestImages.pixels(Layers.drawOn(base(), listOf(text))).flatMap { it.toList() }
        assertTrue(px.any { r(it) > 0xF0 && g(it) > 0xF0 && b(it) > 0xF0 }, "white letters")
        assertTrue(px.any { b(it) > 0xC0 && r(it) < 0x40 }, "blue outline")
        // Two lines are taller than one.
        val two = Layers.size(text.copy(text = "HELLO\nWORLD"), 200f, 100f)
        assertTrue(two.second > h * 1.6f)
        // Empty text and unknown fonts still work.
        Layers.drawOn(base(), listOf(text.copy(text = "", font = "No Such Font"))).close()
    }

    @Test
    fun layersAreNotChangedByColourEdits() {
        val edits = PhotoEdits(look = "mono", layers = listOf(ImageLayer(1, red(), x = 0.25f)))
        val px = TestImages.pixels(PhotoRenderer.render(base(), edits))
        assertEquals(0xFFFF0000.toInt(), px[50][50], "layer keeps its colour")
        assertTrue(abs(r(px[50][150]) - g(px[50][150])) <= 1, "photo is black and white")
        // And they follow crops (position is a fraction of the finished picture).
        val cropped = PhotoRenderer.render(base(), edits.copy(crop = CropRect(0.5f, 0f, 1f, 1f)))
        assertEquals(100, cropped.width)
        assertEquals(0xFFFF0000.toInt(), TestImages.pixels(cropped)[50][25])
        assertTrue(PhotoRenderer.render(base(), edits, ignoreLayers = true).let { TestImages.pixels(it)[50][50] } != 0xFFFF0000.toInt())
    }

    @Test
    fun handlesHitScaleAndRotate() {
        val a = ImageLayer(1, red(), x = 0.25f)
        val b = ImageLayer(2, red(), x = 0.3f)
        val list = listOf(a, b)
        assertEquals(1, Layers.hit(list, 60f, 50f, 200f, 100f), "top-most wins")
        assertEquals(0, Layers.hit(list, 32f, 50f, 200f, 100f))
        assertEquals(-1, Layers.hit(list, 150f, 50f, 200f, 100f))
        assertEquals(-1, Layers.hit(list.map { it.with(visible = false) }, 60f, 50f, 200f, 100f))
        // Rotated: a point above the centre is inside only when turned.
        assertEquals(-1, Layers.hit(listOf(a), 50f, 32f, 200f, 100f))
        assertEquals(0, Layers.hit(listOf(a.with(rotation = 90f)), 50f, 32f, 200f, 100f))
        val corners = Layers.corners(a.with(rotation = 90f), 200f, 100f)
        assertEquals(60f, corners[0].first, 0.01f); assertEquals(30f, corners[0].second, 0.01f)
        // Dragging a corner twice as far from the centre doubles the size.
        assertEquals(2f, Layers.scaleFor(a, 1f, 70f, 60f, 90f, 70f, 200f, 100f), 0.001f)
        assertEquals(Layers.MAX_SCALE, Layers.scaleFor(a, 1f, 51f, 50f, 5000f, 50f, 200f, 100f))
        // Handle straight above = 0 degrees, to the right = 90, small misses snap.
        assertEquals(0f, Layers.rotationFor(a, 50f, 0f, 200f, 100f), 0.01f)
        assertEquals(90f, Layers.rotationFor(a, 100f, 51f, 200f, 100f), 0.01f)
        assertEquals(45f, Layers.rotationFor(a, 100f, 0f, 200f, 100f), 0.01f)
    }

    @Test
    fun oddValuesAreMadeSafe() {
        val t = TextLayer(1, text = "x".repeat(5000)).with(x = Float.NaN, scale = Float.POSITIVE_INFINITY, rotation = 725f, opacity = -3f) as TextLayer
        assertEquals(0.5f, t.x); assertEquals(1f, t.scale); assertEquals(5f, t.rotation, 0.001f); assertEquals(0f, t.opacity)
        assertEquals(Layers.MAX_TEXT, t.text.length)
        val big = TestImages.image(5000, 100) { _, _ -> grey }
        val prepared = Layers.prepareImage("big", big)
        assertEquals(Layers.MAX_IMAGE_SIDE, prepared.image.width)
    }

    @Test
    fun bundledFonts() {
        assertFalse(LayerFonts.register("Broken", ByteArray(100) { it.toByte() }))
        val inter = File("../designsystem/src/commonMain/composeResources/font/inter_variable.ttf")
        if (inter.isFile) {
            assertTrue(LayerFonts.register("Inter", inter.readBytes()))
            assertEquals("Inter", LayerFonts.families().first())
            val bold = Layers.size(TextLayer(1, text = "Wide", bold = true), 400f, 400f).first
            val regular = Layers.size(TextLayer(1, text = "Wide", bold = false), 400f, 400f).first
            assertTrue(bold > regular, "bold is wider: $bold vs $regular")
        }
    }

    @Test
    fun hiddenLayerAfterAColourEditStillSaves() {
        val out = PhotoRenderer.render(base(), PhotoEdits(adjust = Adjustments(exposure = 0.5f), layers = listOf(TextLayer(1, visible = false))))
        assertTrue(r(TestImages.pixels(out)[10][10]) > 0xA8)
        assertEquals(Layers.MAX_TEXT - 1, Layers.safeText("a".repeat(Layers.MAX_TEXT - 1) + "\uD83D\uDE00x").length)
    }
}

package app.editorcut.desktop.core.photo

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EditsTest {

    // Reference: the same actions done directly on a pixel grid.
    private fun rotR(g: Array<IntArray>) = Array(g[0].size) { y -> IntArray(g.size) { x -> g[g.size - 1 - x][y] } }
    private fun rotL(g: Array<IntArray>) = Array(g[0].size) { y -> IntArray(g.size) { x -> g[x][g[0].size - 1 - y] } }
    private fun flipH(g: Array<IntArray>) = Array(g.size) { y -> IntArray(g[0].size) { x -> g[y][g[0].size - 1 - x] } }
    private fun flipV(g: Array<IntArray>) = Array(g.size) { y -> g[g.size - 1 - y].copyOf() }

    private val colours = intArrayOf(
        0xFFFF0000.toInt(), 0xFF00FF00.toInt(), 0xFF0000FF.toInt(), 0xFFFFFF00.toInt(),
        0xFF00FFFF.toInt(), 0xFFFF00FF.toInt(), 0xFF000000.toInt(), 0xFFFFFFFF.toInt(),
        0xFF808080.toInt(), 0xFF800000.toInt(), 0xFF008000.toInt(), 0xFF000080.toInt()
    )

    @Test
    fun rotateAndFlipInAnyOrderMatchWhatTheUserSees() {
        val w = 4
        val h = 3
        val src = TestImages.image(w, h) { x, y -> colours[y * w + x] }
        val rnd = Random(7)
        repeat(60) {
            var edits = PhotoEdits()
            var grid = TestImages.pixels(src)
            repeat(rnd.nextInt(1, 7)) {
                when (rnd.nextInt(4)) {
                    0 -> { edits = edits.rotateRight(); grid = rotR(grid) }
                    1 -> { edits = edits.rotateLeft(); grid = rotL(grid) }
                    2 -> { edits = edits.flipHorizontally(); grid = flipH(grid) }
                    else -> { edits = edits.flipVertically(); grid = flipV(grid) }
                }
            }
            val out = TestImages.pixels(PhotoRenderer.render(src, edits))
            assertEquals(grid.map { it.toList() }, out.map { it.toList() }, "edits $edits")
        }
    }

    @Test
    fun cropFollowsTheTurnsAndFlips() {
        val w = 4
        val h = 3
        val src = TestImages.image(w, h) { x, y -> colours[y * w + x] }
        // Keep the left half (columns 0-1), then turn right and flip.
        val edits = PhotoEdits(crop = CropRect(0f, 0f, 0.5f, 1f)).rotateRight().flipHorizontally()
        val half = TestImages.pixels(src).map { it.copyOfRange(0, 2) }.toTypedArray()
        val expected = flipH(rotR(half))
        val out = TestImages.pixels(PhotoRenderer.render(src, edits))
        assertEquals(expected.map { it.toList() }, out.map { it.toList() })
    }

    @Test
    fun sizes() {
        val e = PhotoEdits(quarterTurns = 1, crop = CropRect(0f, 0f, 0.5f, 1f))
        assertEquals(PhotoGeometry.Size(2000, 3000), PhotoGeometry.frameSize(3000, 2000, PhotoEdits(quarterTurns = 1)))
        assertEquals(PhotoGeometry.Size(1000, 3000), PhotoGeometry.croppedSize(3000, 2000, e))
        assertEquals(PhotoGeometry.Size(500, 1500), PhotoGeometry.outputSize(3000, 2000, e.copy(resize = Resize.Percent(50))))
        assertEquals(PhotoGeometry.Size(400, 1200), PhotoGeometry.outputSize(3000, 2000, e.copy(resize = Resize.Width(400))))
        assertEquals(PhotoGeometry.Size(200, 600), PhotoGeometry.outputSize(3000, 2000, e.copy(resize = Resize.Height(600))))
        assertEquals(PhotoGeometry.Size(10, 20), PhotoGeometry.outputSize(3000, 2000, e.copy(resize = Resize.Exact(10, 20))))
        assertEquals(PhotoGeometry.Size(1920, 1280), PhotoGeometry.outputSize(3000, 2000, PhotoEdits(resize = Resize.LongSide(1920))))
        assertEquals(PhotoGeometry.Size(300, 200), PhotoGeometry.outputSize(300, 200, PhotoEdits(resize = Resize.LongSide(1920))), "never enlarges")
        // Limits: huge resize requests are capped.
        val big = PhotoGeometry.outputSize(4000, 3000, PhotoEdits(resize = Resize.Percent(1000)))
        assertTrue(big.pixels <= PhotoGeometry.MAX_PIXELS && big.width <= PhotoGeometry.MAX_SIDE)
        // Turning swaps a fixed width into a fixed height.
        assertEquals(Resize.Height(400), PhotoEdits(resize = Resize.Width(400)).rotateRight().resize)
    }

    @Test
    fun straightenZoomCoversTheCorners() {
        assertEquals(1f, PhotoGeometry.straightenScale(400, 300, 0f))
        val s = PhotoGeometry.straightenScale(400, 300, 10f)
        val r = Math.toRadians(10.0)
        // Corner (200,150) of the frame must land inside the rotated, scaled picture.
        val x = (200 * Math.cos(r) + 150 * Math.sin(r)) / s
        val y = (-200 * Math.sin(r) + 150 * Math.cos(r)) / s
        assertTrue(kotlin.math.abs(x) <= 200.001 && kotlin.math.abs(y) <= 150.001)
        // Straightened render keeps the size and has no transparent corners.
        val img = TestImages.image(40, 30) { _, _ -> 0xFF336699.toInt() }
        val out = PhotoRenderer.render(img, PhotoEdits(straighten = 12f))
        assertEquals(40, out.width)
        val px = TestImages.pixels(out)
        assertTrue(listOf(px[0][0], px[0][39], px[29][0], px[29][39]).all { (it ushr 24) == 0xFF })
    }

    @Test
    fun cropForRatio() {
        val c = PhotoGeometry.cropForRatio(PhotoGeometry.Size(400, 300), 1f)
        assertEquals(0.75f, c.width, 0.001f)
        assertEquals(1f, c.height, 0.001f)
        val wide = PhotoGeometry.cropForRatio(PhotoGeometry.Size(400, 300), 16f / 9f)
        assertEquals(16f / 9f, (wide.width * 400) / (wide.height * 300), 0.01f)
        assertTrue(CropRect(-1f, 0.5f, 0.2f, 0.5f).normalized().let { it.left >= 0f && it.height > 0f })
    }

    @Test
    fun previewIsLimited() {
        val img = TestImages.image(400, 200) { _, _ -> -1 }
        val p = PhotoRenderer.render(img, PhotoEdits(), maxSide = 100)
        assertEquals(100, p.width); assertEquals(50, p.height)
        val full = PhotoRenderer.render(img, PhotoEdits(crop = CropRect(0f, 0f, 0.5f, 0.5f)), ignoreCrop = true)
        assertEquals(400, full.width)
    }

    @Test
    fun history() {
        val h = History(0, limit = 3)
        assertFalse(h.canUndo)
        assertFalse(h.push(0), "same value is not a step")
        h.push(1); h.push(2); h.push(3); h.push(4)
        assertEquals(3, h.undo()); assertEquals(2, h.undo()); assertEquals(1, h.undo())
        assertNull(h.undo(), "only 3 steps kept")
        assertEquals(2, h.redo())
        h.push(9)
        assertFalse(h.canRedo, "a new step clears redo")
        h.reset(5)
        assertFalse(h.canUndo); assertEquals(5, h.current)
    }
}

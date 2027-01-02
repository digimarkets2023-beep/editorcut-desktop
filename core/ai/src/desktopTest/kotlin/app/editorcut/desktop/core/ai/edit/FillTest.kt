package app.editorcut.desktop.core.ai.edit

import kotlin.test.Test
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FillTest {
    private fun disc(w: Int, h: Int, cx: Int, cy: Int, r: Int) =
        Selection(w, h).apply { paint(cx.toFloat(), cy.toFloat(), cx.toFloat(), cy.toFloat(), r.toFloat(), add = true) }

    private fun naiveOn(s: Selection, x: Int, y: Int, w: Int, h: Int): Boolean =
        s.sample((x + 0.5f) * s.width / w - 0.5f, (y + 0.5f) * s.height / h - 0.5f) >= 0.5f

    /** The promise of the tool: every pixel outside the selection is bit-identical after a full erase. */
    @Test
    fun `pixels outside the selection never change`() {
        val pw = 1301; val ph = 947
        val random = Random(7)
        val photo = IntArray(pw * ph) { random.nextInt() }
        val selection = disc(650, 473, 200, 180, 40).plus(disc(650, 473, 600, 440, 25)).grown(4f)
        val out = photo.copyOf()
        for (attempt in 0..3) for (area in Fill.plan(selection, pw, ph, attempt)) {
            val c = area.crop
            fun read(src: IntArray) = IntArray(c.width * c.height) { src[(c.top + it / c.width) * pw + c.left + it % c.width] }
            val weights = Fill.weights(selection, c, pw, ph, feather = 6f)
            val before = read(out)
            val fill = Fill.enlarge(IntArray(64) { 0xFF00FF00.toInt() }, 8, c, c)
            Fill.addGrain(fill, weights, around = 5f, inside = 0f, java.util.Random(1))
            Fill.blend(before, fill, weights).forEachIndexed { i, p -> out[(c.top + i / c.width) * pw + c.left + i % c.width] = p }
        }
        var changed = 0
        for (y in 0 until ph) for (x in 0 until pw) {
            val i = y * pw + x
            if (naiveOn(selection, x, y, pw, ph)) { if (out[i] != photo[i]) changed++ }
            else assertEquals(photo[i], out[i], "pixel $x,$y outside the selection changed")
        }
        assertTrue(changed > 10_000, "the selection itself is filled")
    }

    @Test
    fun `middle of the selection is fully replaced`() {
        val s = disc(200, 200, 100, 100, 40)
        val w = Fill.weights(s, Box(0, 0, 200, 200), 200, 200, feather = 8f)
        assertEquals(1f, w[100 * 200 + 100])
        assertEquals(0f, w[0])
        assertTrue(w[100 * 200 + 61] in 0.001f..0.5f)
    }

    @Test
    fun `every part is covered by a crop inside the photo`() {
        val s = disc(400, 300, 5, 5, 12).plus(disc(400, 300, 390, 290, 20)).plus(disc(400, 300, 200, 150, 60))
        for (attempt in 0..5) {
            val areas = Fill.plan(s, 4000, 3000, attempt)
            areas.forEach { assertTrue(it.crop.left >= 0 && it.crop.top >= 0 && it.crop.right <= 4000 && it.crop.bottom <= 3000) }
            for (y in 0 until 300) for (x in 0 until 400) if (s[x, y]) {
                assertTrue(areas.any { x * 10 >= it.crop.left && x * 10 + 9 < it.crop.right && y * 10 >= it.crop.top && y * 10 + 9 < it.crop.bottom }, "$x,$y attempt $attempt")
            }
        }
        assertFalse(Fill.plan(s, 4000, 3000, 0) == Fill.plan(s, 4000, 3000, 1), "Try again uses other crops")
    }

    @Test
    fun `tiles cover the whole area and overlap`() {
        val area = Box(700, 300, 3500, 2200)
        val tiles = Fill.tiles(area, 4000, 3000, 1024)
        tiles.forEach { assertTrue(it.left >= 0 && it.top >= 0 && it.right <= 4000 && it.bottom <= 3000) }
        for (y in area.top until area.bottom step 50) for (x in area.left until area.right step 50) {
            assertTrue(tiles.any { x >= it.left && x < it.right && y >= it.top && y < it.bottom })
        }
    }

    @Test
    fun `enlarging a flat colour keeps it, and strips fit together`() {
        val flat = Fill.enlarge(IntArray(16) { 0xFF336699.toInt() }, 4, Box(10, 10, 110, 90), Box(20, 20, 60, 70))
        assertTrue(flat.all { it == 0xFF336699.toInt() })
        val r = Random(5); val src = IntArray(64) { r.nextInt() }
        val crop = Box(0, 0, 100, 100)
        val whole = Fill.enlarge(src, 8, crop, crop)
        val strip = Fill.enlarge(src, 8, crop, Box(0, 40, 100, 60))
        assertTrue(strip.indices.all { strip[it] == whole[4000 + it] })
    }

    @Test
    fun `grain is measured`() {
        val r = java.util.Random(2)
        val noisy = IntArray(10_000) { val v = (128 + r.nextGaussian() * 5).toInt().coerceIn(0, 255); (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        assertEquals(5f, Fill.grain(noisy, 100, 100) { true }, 1f)
        assertEquals(0f, Fill.grain(IntArray(10_000) { 7 }, 100, 100) { true })
    }

    @Test
    fun `tiny photos work`() {
        val s = disc(40, 30, 20, 15, 5)
        val a = Fill.plan(s, 40, 30).single()
        assertEquals(Box(0, 0, 40, 30), a.crop)
    }
}

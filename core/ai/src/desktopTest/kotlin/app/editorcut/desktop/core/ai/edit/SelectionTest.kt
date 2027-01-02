package app.editorcut.desktop.core.ai.edit

import kotlin.test.Test
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SelectionTest {
    @Test
    fun `distance is exact`() {
        val r = Random(3)
        val w = 37; val h = 29
        val on = ByteArray(w * h) { if (r.nextInt(40) == 0) 1 else 0 }
        val d = distanceSquared(on, w, h, toOn = true)
        for (y in 0 until h) for (x in 0 until w) {
            val real = on.indices.filter { on[it].toInt() == 1 }.minOf { val dx = it % w - x; val dy = it / w - y; dx * dx + dy * dy }
            assertEquals(real.toFloat(), d[y * w + x], "$x,$y")
        }
    }

    @Test
    fun `grow then shrink`() {
        val s = Selection(100, 100).apply { paint(50f, 50f, 50f, 50f, 20f, add = true) }
        val big = s.grown(5f).bounds()!!
        assertEquals(51, big.width)
        val small = s.grown(-5f)
        assertTrue(small.count() < s.count() && !small.isEmpty)
        assertTrue(small.minus(s).isEmpty)
    }

    @Test
    fun `empty selection`() {
        val s = Selection(20, 20)
        assertTrue(s.isEmpty); assertNull(s.bounds()); assertTrue(s.parts().isEmpty())
        assertTrue(s.grown(3f).isEmpty)
        assertTrue(Selection.withShadow(s, IntArray(400)).isEmpty)
    }

    @Test
    fun `brush adds and removes`() {
        val s = Selection(100, 50)
        s.paint(10f, 25f, 90f, 25f, 5f, add = true)
        assertTrue(s[50, 25] && s[10, 21] && !s[50, 40])
        s.paint(50f, 25f, 50f, 25f, 6f, add = false)
        assertFalse(s[50, 25]); assertTrue(s[20, 25])
        assertEquals(2, s.parts().size)
        assertEquals(1, s.parts(mergeGap = 10).size)
        s.paint(-50f, -50f, 500f, 500f, 3f, add = true) // outside the photo: no crash
    }

    @Test
    fun `holes are filled, openings are not`() {
        val s = Selection(60, 60).apply { paint(30f, 30f, 30f, 30f, 25f, add = true); paint(30f, 30f, 30f, 30f, 2f, add = false) }
        assertFalse(s[30, 30]); assertTrue(s.withoutHoles()[30, 30]); assertFalse(s.withoutHoles()[0, 0])
    }

    @Test
    fun `shadow next to the object is included, other dark things are not`() {
        val w = 200; val h = 200
        val px = IntArray(w * h) { 0xFFC8C8C8.toInt() }
        val person = Selection(w, h)
        for (y in 60 until 160) for (x in 90 until 110) { person.on[y * w + x] = 1; px[y * w + x] = 0xFF3040A0.toInt() }
        for (y in 155 until 165) for (x in 110 until 150) px[y * w + x] = 0xFF505050.toInt() // its shadow
        for (y in 150 until 160) for (x in 20 until 40) px[y * w + x] = 0xFF101010.toInt() // a stone
        val s = Selection.withShadow(person, px)
        assertTrue(s[140, 158]); assertFalse(s[30, 155]); assertFalse(s[140, 120]); assertTrue(s[100, 100])
    }

    @Test
    fun `values are stretched smoothly`() {
        val v = FloatArray(16) { if (it % 4 >= 2) 1f else -1f }
        val s = Selection.fromValues(v, 4, 4f, 4f, 100, 80, threshold = 0f)
        assertEquals(0.5f, s.count() / 8000f, 0.02f)
        assertTrue(sqrt(Selection.overlap(s, s)) == 1f)
    }

    @Test
    fun `a wire is found, a cloud is not`() {
        val w = 400; val h = 300
        val px = IntArray(w * h) { val v = 180 + (it / w) / 10; (0xFF shl 24) or (v shl 16) or (v shl 8) or 230 }
        for (x in 0 until w) { val y = 100 + x / 5; px[y * w + x] = 0xFF202020.toInt(); px[(y + 1) * w + x] = 0xFF303030.toInt() }
        val s = Selection.thinLines(px, w, h, listOf(Box(0, 0, w, h)))
        for (x in 20 until 380 step 20) assertTrue(s[x, 100 + x / 5], "wire at $x")
        assertTrue(s.count() < w * h / 20, "only the wire: ${s.count()}")
    }
}

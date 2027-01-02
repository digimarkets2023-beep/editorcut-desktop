package app.editorcut.desktop.core.ai.edit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TintingTest {
    private val red = 0xD32F2F
    private fun rgb(r: Int, g: Int, b: Int) = (255 shl 24) or (r shl 16) or (g shl 8) or b
    private fun all(n: Int) = Selection(n, 1).apply { on.fill(1) }
    private fun Int.r() = this shr 16 and 255
    private fun Int.g() = this shr 8 and 255
    private fun Int.b() = this and 255

    @Test
    fun `only the paint of a green car changes`() {
        val paint = rgb(20, 110, 95); val dark = rgb(8, 50, 42); val glass = rgb(120, 122, 125); val tyre = rgb(25, 24, 26); val roof = rgb(225, 222, 215)
        val car = IntArray(400) { listOf(paint, paint, dark, glass, tyre, roof, paint, dark)[it % 8] }
        val t = Tinting(red, car, all(400))
        listOf(glass, tyre, roof).forEach { assertEquals(it, t.of(it)) }
        listOf(paint, dark).forEach { p -> t.of(p).let { assertTrue(it.r() > it.g() + 25 && it.r() > it.b() + 25, "${it.r()} ${it.g()} ${it.b()}") } }
        assertTrue(t.of(paint).g() > t.of(dark).g(), "shade is kept")
    }

    @Test
    fun `a grey thing takes the colour everywhere`() {
        val grey = IntArray(400) { rgb(90 + it % 60, 92 + it % 60, 94 + it % 60) }
        val t = Tinting(red, grey, all(400))
        grey.forEach { p -> assertTrue(t.of(p).r() > t.of(p).b() + 30) }
    }

    @Test
    fun `see-through pixels stay see-through`() {
        val t = Tinting(red, IntArray(400) { rgb(20, 110, 95) }, all(400))
        assertEquals(0x40, t.of((0x40 shl 24) or 0x146E5F) ushr 24)
    }
}

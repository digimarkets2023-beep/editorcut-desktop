package app.editorcut.desktop.core.ai.edit

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PickMaskTest {
    private fun rect(l: Int, t: Int, r: Int, b: Int) = Selection(100, 100).apply {
        for (y in t until b) for (x in l until r) on[y * 100 + x] = 1
    }

    @Test
    fun `a tap picks the whole object, not the scene`() {
        // Real values from the photo set: a person (whole = 98 %), and a wall behind a letter.
        assertEquals(3, PickMask.order(floatArrayOf(0.86f, 0.95f, 0.97f, 0.98f), intArrayOf(175, 166, 171, 369), false).first())
        assertEquals(2, PickMask.order(floatArrayOf(0.93f, 0.92f, 0.97f, 0.82f), intArrayOf(582, 382, 581, 2589), false).first())
        assertEquals(0, PickMask.order(floatArrayOf(0.96f, 0.9f, 0.95f, 0.97f), intArrayOf(100, 90, 100, 3000), false).first())
        assertEquals(1, PickMask.order(floatArrayOf(0.5f, 0.9f, 0.6f, 0.8f), intArrayOf(1, 1, 1, 1), true).first())
    }

    @Test
    fun `weak and doubled boxes are dropped`() {
        val b = PickMask.boxes(listOf(
            Box(0, 0, 50, 50) to 0.4f, Box(2, 2, 52, 52) to 0.3f, Box(60, 60, 90, 90) to 0.25f, Box(10, 70, 30, 90) to 0.12f
        ))
        assertEquals(listOf(Box(0, 0, 50, 50), Box(60, 60, 90, 90)), b)
        assertTrue(PickMask.boxes(emptyList()).isEmpty())
        assertTrue(PickMask.boxes(listOf(Box(0, 0, 9, 9) to 0.05f)).isEmpty())
        assertEquals(30, PickMask.boxes(List(200) { Box(it * 10, 0, it * 10 + 9, 9) to 0.3f }).size)
    }

    @Test
    fun `only people are kept, and missed people are added`() {
        val man = rect(10, 10, 30, 60); val dog = rect(40, 40, 60, 60); val farWoman = rect(70, 10, 85, 40)
        val people = PickMask.people(listOf(man, dog), man.plus(farWoman))
        assertEquals(2, people.size)
        assertTrue(people.any { it[20, 30] }); assertTrue(people.any { it[75, 20] }); assertFalse(people.any { it[50, 50] })
    }

    @Test
    fun `thin words`() {
        assertTrue(PickMask.isThin("Power lines")); assertTrue(PickMask.isThin("the wires"))
        assertFalse(PickMask.isThin("airliner")); assertFalse(PickMask.isThin("car"))
    }
}

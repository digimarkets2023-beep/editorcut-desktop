package app.editorcut.desktop.core.photo

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CropDragTest {
    private val box = CropRect(0.2f, 0.2f, 0.6f, 0.6f)

    @Test
    fun hitTest() {
        assertEquals(CropHandle.TopLeft, CropDrag.hit(100f, 100f, 300f, 200f, 104f, 98f, 10f))
        assertEquals(CropHandle.Right, CropDrag.hit(100f, 100f, 300f, 200f, 305f, 150f, 10f))
        assertEquals(CropHandle.Move, CropDrag.hit(100f, 100f, 300f, 200f, 200f, 150f, 10f))
        assertNull(CropDrag.hit(100f, 100f, 300f, 200f, 50f, 50f, 10f))
    }

    @Test
    fun freeDragAndMoveStayInside() {
        val r = CropDrag.drag(box, CropHandle.BottomRight, 0.9f, 0.1f, null)
        assertEquals(1f, r.right); assertEquals(0.7f, r.bottom, 1e-6f); assertEquals(0.2f, r.left)
        val m = CropDrag.drag(box, CropHandle.Move, -1f, 0f, null)
        assertEquals(0f, m.left); assertEquals(0.4f, m.width, 1e-6f)
        val tiny = CropDrag.drag(box, CropHandle.Left, 5f, 0f, null)
        assertEquals(CropDrag.MIN, tiny.width, 1e-6f)
    }

    @Test
    fun fixedShapeIsKeptForEveryHandleAndAlwaysInside() {
        val rnd = Random(11)
        for (aspect in listOf(1f, 1.7f, 0.5f)) {
            var r = PhotoGeometry.cropForRatio(PhotoGeometry.Size(100, 100), aspect, box)
            repeat(400) {
                val h = CropHandle.entries[rnd.nextInt(CropHandle.entries.size)]
                r = CropDrag.drag(r, h, rnd.nextFloat() - 0.5f, rnd.nextFloat() - 0.5f, aspect)
                assertTrue(r.left >= -1e-5f && r.top >= -1e-5f && r.right <= 1.00001f && r.bottom <= 1.00001f, "$h $r")
                assertEquals(aspect, r.width / r.height, 0.01f, "$h $r")
            }
        }
    }
}

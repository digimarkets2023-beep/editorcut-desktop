package app.editorcut.desktop.core.photo

import kotlin.math.abs
import kotlin.math.min

/** The part of the crop box being dragged. */
enum class CropHandle { Move, Left, Top, Right, Bottom, TopLeft, TopRight, BottomLeft, BottomRight }

object CropDrag {
    const val MIN = 0.02f

    /**
     * Picks the handle under a point. All values are in the same units (e.g. screen pixels);
     * [touch] is how close counts as "on" a corner or edge. Null = outside the box.
     */
    fun hit(left: Float, top: Float, right: Float, bottom: Float, x: Float, y: Float, touch: Float): CropHandle? {
        val nearL = abs(x - left) <= touch
        val nearR = abs(x - right) <= touch
        val nearT = abs(y - top) <= touch
        val nearB = abs(y - bottom) <= touch
        val inX = x in (left - touch)..(right + touch)
        val inY = y in (top - touch)..(bottom + touch)
        return when {
            nearL && nearT -> CropHandle.TopLeft
            nearR && nearT -> CropHandle.TopRight
            nearL && nearB -> CropHandle.BottomLeft
            nearR && nearB -> CropHandle.BottomRight
            nearL && inY -> CropHandle.Left
            nearR && inY -> CropHandle.Right
            nearT && inX -> CropHandle.Top
            nearB && inX -> CropHandle.Bottom
            x in left..right && y in top..bottom -> CropHandle.Move
            else -> null
        }
    }

    /**
     * New crop box after dragging [handle] by ([dx], [dy]) (fractions of the picture) from [start].
     * [aspect] = box width / height in fractions (null = free). With a fixed shape, edges move the
     * opposite side along so the shape stays.
     */
    fun drag(start: CropRect, handle: CropHandle, dx: Float, dy: Float, aspect: Float?): CropRect {
        val s = start
        if (handle == CropHandle.Move) {
            val mx = dx.coerceIn(-s.left, 1f - s.right)
            val my = dy.coerceIn(-s.top, 1f - s.bottom)
            return CropRect(s.left + mx, s.top + my, s.right + mx, s.bottom + my)
        }
        if (aspect == null) {
            var l = s.left; var t = s.top; var r = s.right; var b = s.bottom
            if (handle in setOf(CropHandle.Left, CropHandle.TopLeft, CropHandle.BottomLeft)) l = (s.left + dx).coerceIn(0f, r - MIN)
            if (handle in setOf(CropHandle.Right, CropHandle.TopRight, CropHandle.BottomRight)) r = (s.right + dx).coerceIn(l + MIN, 1f)
            if (handle in setOf(CropHandle.Top, CropHandle.TopLeft, CropHandle.TopRight)) t = (s.top + dy).coerceIn(0f, b - MIN)
            if (handle in setOf(CropHandle.Bottom, CropHandle.BottomLeft, CropHandle.BottomRight)) b = (s.bottom + dy).coerceIn(t + MIN, 1f)
            return CropRect(l, t, r, b)
        }
        // Fixed shape: work out the new width from the drag, then the height from the shape.
        val growsRight = handle in setOf(CropHandle.Right, CropHandle.TopRight, CropHandle.BottomRight)
        val growsDown = handle in setOf(CropHandle.Bottom, CropHandle.BottomLeft, CropHandle.BottomRight)
        val wantW = when (handle) {
            CropHandle.Top -> s.width - dy * aspect
            CropHandle.Bottom -> s.width + dy * aspect
            CropHandle.Left, CropHandle.TopLeft, CropHandle.BottomLeft -> s.width - dx
            else -> s.width + dx
        }
        // Anchor: the side or corner that stays put; for edges the box stays centred on the other axis.
        val vertical = handle == CropHandle.Top || handle == CropHandle.Bottom
        val horizontal = handle == CropHandle.Left || handle == CropHandle.Right
        val ax = if (growsRight) s.left else s.right
        val ay = if (growsDown) s.top else s.bottom
        val cx = (s.left + s.right) / 2f
        val cy = (s.top + s.bottom) / 2f
        val roomW = when {
            vertical -> 2f * min(cx, 1f - cx)
            growsRight -> 1f - ax
            else -> ax
        }
        val roomH = when {
            horizontal -> 2f * min(cy, 1f - cy)
            growsDown -> 1f - ay
            else -> ay
        }
        val minW = maxOf(MIN, MIN * aspect)
        var w = wantW.coerceAtMost(roomW).coerceAtLeast(minOf(minW, roomW))
        var h = w / aspect
        if (h > roomH) { h = roomH; w = h * aspect }
        val l = when { vertical -> cx - w / 2f; growsRight -> ax; else -> ax - w }
        val t = when { horizontal -> cy - h / 2f; growsDown -> ay; else -> ay - h }
        return CropRect(l, t, l + w, t + h)
    }
}

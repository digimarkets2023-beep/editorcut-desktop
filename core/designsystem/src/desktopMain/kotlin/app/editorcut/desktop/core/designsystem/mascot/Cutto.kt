/*
 * "Cutto", the EditorCut fox: an original character, drawn in code. Copyright 2026 Sarthak Agiwal, Apache-2.0.
 * The same drawing as in the EditorCut Android app; keep both alike.
 */
package app.editorcut.desktop.core.designsystem.mascot

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.editorcut.desktop.core.designsystem.EditorCutColors
import app.editorcut.desktop.core.designsystem.isMotionOff
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What Cutto is doing. */
enum class CuttoMood { Thinking, Cutting, Painting, Scanning, Erasing, Downloading, Celebrating, Oops }

/**
 * A 2-second loop. Only the drawing phase reads the time, so nothing recomposes while it moves. Screen readers skip it: the
 * text next to it says what is going on. With animations off it is one still picture.
 */
@Composable
fun Cutto(mood: CuttoMood, modifier: Modifier = Modifier) {
    if (isMotionOff) {
        CuttoFrame(mood, { STILL }, modifier)
        return
    }
    val time by rememberInfiniteTransition(label = "cutto").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(LOOP_MS, easing = LinearEasing), RepeatMode.Restart),
        label = "cutto-time"
    )
    CuttoFrame(mood, { time }, modifier)
}

@Composable
private fun CuttoFrame(mood: CuttoMood, time: () -> Float, modifier: Modifier) {
    Canvas(modifier.aspectRatio(1f).clearAndSetSemantics { }) {
        val unit = size.minDimension / 200f
        scale(unit, unit, pivot = Offset.Zero) { drawCutto(mood, time()) }
    }
}

private const val LOOP_MS = 2_000
private const val STILL = 0.12f

private val Coral = Color(0xFFFF5A4E)
private val CoralDark = Color(0xFFD93F36)
private val Violet = EditorCutColors.Violet
private val VioletDark = Color(0xFF5A3FD1)
private val Cream = Color(0xFFFFF3EA)
private val Ink = Color(0xFF2A2140)
private val Film = Color(0xFF514580) // visible on light and on dark
private val Steel = Color(0xFFD9DCEA)
private val Gold = Color(0xFFFFC24B)

private fun wave(t: Float, times: Int = 1, shift: Float = 0f): Float = sin((t * times + shift) * 2f * PI.toFloat())

/** Everything below is drawn on a 200 x 200 board. */
internal fun DrawScope.drawCutto(mood: CuttoMood, t: Float) {
    val jump = when (mood) {
        CuttoMood.Celebrating -> -abs(wave(t, 1)) * 16f
        CuttoMood.Oops -> 2f
        else -> wave(t) * 1.6f
    }
    // ground shadow: smaller while the fox is in the air
    val shade = 1f + jump / 60f
    drawOval(Ink.copy(alpha = 0.14f), Offset(100f - 46f * shade, 182f), Size(92f * shade, 9f))

    translate(top = jump) {
        drawTail(mood, t)
        drawBody()
        val tilt = when (mood) {
            CuttoMood.Thinking -> wave(t) * 5f
            CuttoMood.Oops -> 7f + wave(t) * 1.5f
            CuttoMood.Celebrating -> wave(t, 2) * 5f
            CuttoMood.Painting, CuttoMood.Erasing -> wave(t, 2) * 2.5f
            else -> wave(t) * 2f
        }
        rotate(tilt, Offset(100f, 112f)) { drawHead(mood, t) }
        drawTool(mood, t)
    }
}

private fun DrawScope.drawTail(mood: CuttoMood, t: Float) {
    val swing = when (mood) {
        CuttoMood.Celebrating -> wave(t, 3) * 14f
        CuttoMood.Oops -> -16f
        else -> wave(t) * 7f
    }
    rotate(swing, Offset(128f, 164f)) {
        val tail = Path().apply {
            moveTo(122f, 172f)
            cubicTo(158f, 178f, 184f, 156f, 176f, 118f)
            cubicTo(174f, 108f, 164f, 108f, 161f, 118f)
            cubicTo(156f, 138f, 142f, 146f, 124f, 150f)
            close()
        }
        drawPath(tail, CoralDark)
        drawPath(
            Path().apply {
                moveTo(176.6f, 126f)
                cubicTo(177f, 110f, 164f, 102f, 160f, 122f)
                quadraticTo(169f, 117f, 176.6f, 126f)
                close()
            },
            Cream
        )
    }
}

private fun DrawScope.drawBody() {
    drawRoundRect(Coral, Offset(72f, 122f), Size(56f, 60f), CornerRadius(26f))
    drawOval(Cream, Offset(84f, 134f), Size(32f, 42f))
    // violet scarf, the one piece of clothing
    drawRoundRect(Violet, Offset(74f, 120f), Size(52f, 13f), CornerRadius(6.5f))
    drawPath(
        Path().apply { moveTo(108f, 130f); lineTo(120f, 130f); lineTo(119f, 150f); lineTo(112f, 145f); lineTo(106f, 149f); close() },
        VioletDark
    )
    drawRoundRect(Ink, Offset(78f, 175f), Size(19f, 9f), CornerRadius(4.5f))
    drawRoundRect(Ink, Offset(103f, 175f), Size(19f, 9f), CornerRadius(4.5f))
}

private fun DrawScope.drawHead(mood: CuttoMood, t: Float) {
    val droop = if (mood == CuttoMood.Oops) 22f else 0f
    val twitch = if (t in 0.60f..0.68f) 6f else 0f
    drawEar(mirrored = false, angle = -droop - twitch)
    drawEar(mirrored = true, angle = droop)

    // head: a wide soft drop with two cheeks, pointed at the bottom
    drawPath(
        Path().apply {
            moveTo(100f, 130f)
            cubicTo(72f, 128f, 48f, 110f, 48f, 84f)
            cubicTo(48f, 58f, 72f, 46f, 100f, 46f)
            cubicTo(128f, 46f, 152f, 58f, 152f, 84f)
            cubicTo(152f, 110f, 128f, 128f, 100f, 130f)
            close()
        },
        Coral
    )
    for (side in listOf(-1f, 1f)) {
        withTransform({ scale(side, 1f, Offset(100f, 90f)) }) {
            drawPath(
                Path().apply {
                    moveTo(100f, 130f)
                    cubicTo(122f, 128f, 146f, 114f, 151f, 92f)
                    cubicTo(136f, 88f, 118f, 92f, 108f, 104f)
                    quadraticTo(104f, 108f, 100f, 108f)
                    close()
                },
                Cream
            )
        }
    }
    // play-button mark between the ears, the sign of EditorCut
    drawPath(Path().apply { moveTo(95f, 56f); lineTo(107f, 63f); lineTo(95f, 70f); close() }, Cream)

    drawEyes(mood, t)
    drawOval(Ink, Offset(93f, 103f), Size(14f, 10f))
    drawOval(Color.White.copy(alpha = 0.55f), Offset(96f, 104.5f), Size(4f, 2.6f))
    drawMouth(mood)
}

private fun DrawScope.drawEar(mirrored: Boolean, angle: Float) {
    withTransform({
        if (mirrored) scale(-1f, 1f, Offset(100f, 60f))
        rotate(if (mirrored) -angle else angle, Offset(70f, 62f))
    }) {
        drawPath(
            Path().apply {
                moveTo(53f, 72f); cubicTo(50f, 48f, 52f, 30f, 58f, 22f); cubicTo(70f, 28f, 84f, 40f, 90f, 52f); close()
            },
            CoralDark
        )
        drawPath(Path().apply { moveTo(61f, 60f); cubicTo(58f, 48f, 59f, 40f, 61.5f, 34f); cubicTo(69f, 39f, 76f, 46f, 79f, 52f); close() }, Ink)
    }
}

private fun DrawScope.drawEyes(mood: CuttoMood, t: Float) {
    val blink = t in 0.44f..0.50f
    val look = when (mood) {
        CuttoMood.Thinking -> Offset(3.5f, -4f)
        CuttoMood.Scanning -> Offset(wave(t) * 4f, 3f)
        CuttoMood.Downloading -> Offset(0f, 2f + wave(t) * 2f)
        CuttoMood.Cutting, CuttoMood.Painting, CuttoMood.Erasing -> Offset(3f, 3f)
        else -> Offset.Zero
    }
    for (x in listOf(78f, 122f)) {
        when {
            mood == CuttoMood.Celebrating -> // happy arcs
                drawArc(Ink, 200f, 140f, false, Offset(x - 9f, 82f), Size(18f, 16f), style = Stroke(4.5f, cap = StrokeCap.Round))
            blink -> drawLine(Ink, Offset(x - 7f, 90f), Offset(x + 7f, 90f), 4.5f, StrokeCap.Round)
            else -> {
                drawOval(Ink, Offset(x - 7.5f, 79f), Size(15f, 20f))
                drawCircle(Color.White, 3f, Offset(x + 2f + look.x, 85.5f + look.y))
            }
        }
        if (mood == CuttoMood.Oops) {
            val inner = if (x < 100f) x + 9f else x - 9f
            val outer = if (x < 100f) x - 9f else x + 9f
            drawLine(Ink, Offset(outer, 76f), Offset(inner, 71f), 3.5f, StrokeCap.Round)
        }
    }
}

private fun DrawScope.drawMouth(mood: CuttoMood) {
    val line = Stroke(3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    when (mood) {
        CuttoMood.Celebrating -> drawArc(Ink, 0f, 180f, true, Offset(91f, 112f), Size(18f, 14f), style = Fill)
        CuttoMood.Oops -> drawArc(Ink, 205f, 130f, false, Offset(93f, 117f), Size(14f, 9f), style = line)
        else -> drawPath(
            Path().apply { moveTo(91f, 115f); quadraticTo(95f, 121f, 100f, 115.5f); quadraticTo(105f, 121f, 109f, 115f) },
            Ink, style = line
        )
    }
}

/** A short arm with a round paw at [to]. */
private fun DrawScope.arm(from: Offset, to: Offset) {
    drawLine(CoralDark, from, to, 13f, StrokeCap.Round)
    drawCircle(Ink, 7.5f, to)
}

private val LeftShoulder = Offset(78f, 142f)
private val RightShoulder = Offset(122f, 142f)

private fun DrawScope.drawTool(mood: CuttoMood, t: Float) {
    when (mood) {
        CuttoMood.Thinking -> {
            arm(LeftShoulder, Offset(66f, 158f))
            arm(RightShoulder, Offset(112f, 131f)) // paw at the chin
            repeat(3) { i ->
                val grow = ((t * 3f - i).coerceIn(0f, 1f))
                drawCircle(Violet.copy(alpha = 0.35f + 0.65f * grow), 4f + i * 2.5f * grow, Offset(150f + i * 13f, 50f - i * 13f))
            }
        }

        CuttoMood.Cutting -> {
            val open = abs(wave(t, 2)) * 24f
            val at = Offset(150f, 146f)
            arm(LeftShoulder, Offset(66f, 156f))
            arm(RightShoulder, at)
            // a strip of film being cut
            val shift = (t * 2f % 1f) * 14f
            translate(left = -shift) {
                drawRoundRect(Film, Offset(162f, 108f), Size(60f, 26f), CornerRadius(3f))
                repeat(5) { i ->
                    drawRect(Cream, Offset(165f + i * 14f, 111f), Size(5f, 4f))
                    drawRect(Cream, Offset(165f + i * 14f, 127f), Size(5f, 4f))
                }
            }
            for (side in listOf(-1f, 1f)) rotate(side * open - 38f, at) {
                drawLine(Steel, at, at + Offset(34f, 0f), 6f, StrokeCap.Round)
                drawCircle(Violet, 7f, at + Offset(-12f, side * 6f), style = Stroke(4f))
            }
            drawCircle(Ink, 2.5f, at)
        }

        CuttoMood.Painting -> {
            val sweep = wave(t) * 16f
            val brush = Offset(158f, 128f + sweep)
            drawLine(Violet, Offset(176f, 100f), Offset(176f, 128f + sweep), 12f, StrokeCap.Round)
            drawLine(Gold, Offset(162f, 98f), Offset(162f, 116f + sweep * 0.5f), 7f, StrokeCap.Round)
            arm(LeftShoulder, Offset(58f, 154f))
            drawOval(Cream, Offset(36f, 146f), Size(34f, 24f))
            listOf(Coral, Violet, Gold).forEachIndexed { i, c -> drawCircle(c, 3.6f, Offset(44f + i * 9f, 157f - (i % 2) * 5f)) }
            arm(RightShoulder, brush)
            drawLine(VioletDark, brush, brush + Offset(12f, -3f), 5f, StrokeCap.Round)
            drawCircle(Violet, 6f, brush + Offset(18f, -4f))
        }

        CuttoMood.Scanning -> {
            val y = 134f + (wave(t) + 1f) * 19f
            arm(LeftShoulder, Offset(76f, 160f))
            arm(RightShoulder, Offset(124f, 160f))
            drawRoundRect(Color.White, Offset(78f, 130f), Size(44f, 48f), CornerRadius(4f))
            drawRoundRect(Steel, Offset(78f, 130f), Size(44f, 48f), CornerRadius(4f), style = Stroke(2f))
            repeat(4) { i -> drawLine(Steel, Offset(85f, 140f + i * 9f), Offset(if (i == 3) 102f else 115f, 140f + i * 9f), 3f, StrokeCap.Round) }
            drawLine(Violet, Offset(70f, y), Offset(130f, y), 4f, StrokeCap.Round)
            drawLine(Violet.copy(alpha = 0.25f), Offset(70f, y), Offset(130f, y), 13f, StrokeCap.Round)
        }

        CuttoMood.Erasing -> {
            val x = wave(t, 2) * 11f
            val at = Offset(156f + x, 150f)
            arm(LeftShoulder, Offset(66f, 156f))
            drawLine(Steel, Offset(140f, 172f), Offset(190f, 172f), 5f, StrokeCap.Round)
            arm(RightShoulder, at)
            rotate(-14f, at) {
                drawRoundRect(Violet, at + Offset(-7f, -2f), Size(22f, 14f), CornerRadius(4f))
                drawRoundRect(Cream, at + Offset(-7f, 8f), Size(22f, 9f), CornerRadius(4f))
            }
            sparkle(Offset(182f, 128f), 7f * abs(wave(t)), Gold)
            sparkle(Offset(168f, 112f), 5f * abs(wave(t, 1, 0.25f)), Gold)
        }

        CuttoMood.Downloading -> {
            arm(LeftShoulder, Offset(64f, 150f))
            arm(RightShoulder, Offset(136f, 150f))
            val fall = t * 2f % 1f
            val y = 20f + fall * 26f
            val fade = 1f - abs(fall * 2f - 1f)
            val arrow = Violet.copy(alpha = 0.3f + 0.7f * fade)
            drawLine(arrow, Offset(168f, y), Offset(168f, y + 20f), 6f, StrokeCap.Round)
            drawLine(arrow, Offset(159f, y + 12f), Offset(168f, y + 21f), 6f, StrokeCap.Round)
            drawLine(arrow, Offset(177f, y + 12f), Offset(168f, y + 21f), 6f, StrokeCap.Round)
            drawLine(VioletDark, Offset(154f, 78f), Offset(182f, 78f), 6f, StrokeCap.Round)
            drawBox(Offset(100f, 158f))
        }

        CuttoMood.Celebrating -> {
            val up = abs(wave(t, 2)) * 6f
            arm(LeftShoulder, Offset(54f, 124f - up))
            arm(RightShoulder, Offset(146f, 124f - up))
            drawClapper(Offset(146f, 112f - up), abs(wave(t, 2)) * 24f)
            val bits = listOf(Coral, Violet, Gold)
            repeat(12) { i ->
                val p = (t + i / 12f) % 1f
                val x = 12f + (i * 53 % 180)
                rotate(p * 360f, Offset(x, p * 170f)) {
                    drawRect(bits[i % 3].copy(alpha = 1f - p), Offset(x - 3f, p * 170f - 2f), Size(7f, 4f))
                }
            }
        }

        CuttoMood.Oops -> {
            arm(LeftShoulder, Offset(68f, 164f))
            arm(RightShoulder, Offset(140f, 112f)) // scratching the head
            val drop = t
            drawCircle(Color(0xFF7CC7FF).copy(alpha = 1f - drop), 4.5f, Offset(158f, 62f + drop * 18f))
        }
    }
}

private fun DrawScope.drawBox(center: Offset) {
    drawRoundRect(Gold, center + Offset(-22f, -10f), Size(44f, 26f), CornerRadius(4f))
    drawRect(Color(0xFFE09F22), center + Offset(-4f, -10f), Size(8f, 26f))
}

private fun DrawScope.drawClapper(at: Offset, open: Float) {
    drawRoundRect(Film, at + Offset(-4f, -20f), Size(38f, 24f), CornerRadius(3f))
    drawPath(Path().apply { moveTo(at.x + 11f, at.y - 14f); lineTo(at.x + 21f, at.y - 8f); lineTo(at.x + 11f, at.y - 2f); close() }, Coral)
    rotate(-open, at + Offset(-3f, -21f)) {
        drawRoundRect(Film, at + Offset(-4f, -28f), Size(38f, 7f), CornerRadius(2f))
        repeat(3) { i -> drawLine(Cream, at + Offset(3f + i * 11f, -22f), at + Offset(7f + i * 11f, -27f), 3.5f) }
    }
}

private fun DrawScope.sparkle(at: Offset, r: Float, color: Color) {
    if (r < 0.5f) return
    val path = Path()
    repeat(8) { i ->
        val radius = if (i % 2 == 0) r else r * 0.35f
        val a = i * PI.toFloat() / 4f
        val p = at + Offset(cos(a) * radius, sin(a) * radius)
        if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
    }
    path.close()
    drawPath(path, color)
}

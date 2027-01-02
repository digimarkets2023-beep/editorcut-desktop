package app.editorcut.desktop.start

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.designsystem.EditorCutColors
import app.editorcut.desktop.core.designsystem.LocalOnStage
import app.editorcut.desktop.core.designsystem.mascot.Cutto
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import kotlin.math.PI
import kotlin.math.sin

/**
 * The very first picture of the window is the logo. [content] is built behind it right after that, and only then the
 * short opening plays: the play sign closes, a blade of light cuts it, Cutto looks over the logo, and the app appears.
 * It never holds the app back: a click ends it at once, and without motion the app simply follows the logo.
 */
@Composable
fun Opening(onShown: () -> Unit, motion: () -> Boolean, mascot: Boolean, content: @Composable () -> Unit) {
    var ready by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf(false) }
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        ready = true
        onShown()
        repeat(2) { withFrameNanos { } } // the app is drawn behind the logo now: nothing heavy disturbs the animation
        if (motion()) t.animateTo(1f, tween(OPENING_MS, easing = LinearEasing))
        done = true
    }
    Box(Modifier.fillMaxSize()) {
        if (ready) CompositionLocalProvider(LocalOnStage provides (done || t.value >= REVEAL)) { content() }
        if (!done) OpeningPicture(t.value, mascot, Modifier.pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume(); done = true } })
    }
}

/** One moment [t] (0..1) of the opening; 0 is the plain logo. */
@Composable
internal fun OpeningPicture(t: Float, mascot: Boolean, modifier: Modifier = Modifier) {
    val leave = part(t, REVEAL, 1f)
    Box(modifier.fillMaxSize().graphicsLayer { alpha = 1f - leave * leave }.background(EditorCutColors.Ink), contentAlignment = Alignment.Center) {
        if (mascot && t > 0.34f) {
            val up = bounce(part(t, 0.34f, 0.66f))
            Cutto(CuttoMood.Celebrating, Modifier.offset(y = (-20 - 84 * up).dp).size(128.dp).graphicsLayer { alpha = part(t, 0.34f, 0.42f) })
        }
        Canvas(Modifier.size(144.dp).graphicsLayer { val s = 1f + 0.35f * leave * leave; scaleX = s; scaleY = s }) { logo(t) }
    }
}

private fun DrawScope.logo(t: Float) {
    val u = size.width / 512f
    fun shape(vararg p: Float) = Path().apply {
        moveTo(p[0] * u, p[1] * u)
        for (i in 2 until p.size step 2) lineTo(p[i] * u, p[i + 1] * u)
        close()
    }
    drawPath(
        shape(128f, 26f, 384f, 26f, 486f, 128f, 486f, 384f, 384f, 486f, 128f, 486f, 26f, 384f, 26f, 128f),
        Brush.linearGradient(listOf(Color(0xFFFF7A4D), Color(0xFFF04020)), Offset(26f * u, 26f * u), Offset(486f * u, 486f * u))
    )
    // 0 = cut open as on the logo, 1 = one whole play sign.
    val closed = if (t < 0.28f) part(t, 0f, 0.14f) else 1f - bounce(part(t, 0.28f, 0.6f))
    translate(12.5f * u * closed, 18f * u * closed) { drawPath(shape(179f, 123f, 302f, 197f, 179f, 311f), Color.White) }
    translate(-12.5f * u * closed, -18f * u * closed) { drawPath(shape(341f, 220f, 399f, 256f, 179f, 389f, 179f, 371f), Color.White) }
    val cut = part(t, 0.14f, 0.3f)
    if (cut > 0f && cut < 1f) {
        val from = Offset(430f * u, 125f * u)
        val to = Offset(90f * u, 440f * u)
        drawLine(Color.White.copy(alpha = sin(cut * PI).toFloat()), from + (to - from) * (cut - 0.35f).coerceAtLeast(0f), from + (to - from) * cut, strokeWidth = 7f * u)
    }
}

private fun part(t: Float, from: Float, to: Float): Float = ((t - from) / (to - from)).coerceIn(0f, 1f)

/** 0 to 1, a little past it and back. */
private fun bounce(x: Float): Float { val y = x - 1f; return 1f + 2.2f * y * y * y + 1.2f * y * y }

private const val OPENING_MS = 900
private const val REVEAL = 0.74f

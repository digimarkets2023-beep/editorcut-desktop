package app.editorcut.desktop.core.designsystem

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import kotlinx.coroutines.delay

/** False when the computer asks for less motion, or the person switched animations off: then nothing moves. */
val LocalMotion = staticCompositionLocalOf { true }

/** Endless loops (mascot, light over a photo) must ask this and draw one still picture instead. */
val isMotionOff: Boolean
    @Composable @ReadOnlyComposable get() = !LocalMotion.current

/** False while the opening animation still covers the app: lists wait, so their entrance can be seen. */
val LocalOnStage = compositionLocalOf { true }

/** The springs and timings every animation in the app uses. Each one is instant when motion is off. */
object Motion {
    /** Things that move or grow: quick, with a tiny overshoot. */
    @Composable @ReadOnlyComposable
    fun <T> spatial(): FiniteAnimationSpec<T> = if (isMotionOff) snap() else spring(dampingRatio = 0.75f, stiffness = 500f)

    /** Small touches such as a pressed button. */
    @Composable @ReadOnlyComposable
    fun <T> quick(): FiniteAnimationSpec<T> = if (isMotionOff) snap() else spring(dampingRatio = 0.6f, stiffness = 900f)

    /** Colour and fading: no overshoot. */
    @Composable @ReadOnlyComposable
    fun <T> fade(): FiniteAnimationSpec<T> = if (isMotionOff) snap() else tween(EditorCutMotion.DurationShort)

    /** From one screen to another: the new one rises a little and grows into place. */
    fun screenChange(on: Boolean): ContentTransform =
        if (!on) EnterTransition.None togetherWith ExitTransition.None
        else (fadeIn(tween(EditorCutMotion.DurationMedium, easing = EditorCutMotion.EmphasizedDecelerate)) +
            scaleIn(spring(dampingRatio = 0.85f, stiffness = 420f), initialScale = 0.975f) +
            slideInVertically(spring(dampingRatio = 0.85f, stiffness = 420f)) { it / 40 }) togetherWith
            fadeOut(tween(EditorCutMotion.DurationShort, easing = EditorCutMotion.EmphasizedAccelerate))
}

/** Buttons and cards give way a little when pressed, and big ones rise a little under the mouse. */
fun Modifier.pressScale(source: InteractionSource, to: Float = 0.96f, hover: Float = 1f): Modifier = composed {
    val pressed by source.collectIsPressedAsState()
    val hovered by source.collectIsHoveredAsState()
    val scale by animateFloatAsState(if (pressed) to else if (hovered) hover else 1f, Motion.quick(), label = "press")
    graphicsLayer { scaleX = scale; scaleY = scale }
}

/** An item of a list or grid rises and fades in once, each a moment after the one before it (at most 8 steps). */
fun Modifier.flyIn(index: Int): Modifier = composed {
    val off = isMotionOff
    var done by rememberSaveable { mutableStateOf(false) }
    val onStage = LocalOnStage.current
    val t = remember { Animatable(if (done || off) 1f else 0f) }
    LaunchedEffect(onStage) {
        if (!onStage && !off) return@LaunchedEffect
        if (off) t.snapTo(1f)
        if (!done && !off) {
            delay(index.coerceIn(0, 8) * 35L)
            t.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 380f))
        }
        done = true
    }
    graphicsLayer {
        alpha = t.value.coerceIn(0f, 1f)
        translationY = (1f - t.value) * 24f * density
    }
}

/** Dialogs and cards spring open. */
fun Modifier.springIn(): Modifier = composed {
    val off = isMotionOff
    val t = remember { Animatable(if (off) 1f else 0f) }
    LaunchedEffect(Unit) { if (!off) t.animateTo(1f, spring(dampingRatio = 0.7f, stiffness = 600f)) }
    graphicsLayer {
        alpha = (t.value * 1.6f).coerceIn(0f, 1f)
        val s = 0.9f + 0.1f * t.value
        scaleX = s
        scaleY = s
    }
}

/** The picture before the last change, falling away in small squares while the new one shows through. */
class Dissolve internal constructor(private var old: ImageBitmap?, private val progress: () -> Float) {

    /** Lets go of the old picture as soon as it is gone from the screen. */
    internal fun finish() { old = null }

    /** Draw after the new picture, in the same [place]. */
    fun draw(scope: DrawScope, place: Rect, drawOld: DrawScope.(ImageBitmap) -> Unit) {
        val picture = old ?: return
        val p = progress()
        if (p >= 1f || place.width <= 0f || place.height <= 0f) return
        val cell = Size(place.width / CELLS, place.height / CELLS)
        val left = Path()
        for (y in 0 until CELLS) for (x in 0 until CELLS) {
            // A fixed pseudo-random moment for every square.
            val at = ((x * 73856093) xor (y * 19349663) and 0xFF) / 255f
            if (at >= p) left.addRect(Rect(Offset(place.left + x * cell.width, place.top + y * cell.height), cell))
        }
        with(scope) { clipPath(left) { drawOld(picture) } }
    }

    private companion object { const val CELLS = 28 }
}

/** [key] changes when the picture should dissolve into the next one; any other change simply shows. */
@Composable
fun rememberDissolve(image: ImageBitmap, key: Any?): Dissolve {
    val last = remember { arrayOf<Any?>(image, key) }
    val t = remember { Animatable(1f) }
    val off = isMotionOff
    val old = remember(image) {
        (last[0] as ImageBitmap).takeIf { !off && key != last[1] && it !== image }.also { last[0] = image; last[1] = key }
    }
    val running = remember(image) { mutableStateOf(false) }
    val dissolve = remember(image) { Dissolve(old) { if (running.value) t.value else 0f } }
    LaunchedEffect(image) {
        if (old == null) return@LaunchedEffect
        t.snapTo(0f)
        running.value = true
        t.animateTo(1f, tween(EditorCutMotion.DurationLong, easing = LinearEasing))
        dissolve.finish()
    }
    return dissolve
}

/** A soft band of light that keeps moving over a picture while the computer works on it. */
class WorkSweep internal constructor(private val position: () -> Float) {
    /** Draw after the picture, in the same [place]. */
    fun draw(scope: DrawScope, place: Rect) {
        if (place.width <= 0f || place.height <= 0f) return
        val band = place.width * 0.45f
        val x = place.left - band + (place.width + band) * position()
        val light = Brush.linearGradient(
            listOf(Color.Transparent, Color.White.copy(alpha = 0.34f), Color.Transparent), Offset(x, place.top), Offset(x + band, place.top + band * 0.4f)
        )
        scope.drawRect(light, place.topLeft, place.size)
    }
}

/** Null while nothing runs or motion is off: then nothing is drawn and no clock ticks. */
@Composable
fun rememberWorkSweep(active: Boolean): WorkSweep? {
    if (!active || isMotionOff) return null
    val t = rememberInfiniteTransition(label = "work").animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart), label = "sweep")
    return remember(t) { WorkSweep { t.value } }
}

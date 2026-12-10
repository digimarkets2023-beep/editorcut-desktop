package app.editorcut.desktop.core.designsystem

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing

/** Animation timings shared with the Android app. */
object EditorCutMotion {
    const val DurationShort = 150
    const val DurationMedium = 300
    const val DurationLong = 450

    /** Fast out, gentle settle - most spatial transitions. */
    val Emphasized: Easing = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /** Entering elements. */
    val EmphasizedDecelerate: Easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

    /** Leaving elements. */
    val EmphasizedAccelerate: Easing = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}

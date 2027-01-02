package app.editorcut.desktop.core.designsystem.mascot

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.editorcut.desktop.core.designsystem.Motion
import app.editorcut.desktop.core.designsystem.OutlinedButton
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.isMotionOff
import app.editorcut.desktop.core.designsystem.springIn
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Settings > Appearance > Show the mascot. */
val LocalShowMascot = staticCompositionLocalOf { true }

/** The mascot, or a plain ring when it is switched off. */
@Composable
fun TaskMascot(mood: CuttoMood, size: Dp, modifier: Modifier = Modifier) {
    when {
        LocalShowMascot.current -> Cutto(mood, modifier.size(size))
        mood == CuttoMood.Celebrating || mood == CuttoMood.Oops -> Unit
        isMotionOff -> CircularProgressIndicator(progress = { 0.7f }, modifier = modifier.size(size * 0.4f))
        else -> CircularProgressIndicator(modifier.size(size * 0.4f))
    }
}

/**
 * Cutto, what is going on, a progress bar with per cent and time left, and Cancel. [progress] is null while nothing can
 * be measured. [counter] ("3 / 10") replaces the per cent. Appears after a moment, so very short jobs do not flash.
 */
@Composable
fun TaskProgressCard(
    title: String, progress: Float?, mood: CuttoMood, modifier: Modifier = Modifier,
    counter: String? = null, note: String? = null, cancelLabel: String = tr("Cancel"), onCancel: (() -> Unit)? = null, wait: Boolean = true
) {
    val part = progress?.takeIf { it.isFinite() && it > 0f }?.coerceAtMost(1f)
    var shown by remember { mutableStateOf(!wait) }
    LaunchedEffect(Unit) { if (wait) { delay(400); shown = true } }
    if (!shown) return
    Surface(
        shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 8.dp,
        modifier = modifier.padding(16.dp).springIn().widthIn(min = 300.dp, max = 380.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(24.dp)
        ) {
            TaskMascot(mood, 132.dp)
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.semantics(mergeDescendants = true) {
                    liveRegion = LiveRegionMode.Polite
                    progressBarRangeInfo = part?.let { ProgressBarRangeInfo(it, 0f..1f) } ?: ProgressBarRangeInfo.Indeterminate
                }
            ) {
                Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center, maxLines = 3)
                TaskBar(part, Modifier.padding(top = 12.dp, bottom = 8.dp))
                val percent = part?.let { "${(it * 100).roundToInt()}%" }
                val details = listOfNotNull(counter ?: percent, timeLeft(part)).filter(String::isNotEmpty).joinToString("  ·  ")
                Text(details, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center) }
            }
            if (onCancel != null) OutlinedButton(onClick = onCancel) { Text(cancelLabel) }
        }
    }
}

/** A progress bar that glides to each new value. [part] null = not known yet. */
@Composable
fun TaskBar(part: Float?, modifier: Modifier = Modifier) {
    val bar = modifier.fillMaxWidth()
    if (part == null) {
        if (isMotionOff) LinearProgressIndicator(progress = { 0f }, modifier = bar) else LinearProgressIndicator(bar)
    } else {
        val smooth by animateFloatAsState(part, Motion.spatial(), label = "task-bar")
        LinearProgressIndicator(progress = { smooth.coerceIn(0f, 1f) }, modifier = bar)
    }
}

/** The card over a part of the window; clicks do not reach what is behind it. */
@Composable
fun TaskOverlay(title: String, progress: Float?, mood: CuttoMood, counter: String? = null, note: String? = null, onCancel: (() -> Unit)? = null) {
    val shade by animateFloatAsState(1f, Motion.fade(), label = "shade")
    Box(
        Modifier.fillMaxSize().graphicsLayer { alpha = shade }.background(Color.Black.copy(alpha = 0.18f))
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false).consume() } },
        contentAlignment = Alignment.Center
    ) { TaskProgressCard(title, progress, mood, counter = counter, note = note, onCancel = onCancel) }
}

/** The card in front of the whole window. */
@Composable
fun TaskDialog(title: String, progress: Float?, mood: CuttoMood, note: String? = null, onCancel: (() -> Unit)? = null) {
    Dialog(onDismissRequest = {}, DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
        TaskProgressCard(title, progress, mood, note = note, onCancel = onCancel, wait = false)
    }
}

/** "About 20 s left", worked out from the pace so far; null until there is enough to go by. */
@Composable
fun timeLeft(part: Float?): String? {
    val startedAt = remember { System.nanoTime() }
    fun now() = (System.nanoTime() - startedAt) / 1_000_000
    var tick by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) { delay(1_000); tick = now() } }
    // Worked out when the progress moves, then counted down, so a long step never makes the time go up again.
    val movedAt = remember(part) { now() }
    val seconds = secondsLeft(part, movedAt, since = (tick - movedAt).coerceAtLeast(0)) ?: return null
    return if (seconds < 60) tr("About {0} s left", seconds) else tr("About {0} min left", (seconds + 30) / 60)
}

/** Rounded up to 5 s, so the text does not flicker. */
internal fun secondsLeft(part: Float?, elapsedMs: Long, since: Long = 0): Int? {
    if (part == null || part < 0.05f || part >= 1f || elapsedMs < 2_000) return null
    val left = (elapsedMs * (1f - part) / part - since) / 1000f
    if (left <= 0f) return null // took longer than it looked: better no time than a wrong one
    return ((left / 5f).toInt() + 1) * 5
}

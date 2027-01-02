package app.editorcut.desktop.core.designsystem.mascot

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.core.designsystem.isMotionOff
import kotlinx.coroutines.delay

/** A short "done" or "that did not work" with Cutto in the corner. It never blocks a click. */
object Cheers {
    internal class Cheer(val mood: CuttoMood, val text: String)

    internal var current by mutableStateOf<Cheer?>(null)

    fun done(text: String) { current = Cheer(CuttoMood.Celebrating, text) }
    fun oops(text: String) { current = Cheer(CuttoMood.Oops, text) }
}

@Composable
fun CheersHost(modifier: Modifier = Modifier) {
    val now = Cheers.current
    LaunchedEffect(now) { if (now != null) { delay(if (now.mood == CuttoMood.Oops) 4_500 else 2_600); Cheers.current = null } }
    val off = isMotionOff
    val last = androidx.compose.runtime.remember { arrayOfNulls<Cheers.Cheer>(1) }
    if (now != null) last[0] = now
    AnimatedVisibility(
        now != null, modifier,
        enter = if (off) EnterTransition.None else slideInVertically(spring(dampingRatio = 0.65f, stiffness = 400f)) { it } + fadeIn(),
        exit = if (off) ExitTransition.None else slideOutVertically { it } + fadeOut()
    ) {
        val c = last[0] ?: return@AnimatedVisibility
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.inverseSurface, shadowElevation = 6.dp, modifier = Modifier.padding(20.dp)) {
            Row(Modifier.padding(start = 12.dp, end = 20.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                TaskMascot(c.mood, 64.dp, Modifier.padding(end = 12.dp))
                Text(c.text, color = MaterialTheme.colorScheme.inverseOnSurface, style = MaterialTheme.typography.bodyLarge, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 360.dp))
            }
        }
    }
}

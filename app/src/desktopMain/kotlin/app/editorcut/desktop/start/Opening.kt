package app.editorcut.desktop.start

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.appIcon
import app.editorcut.desktop.core.designsystem.EditorCutColors

/** Shows the logo in the very first picture of the window; [content] is built right after it is on screen. */
@Composable
fun Opening(onShown: () -> Unit, content: @Composable () -> Unit) {
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        repeat(2) { withFrameNanos { } }
        ready = true
        onShown()
    }
    if (ready) content()
    else Box(Modifier.fillMaxSize().background(EditorCutColors.Ink), contentAlignment = Alignment.Center) {
        Image(appIcon, null, Modifier.size(144.dp))
    }
}

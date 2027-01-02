package app.editorcut.desktop.start

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.configureSwingGlobalsForCompose
import app.editorcut.desktop.core.designsystem.EditorCutColors
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.ui.photo.AppFonts
import java.awt.GraphicsEnvironment
import java.awt.Toolkit
import kotlin.concurrent.thread

/**
 * Loads the slow parts of a start side by side on spare processor cores, while the main thread gets the window
 * ready. Nothing waits for these threads by itself: whoever needs a part first simply finds it done or under way.
 * A part that fails here is loaded again, with its error, by the code that needs it.
 */
object WarmUp {
    @OptIn(ExperimentalComposeUiApi::class)
    fun start(theme: ThemeMode) {
        part("window system") {
            configureSwingGlobalsForCompose() // must come before the window system starts
            Toolkit.getDefaultToolkit().screenSize
            GraphicsEnvironment.getLocalGraphicsEnvironment().defaultScreenDevice.defaultConfiguration
        }
        part("graphics") {
            org.jetbrains.skiko.Library.load()
            AppFonts.register()
        }
        part("animation setting") { ReducedMotion.refresh() }
        part("colours") {
            if (theme != ThemeMode.Dark) EditorCutColors.scheme(false)
            if (theme != ThemeMode.Light) EditorCutColors.scheme(true)
        }
    }

    private fun part(name: String, load: () -> Unit) {
        thread(name = "warm-up $name", isDaemon = true) { runCatching(load) }
    }
}

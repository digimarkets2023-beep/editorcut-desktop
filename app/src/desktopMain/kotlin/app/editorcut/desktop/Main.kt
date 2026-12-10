package app.editorcut.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.settings.AppDirs
import app.editorcut.desktop.settings.SettingsStore
import app.editorcut.desktop.ui.AppShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.awt.Dimension
import java.util.concurrent.atomic.AtomicReference

fun main() {
    // Read settings once before the window opens (tiny file, avoids a theme flash).
    val store = SettingsStore(AppDirs.configDir())
    val initial = store.load()

    application {
        var settings by remember { mutableStateOf(initial) }
        val scope = rememberCoroutineScope()
        val saveLock = remember { Mutex() }
        val latest = remember { AtomicReference(initial) }
        val windowState = rememberWindowState(
            size = DpSize(1280.dp, 820.dp),
            position = WindowPosition.PlatformDefault
        )

        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = "EditorCut Desktop"
        ) {
            window.minimumSize = Dimension(960, 640)
            EditorCutTheme(mode = settings.themeMode) {
                AppShell(
                    settings = settings,
                    onSettingsChange = { new ->
                        settings = new
                        latest.set(new)
                        // Disk work off the UI thread. Each save writes the newest settings,
                        // so the last change always wins even if saves finish out of order.
                        scope.launch(Dispatchers.IO) {
                            saveLock.withLock { runCatching { store.save(latest.get()) } }
                        }
                    }
                )
            }
        }
    }
}

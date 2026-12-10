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
import app.editorcut.desktop.media.MediaEngine
import app.editorcut.desktop.ui.AppShell
import app.editorcut.desktop.ui.EngineUi
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.editorcut.desktop.core.media.ffmpeg.FfmpegChecker
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus
import java.awt.Desktop
import java.awt.Dimension
import java.util.concurrent.atomic.AtomicReference

fun main(args: Array<String>) {
    // `--self-check`: run the video-engine start-up check without a window, print the result and
    // exit 0 (ready) or 1. Used to test installed builds (CI, release checks).
    if ("--self-check" in args) {
        val status = kotlinx.coroutines.runBlocking { FfmpegChecker().check(FfmpegLocator.locate()) }
        val summary = when (status) {
            is FfmpegStatus.Ready -> "ready - FFmpeg ${status.build.version}, LGPL, no network (${status.install.dir})"
            FfmpegStatus.Missing -> "FFmpeg missing"
            is FfmpegStatus.Rejected -> "FFmpeg refused: ${status.reason}"
        }
        println("EditorCut Desktop $APP_VERSION self-check: $summary")
        kotlin.system.exitProcess(if (status is FfmpegStatus.Ready) 0 else 1)
    }

    // Read settings once before the window opens (tiny file, avoids a theme flash).
    val store = SettingsStore(AppDirs.configDir())
    val initial = store.load()

    application {
        var settings by remember { mutableStateOf(initial) }
        val scope = rememberCoroutineScope()
        val saveLock = remember { Mutex() }
        val latest = remember { AtomicReference(initial) }
        val engine = remember { MediaEngine(scope, AppDirs.dataDir()) }
        LaunchedEffect(Unit) { engine.start() }
        val ffmpegStatus by engine.ffmpeg.collectAsState()
        val openH264 by engine.openH264.collectAsState()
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
                    engine = EngineUi(
                        ffmpeg = ffmpegStatus,
                        openH264 = openH264,
                        onDownloadOpenH264 = engine::downloadOpenH264,
                        onRemoveOpenH264 = engine::removeOpenH264,
                        onOpenFfmpegFolder = (ffmpegStatus as? FfmpegStatus.Ready)?.install?.licensesDir
                            ?.takeIf { it.isDirectory && Desktop.isDesktopSupported() }
                            ?.let { dir -> { scope.launch(Dispatchers.IO) { runCatching { Desktop.getDesktop().open(dir) } } } }
                    ),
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

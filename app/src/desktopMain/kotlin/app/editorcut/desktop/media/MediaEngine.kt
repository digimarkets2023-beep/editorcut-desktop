package app.editorcut.desktop.media

import app.editorcut.desktop.core.media.Platform
import app.editorcut.desktop.core.media.ffmpeg.FfmpegChecker
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus
import app.editorcut.desktop.core.media.openh264.OpenH264Installer
import app.editorcut.desktop.core.media.openh264.OpenH264Release
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** State of the optional Cisco OpenH264 encoder. */
sealed interface OpenH264State {
    data object Checking : OpenH264State
    data object Unsupported : OpenH264State
    data object NotInstalled : OpenH264State
    data class Downloading(val progress: Float) : OpenH264State
    data class Installed(val version: String) : OpenH264State
    data class Failed(val message: String) : OpenH264State
}

/**
 * The app's view of its video engine: whether the bundled FFmpeg passed its start-up check, and
 * whether the optional OpenH264 encoder is installed. All disk and process work runs off the UI thread.
 */
class MediaEngine(
    private val scope: CoroutineScope,
    dataDir: File?,
    platform: Platform? = Platform.detect()
) {
    private val _ffmpeg = MutableStateFlow<FfmpegStatus?>(null) // null = still checking
    val ffmpeg: StateFlow<FfmpegStatus?> = _ffmpeg.asStateFlow()

    private val release = OpenH264Release.forPlatform(platform)
    private val installer = dataDir?.let { OpenH264Installer(File(it, "codecs"), release) }
    private val _openH264 = MutableStateFlow<OpenH264State>(OpenH264State.Checking)
    val openH264: StateFlow<OpenH264State> = _openH264.asStateFlow()
    private var downloadJob: Job? = null

    private var started = false

    /** Checks the engine; further calls do nothing. */
    fun start() {
        if (started) return
        started = true
        scope.launch(Dispatchers.IO) {
            _ffmpeg.value = runCatching { FfmpegChecker().check(FfmpegLocator.locate()) }
                .getOrElse { FfmpegStatus.Rejected(it.message ?: "FFmpeg check failed") }
        }
        scope.launch(Dispatchers.IO) { refreshOpenH264() }
        scope.launch(Dispatchers.IO) { runCatching { app.editorcut.desktop.core.video.VideoExporter.cleanLeftovers() } }
    }

    private fun refreshOpenH264() {
        val inst = installer
        val rel = release
        _openH264.value = when {
            inst == null || rel == null -> OpenH264State.Unsupported
            runCatching { inst.installed() }.getOrNull() != null -> OpenH264State.Installed(rel.version)
            else -> OpenH264State.NotInstalled
        }
    }

    /** The installed, verified OpenH264 library (checked again each time), or null. */
    fun openH264Library(): app.editorcut.desktop.core.video.OpenH264Library? {
        val rel = release ?: return null
        val file = runCatching { installer?.installed() }.getOrNull() ?: return null
        return app.editorcut.desktop.core.video.OpenH264Library(file, rel)
    }

    fun downloadOpenH264() {
        val inst = installer ?: return
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch(Dispatchers.IO) {
            _openH264.value = OpenH264State.Downloading(0f)
            try {
                inst.install { p -> _openH264.value = OpenH264State.Downloading(p) }
                refreshOpenH264()
            } catch (e: CancellationException) {
                refreshOpenH264()
                throw e
            } catch (e: Exception) {
                _openH264.value = OpenH264State.Failed(e.message ?: "Download failed")
            }
        }
    }

    fun removeOpenH264() {
        val inst = installer ?: return
        scope.launch(Dispatchers.IO) {
            downloadJob?.cancelAndJoin() // so a finishing download cannot put the file back
            if (!inst.remove()) _openH264.value = OpenH264State.Failed("Could not delete the file. Close other programs using it and try again.")
            else refreshOpenH264()
        }
    }
}

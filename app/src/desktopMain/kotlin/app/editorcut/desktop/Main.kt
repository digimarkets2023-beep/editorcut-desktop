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
import app.editorcut.desktop.core.ai.AiEngine
import app.editorcut.desktop.core.ai.ModelStore
import java.io.File
import app.editorcut.desktop.settings.SettingsStore
import app.editorcut.desktop.media.MediaEngine
import app.editorcut.desktop.ui.AppShell
import app.editorcut.desktop.ui.AppActions
import app.editorcut.desktop.ui.Destination
import app.editorcut.desktop.ui.FileDialogs
import app.editorcut.desktop.ui.photo.DiscardDialog
import app.editorcut.desktop.photo.ConvertController
import app.editorcut.desktop.photo.PhotoEditorController
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyShortcut
import androidx.compose.ui.window.MenuBar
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

    app.editorcut.desktop.ui.photo.AppFonts.register()
    application {
        var settings by remember { mutableStateOf(initial) }
        val scope = rememberCoroutineScope()
        val saveLock = remember { Mutex() }
        val latest = remember { AtomicReference(initial) }
        val engine = remember { MediaEngine(scope, AppDirs.dataDir()) }
        LaunchedEffect(Unit) { engine.start() }
        val ffmpegStatus by engine.ffmpeg.collectAsState()
        val openH264 by engine.openH264.collectAsState()
        val nav = remember { mutableStateOf(Destination.Home) }
        val ai = remember { AiEngine(ModelStore(File(AppDirs.dataDir(), "models")).also { runCatching { it.cleanUp() } }) }
        val photo = remember { PhotoEditorController(scope, ai) }
        val convert = remember { ConvertController(scope) }
        val video = remember { app.editorcut.desktop.video.VideoEditorController(scope) { engine.openH264Library() } }
        val audio = remember { app.editorcut.desktop.audio.AudioEditorController(scope) }
        val audioTab = remember { mutableStateOf(0) }
        LaunchedEffect(ffmpegStatus) {
            val install = (ffmpegStatus as? FfmpegStatus.Ready)?.install
            video.setEngine(install)
            audio.setEngine(install)
        }
        fun unsavedWork() = photo.hasUnsavedChanges || convert.running || video.hasClips || audio.saving || audio.batchRunning
        // Lets a stopped export delete its half-written file before the app ends.
        fun quit() { scope.launch { video.stopAndWait(); audio.stopAndWait(); exitApplication() } }
        var confirmExit by remember { mutableStateOf(false) }
        val windowState = rememberWindowState(
            size = DpSize(1280.dp, 820.dp),
            position = WindowPosition.PlatformDefault
        )

        Window(
            onCloseRequest = { if (unsavedWork()) confirmExit = true else quit() },
            state = windowState,
            title = "EditorCut Desktop"
        ) {
            window.minimumSize = Dimension(960, 640)
            val frame = window
            fun openPhoto() {
                val f = FileDialogs.openPhotos(frame, multiple = false, startDir = photo.file?.parentFile).firstOrNull() ?: return
                nav.value = Destination.Photo
                photo.requestOpen(f)
            }
            fun showPhoto(action: () -> Unit) { nav.value = Destination.Photo; action() }
            fun importVideo() {
                val files = FileDialogs.openMedia(frame, startDir = video.project.clips.lastOrNull()?.path?.let { File(it).parentFile })
                if (files.isNotEmpty()) { nav.value = Destination.Video; video.import(files) }
            }
            fun importMusic() {
                val files = FileDialogs.openAudio(frame, startDir = video.project.music.lastOrNull()?.path?.let { File(it).parentFile })
                if (files.isNotEmpty()) { nav.value = Destination.Video; video.importMusic(files) }
            }
            fun exportVideo() {
                FileDialogs.saveVideo(frame, video.suggestedExportFile(), video.exportSettings.format.extension)?.let(video::export)
            }
            fun showAudio(tab: Int, action: () -> Unit = {}) { nav.value = Destination.Audio; audioTab.value = tab; action() }
            fun openSound() {
                val f = FileDialogs.openAudio(frame, startDir = audio.file?.absoluteFile?.parentFile, title = "Open sound file", multiple = false).firstOrNull() ?: return
                showAudio(0) { audio.open(f) }
            }
            fun saveSound() {
                if (!audio.hasFile) return
                FileDialogs.saveSound(frame, audio.suggestedSaveFile(), audio.settings.format.extension)?.let(audio::save)
            }
            fun key(k: Key, shift: Boolean = false) =
                if (isMac) KeyShortcut(k, meta = true, shift = shift) else KeyShortcut(k, ctrl = true, shift = shift)
            val has = photo.photo != null
            MenuBar {
                Menu("File", mnemonic = 'F') {
                    Item("Open photo...", shortcut = key(Key.O), onClick = ::openPhoto)
                    Item("Save photo as...", shortcut = key(Key.S), enabled = has, onClick = { showPhoto { photo.saveDialogOpen = true } })
                    Item("Convert photos...", onClick = { nav.value = Destination.Convert })
                    Separator()
                    Item("Exit", onClick = { if (unsavedWork()) confirmExit = true else quit() })
                }
                Menu("Edit", mnemonic = 'E') {
                    // Undo and redo act on the editor that is showing.
                    val onVideo = nav.value == Destination.Video
                    val onAudio = nav.value == Destination.Audio
                    val canUndo = when { onVideo -> video.canUndo; onAudio -> audio.canUndo; else -> photo.canUndo }
                    val canRedo = when { onVideo -> video.canRedo; onAudio -> audio.canRedo; else -> photo.canRedo }
                    fun undo() = when { onVideo -> video.undo(); onAudio -> audio.undo(); else -> showPhoto(photo::undo) }
                    fun redo() = when { onVideo -> video.redo(); onAudio -> audio.redo(); else -> showPhoto(photo::redo) }
                    Item("Undo", shortcut = key(Key.Z), enabled = canUndo, onClick = ::undo)
                    Item("Redo", shortcut = key(Key.Y), enabled = canRedo, onClick = ::redo)
                    Item("Redo", shortcut = key(Key.Z, shift = true), enabled = canRedo, onClick = ::redo)
                }
                Menu("Video", mnemonic = 'V') {
                    fun showVideo(action: () -> Unit) { nav.value = Destination.Video; action() }
                    val hasClips = video.hasClips
                    Item("Add videos and photos...", shortcut = key(Key.I), enabled = video.ffmpeg != null, onClick = { showVideo(::importVideo) })
                    Item(if (video.playing) "Pause" else "Play", enabled = hasClips, onClick = { showVideo(video::togglePlay) })
                    Item("Split at playhead", shortcut = key(Key.B), enabled = hasClips, onClick = { showVideo(video::split) })
                    Item("Duplicate clip", enabled = video.selected != null, onClick = { showVideo(video::duplicateSelected) })
                    Item("Delete selected", enabled = video.selected != null || video.transitionFor != null, onClick = { showVideo(video::deleteSelected) })
                    Separator()
                    Item("Go to start", enabled = hasClips, onClick = { showVideo(video::jumpToStart) })
                    Item("Go to end", enabled = hasClips, onClick = { showVideo(video::jumpToEnd) })
                    Separator()
                    Item("Add text", enabled = hasClips, onClick = { showVideo(video::addText) })
                    Item("Add music or sound...", shortcut = key(Key.M), enabled = hasClips && video.ffmpeg != null, onClick = { showVideo(::importMusic) })
                    Item("Export video...", shortcut = key(Key.E), enabled = hasClips && video.ffmpeg != null && !video.exporting, onClick = { showVideo(::exportVideo) })
                }
                Menu("Audio", mnemonic = 'A') {
                    Item("Open sound file...", shortcut = key(Key.O, shift = true), enabled = audio.ffmpeg != null, onClick = ::openSound)
                    Item("Save sound as...", shortcut = key(Key.S, shift = true), enabled = audio.hasFile && !audio.saving, onClick = { showAudio(0, ::saveSound) })
                    Item(if (audio.playing) "Pause" else "Play", enabled = audio.hasFile, onClick = { showAudio(0, audio::togglePlay) })
                    Separator()
                    Item("Convert many sound files...", onClick = { showAudio(1) })
                }
                Menu("Photo", mnemonic = 'P') {
                    Item(if (photo.cropMode) "Done cropping" else "Crop", shortcut = key(Key.K), enabled = has, onClick = { showPhoto(photo::toggleCrop) })
                    Item("Rotate right", shortcut = key(Key.R), enabled = has, onClick = { showPhoto { photo.commit(photo.edits.rotateRight()) } })
                    Item("Rotate left", shortcut = key(Key.R, shift = true), enabled = has, onClick = { showPhoto { photo.commit(photo.edits.rotateLeft()) } })
                    Item("Flip left to right", enabled = has, onClick = { showPhoto { photo.commit(photo.edits.flipHorizontally()) } })
                    Item("Flip top to bottom", enabled = has, onClick = { showPhoto { photo.commit(photo.edits.flipVertically()) } })
                    Separator()
                    Item("Add text", shortcut = key(Key.T), enabled = has, onClick = { showPhoto(photo::addText) })
                    Item("Add picture layer...", enabled = has, onClick = {
                        showPhoto { FileDialogs.openPhotos(frame, multiple = false, startDir = photo.file?.parentFile).firstOrNull()?.let(photo::addImageLayer) }
                    })
                    Item("Delete selected layer", enabled = has && photo.selectedLayer != null, onClick = { photo.selectedLayer?.let(photo::removeLayer) })
                    Separator()
                    Item("Undo all edits", enabled = has && !photo.edits.isIdentity, onClick = { showPhoto(photo::resetAll) })
                }
            }
            EditorCutTheme(mode = settings.themeMode) {
                if (confirmExit) {
                    DiscardDialog(
                        onDiscard = { convert.cancel(); quit() }, onKeep = { confirmExit = false },
                        text = when {
                            video.exporting -> "A video is being exported. Closing stops it and nothing is saved."
                            audio.saving -> "A sound file is being saved. Closing stops it and nothing is saved."
                            audio.batchRunning -> "Sound files are still being converted. Closing stops it (files already done are kept)."
                            convert.running -> "Photos are still being converted. Closing stops it (photos already done are kept)."
                            video.hasClips && !photo.hasUnsavedChanges -> "Your video timeline will be lost: saving video projects arrives in a later update."
                            else -> null
                        }
                    )
                }
                AppShell(
                    nav = nav,
                    photo = photo,
                    convert = convert,
                    video = video,
                    audio = audio,
                    audioTab = audioTab,
                    actions = AppActions(
                        openSound = ::openSound,
                        saveSound = ::saveSound,
                        addSoundBatch = { audio.addBatch(FileDialogs.openAudio(frame, startDir = audio.batch.lastOrNull()?.file?.absoluteFile?.parentFile, title = "Add sound files")) },
                        chooseSoundBatchOutput = { FileDialogs.chooseFolder(frame, "Save converted sound files to", audio.batchOutput?.parentFile)?.let(audio::chooseBatchOutput) },
                        importVideo = ::importVideo,
                        importMusic = ::importMusic,
                        exportVideo = ::exportVideo,
                        openPhoto = ::openPhoto,
                        savePhoto = { options ->
                            FileDialogs.savePhoto(frame, photo.suggestedSaveFile(options.format), options.format)?.let { photo.save(it, options) }
                        },
                        addConvertFiles = { convert.addFiles(FileDialogs.openPhotos(frame, multiple = true, startDir = convert.inputs.lastOrNull()?.parentFile)) },
                        addConvertFolder = { FileDialogs.chooseFolder(frame, "Choose a folder of photos", convert.inputs.lastOrNull()?.parentFile)?.let(convert::addFolder) },
                        chooseConvertOutput = { FileDialogs.chooseFolder(frame, "Save converted photos to", convert.outputDir?.parentFile)?.let(convert::chooseOutput) },
                        addPhotoLayer = {
                            FileDialogs.openPhotos(frame, multiple = false, startDir = photo.file?.parentFile).firstOrNull()?.let(photo::addImageLayer)
                        },
                        openFolder = { dir -> scope.launch(Dispatchers.IO) { runCatching { if (Desktop.isDesktopSupported()) Desktop.getDesktop().open(dir) } } }
                    ),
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

private val isMac = System.getProperty("os.name").lowercase().startsWith("mac")

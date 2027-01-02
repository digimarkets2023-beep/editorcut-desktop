package app.editorcut.desktop

import app.editorcut.desktop.documents.DocumentController
import app.editorcut.desktop.ui.documents.DocumentActions
import app.editorcut.desktop.core.documents.DocKind
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.start.ReducedMotion
import app.editorcut.desktop.ui.AppLook
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toComposeImageBitmap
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import app.editorcut.desktop.start.Opening
import app.editorcut.desktop.start.StartArchive
import app.editorcut.desktop.start.WarmUp
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.editorcut.desktop.core.media.ffmpeg.FfmpegChecker
import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus
import java.awt.Desktop
import java.awt.Dimension
import java.util.concurrent.atomic.AtomicReference

fun main(given: Array<String>) {
    val args = app.editorcut.desktop.core.media.process.CommandLine.repaired(given)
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
        val ai = AiEngine(ModelStore(File(System.getProperty("java.io.tmpdir"), "editorcut-self-check")))
        val aiVersion = try { ai.runtimeVersion.takeIf { ai.reportingIsOff } } catch (e: Throwable) { null }
        println("AI engine: " + (aiVersion?.let { "ready - ONNX Runtime $it, usage reporting off" } ?: "does not start"))
        // A real run on a small picture: proves that the model and its library work in the installed app.
        val aiWorks = aiVersion != null && try {
            val square = org.jetbrains.skia.Surface.makeRasterN32Premul(64, 64).apply { canvas.clear(0xFFFFFFFF.toInt()) }.makeImageSnapshot()
            AiEngine(ModelStore(File(System.getProperty("java.io.tmpdir"), "editorcut-self-check"))).use { it.removeBackground(square, app.editorcut.desktop.core.ai.AiModels.U2NETP) }.width == 64
        } catch (e: Throwable) { println("  $e"); false }
        println("AI remove background: " + if (aiWorks) "works" else "does not work")
        val pages = runCatching { app.editorcut.desktop.core.documents.Pdfium.isReady }.getOrDefault(false)
        println("PDF pages: " + if (pages) "ready - PDFium" else "PDFium does not start")
        val texts = app.editorcut.desktop.legal.LegalParts.all.flatMap { it.files }.distinct()
        val absent = texts.filter { app.editorcut.desktop.legal.LegalParts.read(it) == null }
        println("Licence texts: " + if (absent.isEmpty()) "all ${texts.size} there" else "missing: ${absent.joinToString()}")
        val project = args.firstOrNull { it.endsWith(".ecproj", ignoreCase = true) }
        if (project != null) println("Project file argument: " + if (File(project).isFile) "found" else "not found")
        kotlin.system.exitProcess(if (status is FfmpegStatus.Ready && aiWorks && pages && absent.isEmpty() && (project == null || File(project).isFile)) 0 else 1)
    }

    // `--prepare-start`: makes the "fast start" file now and says whether it is there (release checks).
    if ("--prepare-start" in args) {
        val made = StartArchive.appFolder()?.let { f -> ProcessHandle.current().info().command().orElse(null)?.let { StartArchive.make(f, File(it)) } } == true
        println("Fast start: " + when { StartArchive.inUse -> "in use"; made -> "made"; else -> "not made" })
        kotlin.system.exitProcess(if (StartArchive.inUse || made) 0 else 1)
    }

    // Read settings once before the window opens (tiny file, avoids a theme flash).
    val store = SettingsStore(AppDirs.configDir())
    val initial = store.load()
    WarmUp.start(initial.themeMode)
    app.editorcut.desktop.core.designsystem.i18n.Tr.use(initial.language)
    application {
        var settings by remember { mutableStateOf(initial) }
        val scope = rememberCoroutineScope()
        val saveLock = remember { Mutex() }
        val latest = remember { AtomicReference(initial) }
        val engine = remember { MediaEngine(scope, AppDirs.dataDir()) }
        // `--record-start`: used once while building, see StartArchive. Shows every screen, then ends.
        val recording = remember { "--record-start" in args }
        val ffmpegStatus by engine.ffmpeg.collectAsState()
        val openH264 by engine.openH264.collectAsState()
        val nav = remember { mutableStateOf(Destination.Home) }
        val ai = remember { AiEngine(ModelStore(File(AppDirs.dataDir(), "models"))) }
        val photo = remember { PhotoEditorController(scope, ai) }
        val convert = remember { ConvertController(scope) }
        val video = remember { app.editorcut.desktop.video.VideoEditorController(scope) { engine.openH264Library() } }
        val audio = remember { app.editorcut.desktop.audio.AudioEditorController(scope) }
        val projects = remember {
            app.editorcut.desktop.projects.ProjectsController(
                scope, video, app.editorcut.desktop.core.video.ProjectStore(AppDirs.dataDir()), AppDirs.dataDir()?.let { File(it, "project media") }
            )
        }
        val documents = remember { DocumentController(scope, AppDirs.dataDir()?.let { File(it, "document work") }) }
        LaunchedEffect(Unit) { projects.start() }
        // The video engine is checked when something needs it, or once the app has been open for a moment:
        // opening the window never waits for it.
        val needsEngine = nav.value != Destination.Home && nav.value != Destination.Photo && nav.value != Destination.Convert && nav.value != Destination.Documents
        LaunchedEffect(needsEngine) { if (!needsEngine) delay(3_000); engine.start() }
        LaunchedEffect(Unit) {
            if (recording) {
                delay(1_500)
                Destination.entries.drop(1).forEach { nav.value = it; delay(700) }
                nav.value = Destination.Home; delay(500)
                exitApplication()
            } else withContext(Dispatchers.IO) {
                delay(2_000)
                runCatching { ai.store.cleanUp() }
                runCatching { documents.cleanUp() }
                delay(3_000)
                runCatching { StartArchive.prepare() }
            }
        }
        // A project file given on the command line ("Open with") opens as soon as the app is ready.
        val startFile = remember { args.firstOrNull { it.endsWith(".ecproj", ignoreCase = true) }?.let { File(it).absoluteFile } }
        LaunchedEffect(Unit) { startFile?.let { f -> projects.open(f) { nav.value = Destination.Video } } }
        // macOS hands over a double-clicked project as an event, not as an argument.
        LaunchedEffect(Unit) {
            runCatching {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.APP_OPEN_FILE))
                    Desktop.getDesktop().setOpenFileHandler { e ->
                        val f = e.files.firstOrNull { it.extension.equals("ecproj", ignoreCase = true) }
                        if (f != null) scope.launch { projects.open(f) { nav.value = Destination.Video } }
                    }
            }
        }
        val audioTab = remember { mutableStateOf(0) }
        LaunchedEffect(ffmpegStatus) {
            val install = (ffmpegStatus as? FfmpegStatus.Ready)?.install
            video.setEngine(install)
            audio.setEngine(install)
        }
        fun unsavedWork() = photo.hasUnsavedChanges || documents.unsaved || documents.busy || convert.running || video.exporting || audio.saving || audio.batchRunning
        // Lets a stopped export delete its half-written file before the app ends.
        fun quit() { scope.launch { video.stopAndWait(); audio.stopAndWait(); documents.closeAll(); projects.close(); exitApplication() } }
        var confirmExit by remember { mutableStateOf(false) }
        // First the video project (with a Save button), then everything else that would be lost.
        fun askToQuit() {
            fun rest() { if (unsavedWork()) confirmExit = true else quit() }
            if (video.exporting) confirmExit = true else projects.guarded(::rest)
        }
        val windowState = rememberWindowState(
            size = DpSize(1280.dp, 820.dp),
            position = WindowPosition.PlatformDefault
        )

        // First the window with the logo, then the menus and Home behind it: something is on screen at once.
        var opened by remember { mutableStateOf(false) }
        Window(
            onCloseRequest = ::askToQuit,
            state = windowState,
            icon = appIcon,
            title = (projects.name?.let { n -> n + (if (projects.unsaved) " *" else "") + " - " } ?: "") + "EditorCut Desktop"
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
            projects.chooseSaveFile = { suggested -> FileDialogs.saveProject(frame, suggested) }
            fun openProject() {
                val f = FileDialogs.openProject(frame, startDir = projects.file?.parentFile ?: projects.recent.firstOrNull()?.let { File(it.path).parentFile }) ?: return
                projects.open(f) { nav.value = Destination.Video }
            }
            fun exportVideo() {
                FileDialogs.saveVideo(frame, video.suggestedExportFile(), video.exportSettings.format.extension)?.let(video::export)
            }
            fun showAudio(tab: Int, action: () -> Unit = {}) { nav.value = Destination.Audio; audioTab.value = tab; action() }
            fun openSound() {
                val f = FileDialogs.openAudio(frame, startDir = audio.file?.absoluteFile?.parentFile, title = tr("Open sound file"), multiple = false).firstOrNull() ?: return
                showAudio(0) { audio.open(f) }
            }
            fun saveSound() {
                if (!audio.hasFile) return
                FileDialogs.saveSound(frame, audio.suggestedSaveFile(), audio.settings.format.extension)?.let(audio::save)
            }
            fun openDocument() {
                val f = FileDialogs.openDocuments(frame, DocumentController.extensions, false, documents.file?.parentFile, tr("Open document")).firstOrNull() ?: return
                nav.value = Destination.Documents
                documents.requestOpen(f)
            }
            fun saveDocumentText() {
                FileDialogs.saveDocument(frame, documents.suggested(if (documents.doc?.kind == DocKind.Text) "txt" else "md"), tr("Save text"))?.let(documents::saveText)
            }
            fun key(k: Key, shift: Boolean = false) =
                if (isMac) KeyShortcut(k, meta = true, shift = shift) else KeyShortcut(k, ctrl = true, shift = shift)
            val has = photo.photo != null
            // Before the menus are made, and again for the same menus when the language is changed.
            remember(settings.language) { app.editorcut.desktop.ui.MenuFont.use(settings.language) }
            LaunchedEffect(settings.language) { app.editorcut.desktop.ui.MenuFont.refresh(window.jMenuBar) }
            if (opened) MenuBar {
                Menu(tr("File"), mnemonic = 'F') {
                    // Ctrl+O and Ctrl+S act on the editor that is showing.
                    val onVideo = nav.value == Destination.Video || nav.value == Destination.Projects
                    val free = projects.work == null
                    Item(tr("New video project"), shortcut = key(Key.N), enabled = free, onClick = { projects.new { nav.value = Destination.Video } })
                    Item(tr("Open video project..."), shortcut = if (onVideo) key(Key.O) else null, enabled = free, onClick = ::openProject)
                    Item(tr("Save video project"), shortcut = if (onVideo) key(Key.S) else null, enabled = free && projects.unsaved, onClick = { projects.save() })
                    Item(tr("Save video project as..."), enabled = free && video.hasClips, onClick = { projects.saveAs() })
                    Item(tr("Save a copy with all media..."), enabled = free && video.hasClips, onClick = projects::savePacked)
                    Separator()
                    val onDocument = nav.value == Destination.Documents
                    Item(tr("Open photo..."), shortcut = if (onVideo || onDocument) null else key(Key.O), onClick = ::openPhoto)
                    Item(tr("Save photo as..."), shortcut = if (onVideo || onDocument) null else key(Key.S), enabled = has, onClick = { showPhoto { photo.saveDialogOpen = true } })
                    Item(tr("Open document..."), shortcut = if (onDocument) key(Key.O) else null, onClick = ::openDocument)
                    Item(tr("Save document as..."), shortcut = if (onDocument) key(Key.S) else null, enabled = documents.doc != null && !documents.busy, onClick = { nav.value = Destination.Documents; if (documents.doc?.kind == DocKind.Pdf) documents.saveDialogOpen = true else saveDocumentText() })
                    Item(tr("Convert photos..."), onClick = { nav.value = Destination.Convert })
                    Separator()
                    Item(tr("Exit"), onClick = ::askToQuit)
                }
                Menu(tr("Edit"), mnemonic = 'E') {
                    // Undo and redo act on the editor that is showing.
                    val onVideo = nav.value == Destination.Video
                    val onAudio = nav.value == Destination.Audio
                    val onDocument = nav.value == Destination.Documents
                    val canUndo = when { onDocument -> documents.canUndo; onVideo -> video.canUndo && !video.locked; onAudio -> audio.canUndo; else -> photo.canUndo }
                    val canRedo = when { onDocument -> documents.canRedo; onVideo -> video.canRedo && !video.locked; onAudio -> audio.canRedo; else -> photo.canRedo }
                    fun undo() = when { onDocument -> documents.undo(); onVideo -> video.undo(); onAudio -> audio.undo(); else -> showPhoto(photo::undo) }
                    fun redo() = when { onDocument -> documents.redo(); onVideo -> video.redo(); onAudio -> audio.redo(); else -> showPhoto(photo::redo) }
                    Item(tr("Undo"), shortcut = key(Key.Z), enabled = canUndo, onClick = ::undo)
                    Item(tr("Redo"), shortcut = key(Key.Y), enabled = canRedo, onClick = ::redo)
                    Item(tr("Redo"), shortcut = key(Key.Z, shift = true), enabled = canRedo, onClick = ::redo)
                }
                Menu(tr("Video"), mnemonic = 'V') {
                    fun showVideo(action: () -> Unit) { nav.value = Destination.Video; action() }
                    val hasClips = video.hasClips && !video.locked
                    Item(tr("Add videos and photos..."), shortcut = key(Key.I), enabled = video.ffmpeg != null && !video.locked, onClick = { showVideo(::importVideo) })
                    Item(if (video.playing) tr("Pause") else tr("Play"), enabled = hasClips, onClick = { showVideo(video::togglePlay) })
                    Item(tr("Split at playhead"), shortcut = key(Key.B), enabled = hasClips, onClick = { showVideo(video::split) })
                    Item(tr("Duplicate clip"), enabled = hasClips && video.selected != null, onClick = { showVideo(video::duplicateSelected) })
                    Item(tr("Delete selected"), enabled = hasClips && (video.selected != null || video.transitionFor != null), onClick = { showVideo(video::deleteSelected) })
                    Separator()
                    Item(tr("Go to start"), enabled = hasClips, onClick = { showVideo(video::jumpToStart) })
                    Item(tr("Go to end"), enabled = hasClips, onClick = { showVideo(video::jumpToEnd) })
                    Separator()
                    Item(tr("Add text"), enabled = hasClips, onClick = { showVideo(video::addText) })
                    Item(tr("Add music or sound..."), shortcut = key(Key.M), enabled = hasClips && video.ffmpeg != null, onClick = { showVideo(::importMusic) })
                    Item(tr("Export video..."), shortcut = key(Key.E), enabled = hasClips && video.ffmpeg != null && !video.exporting, onClick = { showVideo(::exportVideo) })
                }
                Menu(tr("Audio"), mnemonic = 'A') {
                    Item(tr("Open sound file..."), shortcut = key(Key.O, shift = true), enabled = audio.ffmpeg != null, onClick = ::openSound)
                    Item(tr("Save sound as..."), shortcut = key(Key.S, shift = true), enabled = audio.hasFile && !audio.saving, onClick = { showAudio(0, ::saveSound) })
                    Item(if (audio.playing) tr("Pause") else tr("Play"), enabled = audio.hasFile, onClick = { showAudio(0, audio::togglePlay) })
                    Separator()
                    Item(tr("Convert many sound files..."), onClick = { showAudio(1) })
                }
                Menu(tr("Photo"), mnemonic = 'P') {
                    Item(if (photo.cropMode) tr("Done cropping") else tr("Crop"), shortcut = key(Key.K), enabled = has, onClick = { showPhoto(photo::toggleCrop) })
                    Item(tr("Rotate right"), shortcut = key(Key.R), enabled = has, onClick = { showPhoto { photo.commit(photo.edits.rotateRight()) } })
                    Item(tr("Rotate left"), shortcut = key(Key.R, shift = true), enabled = has, onClick = { showPhoto { photo.commit(photo.edits.rotateLeft()) } })
                    Item(tr("Flip left to right"), enabled = has, onClick = { showPhoto { photo.commit(photo.edits.flipHorizontally()) } })
                    Item(tr("Flip top to bottom"), enabled = has, onClick = { showPhoto { photo.commit(photo.edits.flipVertically()) } })
                    Separator()
                    Item(tr("Add text"), shortcut = key(Key.T), enabled = has, onClick = { showPhoto(photo::addText) })
                    Item(tr("Add picture layer..."), enabled = has, onClick = {
                        showPhoto { FileDialogs.openPhotos(frame, multiple = false, startDir = photo.file?.parentFile).firstOrNull()?.let(photo::addImageLayer) }
                    })
                    Item(tr("Delete selected layer"), enabled = has && photo.selectedLayer != null, onClick = { photo.selectedLayer?.let(photo::removeLayer) })
                    Separator()
                    Item(tr("Undo all edits"), enabled = has && !photo.edits.isIdentity, onClick = { showPhoto(photo::resetAll) })
                }
            }
            // "Reduce motion" may be changed while the app is open: ask again when the window comes back to the front.
            LaunchedEffect(Unit) {
                window.addWindowFocusListener(object : java.awt.event.WindowAdapter() {
                    override fun windowGainedFocus(e: java.awt.event.WindowEvent) { scope.launch(Dispatchers.IO) { ReducedMotion.refresh() } }
                })
            }
            AppLook(settings) { Opening(onShown = { opened = true }, motion = { settings.motion.isOn(ReducedMotion.isOn) }, mascot = settings.mascot) { EditorCutTheme(mode = settings.themeMode) {
                if (confirmExit) {
                    DiscardDialog(
                        onDiscard = {
                            confirmExit = false
                            // After stopping the export, the project itself may still need saving.
                            if (video.exporting) scope.launch { video.stopExport(); askToQuit() }
                            else { convert.cancel(); quit() }
                        }, onKeep = { confirmExit = false },
                        text = when {
                            video.exporting -> tr("A video is being exported. Closing stops it and no video file is made.")
                            audio.saving -> tr("A sound file is being saved. Closing stops it and nothing is saved.")
                            audio.batchRunning -> tr("Sound files are still being converted. Closing stops it (files already done are kept).")
                            convert.running -> tr("Photos are still being converted. Closing stops it (photos already done are kept).")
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
                    projects = projects,
                    documents = documents,
                    actions = AppActions(
                        documents = DocumentActions(
                            open = ::openDocument,
                            addPages = { documents.addPages(FileDialogs.openDocuments(frame, setOf("pdf") + PhotoFormat.readableExtensions, true, documents.file?.parentFile, tr("Add pages"))) },
                            addPicture = { FileDialogs.openPhotos(frame, multiple = false, startDir = documents.file?.parentFile).firstOrNull()?.let(documents::addPicture) },
                            savePdf = { o, parts -> FileDialogs.saveDocument(frame, documents.suggested("pdf"), tr("Save as PDF"))?.let { documents.savePdf(it, o, parts) } },
                            saveText = ::saveDocumentText,
                            exportText = { FileDialogs.saveDocument(frame, documents.suggested("pdf"), tr("Save as PDF"))?.let(documents::exportText) }
                        ),
                        openProject = ::openProject,
                        findMissing = { FileDialogs.chooseFolder(frame, tr("Look for the missing files in"), projects.file?.parentFile)?.let(projects::findMissing) },
                        openSound = ::openSound,
                        saveSound = ::saveSound,
                        addSoundBatch = { audio.addBatch(FileDialogs.openAudio(frame, startDir = audio.batch.lastOrNull()?.file?.absoluteFile?.parentFile, title = tr("Add sound files"))) },
                        chooseSoundBatchOutput = { FileDialogs.chooseFolder(frame, tr("Save converted sound files to"), audio.batchOutput?.parentFile)?.let(audio::chooseBatchOutput) },
                        importVideo = ::importVideo,
                        importMusic = ::importMusic,
                        exportVideo = ::exportVideo,
                        openPhoto = ::openPhoto,
                        savePhoto = { options ->
                            FileDialogs.savePhoto(frame, photo.suggestedSaveFile(options.format), options.format)?.let { photo.save(it, options) }
                        },
                        addConvertFiles = { convert.addFiles(FileDialogs.openPhotos(frame, multiple = true, startDir = convert.inputs.lastOrNull()?.parentFile)) },
                        addConvertFolder = { FileDialogs.chooseFolder(frame, tr("Choose a folder of photos"), convert.inputs.lastOrNull()?.parentFile)?.let(convert::addFolder) },
                        chooseConvertOutput = { FileDialogs.chooseFolder(frame, tr("Save converted photos to"), convert.outputDir?.parentFile)?.let(convert::chooseOutput) },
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
                        app.editorcut.desktop.core.designsystem.i18n.Tr.use(new.language)
                        latest.set(new)
                        // Disk work off the UI thread. Each save writes the newest settings,
                        // so the last change always wins even if saves finish out of order.
                        scope.launch(Dispatchers.IO) {
                            saveLock.withLock { runCatching { store.save(latest.get()) } }
                        }
                    }
                )
            } } }
        }
    }
}

internal val appIcon by lazy {
    val bytes = AppDirs::class.java.getResourceAsStream("/editorcut-icon.png")!!.use { it.readBytes() }
    androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(bytes).toComposeImageBitmap())
}

private val isMac = System.getProperty("os.name").lowercase().startsWith("mac")

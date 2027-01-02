package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.documents.DocumentController
import app.editorcut.desktop.ui.documents.DocumentActions
import app.editorcut.desktop.ui.documents.DocumentsScreen
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.graphicsLayer
import app.editorcut.desktop.core.designsystem.Motion
import app.editorcut.desktop.core.designsystem.isMotionOff
import app.editorcut.desktop.core.designsystem.mascot.CheersHost
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.automirrored.outlined.List
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.composed
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import app.editorcut.desktop.core.photo.SaveOptions
import app.editorcut.desktop.photo.ConvertController
import app.editorcut.desktop.photo.PhotoEditorController
import app.editorcut.desktop.ui.photo.ConvertScreen
import app.editorcut.desktop.ui.photo.PhotoEditorScreen
import java.io.File
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.editorcut.desktop.settings.AppSettings

enum class Destination(val label: String, val icon: ImageVector) {
    Home("Home", Icons.Outlined.Home),
    Photo("Photo", EcIcons.Photo),
    Video("Video", EcIcons.Movie),
    Audio("Audio", EcIcons.MusicNote),
    Documents("Documents", EcIcons.Document),
    Convert("Convert", EcIcons.Convert),
    Projects("Projects", Icons.AutoMirrored.Outlined.List),
    Settings("Settings", Icons.Outlined.Settings)
}

/** What the window does for the screens (native dialogs need the window). Tests use the no-op defaults. */
class AppActions(
    val openPhoto: () -> Unit = {},
    val savePhoto: (SaveOptions) -> Unit = {},
    val addConvertFiles: () -> Unit = {},
    val addConvertFolder: () -> Unit = {},
    val chooseConvertOutput: () -> Unit = {},
    val openFolder: (File) -> Unit = {},
    val addPhotoLayer: () -> Unit = {},
    val importVideo: () -> Unit = {},
    val importMusic: () -> Unit = {},
    val exportVideo: () -> Unit = {},
    val openSound: () -> Unit = {},
    val saveSound: () -> Unit = {},
    val addSoundBatch: () -> Unit = {},
    val chooseSoundBatchOutput: () -> Unit = {},
    val openProject: () -> Unit = {},
    val findMissing: () -> Unit = {},
    val documents: DocumentActions = DocumentActions()
)

/** Window layout: navigation rail on the left, the selected screen on the right. */
@Composable
fun AppShell(
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    engine: EngineUi = EngineUi(),
    nav: MutableState<Destination> = rememberSaveable { mutableStateOf(Destination.Home) },
    photo: PhotoEditorController = rememberCoroutineScope().let { s -> remember { PhotoEditorController(s) } },
    convert: ConvertController = rememberCoroutineScope().let { s -> remember { ConvertController(s) } },
    video: app.editorcut.desktop.video.VideoEditorController = rememberCoroutineScope().let { s -> remember { app.editorcut.desktop.video.VideoEditorController(s) } },
    audio: app.editorcut.desktop.audio.AudioEditorController = rememberCoroutineScope().let { s -> remember { app.editorcut.desktop.audio.AudioEditorController(s) } },
    projects: app.editorcut.desktop.projects.ProjectsController = rememberCoroutineScope().let { s ->
        remember { app.editorcut.desktop.projects.ProjectsController(s, video, app.editorcut.desktop.core.video.ProjectStore(null), null) }
    },
    documents: DocumentController = rememberCoroutineScope().let { s -> remember { DocumentController(s, null) } },
    audioTab: MutableState<Int> = rememberSaveable { mutableStateOf(0) },
    actions: AppActions = AppActions()
) {
    var destination by nav
    val photoDrop = Modifier.fileDrop { files ->
        files.firstOrNull()?.let { photo.requestOpen(it) } // a folder or bad file just shows a message
    }
    val convertDrop = Modifier.fileDrop { files -> convert.addFiles(files) }
    fun openProject(f: File) = projects.open(f) { destination = Destination.Video }
    // A project file opens; anything else is added to the timeline.
    fun projectIn(files: List<File>) = files.firstOrNull { it.extension.equals("ecproj", ignoreCase = true) }
    val videoDrop = Modifier.fileDrop { files -> projectIn(files)?.let(::openProject) ?: video.import(files.filter { it.isFile }) }
    val projectDrop = Modifier.fileDrop { files -> projectIn(files)?.let(::openProject) }
    ProjectDialogs(projects, onRestored = { destination = Destination.Video })
    val audioDrop = Modifier.fileDrop { files ->
        val f = files.filter { it.isFile }
        if (audioTab.value == 0) f.firstOrNull()?.let(audio::open) else audio.addBatch(f)
    }

    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxSize()) {
            NavigationRail(
                modifier = Modifier.fillMaxHeight(),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                header = {
                    BrandMark(Modifier.padding(top = 16.dp, bottom = 8.dp))
                }
            ) {
                Spacer(Modifier.height(8.dp))
                Destination.entries.forEach { d ->
                    NavigationRailItem(
                        selected = destination == d,
                        onClick = { destination = d },
                        icon = {
                            // The icon of the chosen screen grows a little.
                            val grow by animateFloatAsState(if (destination == d) 1.15f else 1f, Motion.quick(), label = "rail")
                            Icon(d.icon, contentDescription = null, Modifier.graphicsLayer { scaleX = grow; scaleY = grow })
                        },
                        label = { Text(tr(d.label)) }
                    )
                }
            }
            VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            val moving = !isMotionOff
            Box(Modifier.fillMaxSize()) {
                AnimatedContent(
                    targetState = destination,
                    transitionSpec = { Motion.screenChange(moving) }
                ) { d ->
                    when (d) {
                        Destination.Home -> HomeScreen(onOpen = { destination = it }, recent = projects.recent, onOpenRecent = { openProject(File(it.path)) },
                            aiPlan = photo.aiPlan,
                            onPlan = {
                                // The plan is made at once; it runs on the photo that is open, or on the one chosen now.
                                photo.aiPlan?.plan()
                                photo.panel = app.editorcut.desktop.photo.PanelTab.Ai
                                if (photo.photo != null) destination = Destination.Photo else actions.openPhoto()
                            })
                        Destination.Photo -> PhotoEditorScreen(photo, onOpen = actions.openPhoto, onSave = actions.savePhoto, dropTarget = photoDrop, onAddImageLayer = actions.addPhotoLayer)
                        Destination.Video -> app.editorcut.desktop.ui.video.VideoEditorScreen(
                            video, onImport = actions.importVideo, dropTarget = videoDrop,
                            onImportMusic = actions.importMusic, onExport = actions.exportVideo,
                            onShowFile = { f -> f.parentFile?.let(actions.openFolder) },
                            projects = projects, onFindMissing = actions.findMissing,
                            engineProblem = when (val f = engine.ffmpeg) {
                                null -> if (video.ffmpeg == null) tr("Checking the video engine...") else null
                                is app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus.Ready -> null
                                is app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus.Missing -> tr("FFmpeg is missing from this copy of the app. Please reinstall it.")
                                is app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus.Rejected -> tr("FFmpeg did not pass its check: {0}", f.reason)
                            }?.takeIf { video.ffmpeg == null }
                        )
                        Destination.Audio -> app.editorcut.desktop.ui.audio.AudioEditorScreen(
                            audio, onOpen = actions.openSound, onSave = actions.saveSound,
                            onAddBatch = actions.addSoundBatch, onChooseBatchOutput = actions.chooseSoundBatchOutput,
                            onShowFile = { f -> f.parentFile?.let(actions.openFolder) }, dropTarget = audioDrop,
                            engineProblem = when (val f = engine.ffmpeg) {
                                null -> tr("Checking the sound engine...")
                                is app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus.Ready -> null
                                is app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus.Missing -> tr("FFmpeg is missing from this copy of the app. Please reinstall it.")
                                is app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus.Rejected -> tr("FFmpeg did not pass its check: {0}", f.reason)
                            }?.takeIf { audio.ffmpeg == null },
                            tab = audioTab.value, onTab = { audioTab.value = it }
                        )
                        Destination.Documents -> DocumentsScreen(documents, actions.documents, Modifier.fileDrop { files -> dropDocuments(documents, files.filter { it.isFile }) })
                        Destination.Convert -> ConvertScreen(
                            convert, onAddFiles = actions.addConvertFiles, onAddFolder = actions.addConvertFolder,
                            onChooseOutput = actions.chooseConvertOutput, onOpenFolder = actions.openFolder, dropTarget = convertDrop
                        )
                        Destination.Projects -> ProjectsScreen(
                            projects, onNew = { projects.new { destination = Destination.Video } }, onOpen = actions.openProject,
                            onOpenRecent = { openProject(File(it.path)) }, dropTarget = projectDrop
                        )
                        Destination.Settings -> SettingsScreen(settings, onSettingsChange, engine, photo)
                    }
                }
                CheersHost(Modifier.align(Alignment.BottomEnd))
            }
        }
    }
}

@Composable
private fun BrandMark(modifier: Modifier = Modifier) {
    Box(modifier.width(56.dp)) {
        Text(
            "EC",
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = 12.dp)
        )
    }
}

/** One file opens; dropped on an open PDF, several files become more pages. */
private fun dropDocuments(c: DocumentController, files: List<File>) {
    if (files.size > 1 && c.doc?.kind == app.editorcut.desktop.core.documents.DocKind.Pdf) c.addPages(files) else files.firstOrNull()?.let(c::requestOpen)
}

/** Accepts files dragged in from the file manager. */
@OptIn(ExperimentalComposeUiApi::class)
fun Modifier.fileDrop(onFiles: (List<File>) -> Unit): Modifier = composed {
    val latest by rememberUpdatedState(onFiles)
    val target = remember {
        object : DragAndDropTarget {
            override fun onDrop(event: DragAndDropEvent): Boolean {
                val data = event.dragData()
                if (data !is DragData.FilesList) return false
                latest(FileDialogs.droppedFiles(data.readFiles()))
                return true
            }
        }
    }
    dragAndDropTarget(shouldStartDragAndDrop = { it.dragData() is DragData.FilesList }, target = target)
}

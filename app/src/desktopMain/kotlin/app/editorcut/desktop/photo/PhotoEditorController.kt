package app.editorcut.desktop.photo

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.editorcut.desktop.core.photo.CropAspect
import app.editorcut.desktop.core.photo.History
import app.editorcut.desktop.core.photo.Photo
import app.editorcut.desktop.core.photo.PhotoEdits
import app.editorcut.desktop.core.photo.PhotoException
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.core.photo.PhotoGeometry
import app.editorcut.desktop.core.photo.PhotoIo
import app.editorcut.desktop.core.photo.PhotoRenderer
import app.editorcut.desktop.core.photo.SaveOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * State of the photo editor. All heavy work (open, preview, save) runs off the UI thread;
 * the newest preview request always wins.
 */
class PhotoEditorController(private val scope: CoroutineScope) {
    var file by mutableStateOf<File?>(null)
        private set
    var photo by mutableStateOf<Photo?>(null)
        private set

    /** Edits shown now, including an unfinished drag. */
    var edits by mutableStateOf(PhotoEdits())
        private set
    private val history = History(PhotoEdits())
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    private var savedEdits = PhotoEdits()
    private var savedFile: File? = null

    var cropMode by mutableStateOf(false)
    var cropAspect by mutableStateOf(CropAspect.Free)

    var preview by mutableStateOf<ImageBitmap?>(null)
        private set
    /** "Opening...", "Saving..." while busy. */
    var busy by mutableStateOf<String?>(null)
        private set
    /** Last message for the user (error or done). */
    var message by mutableStateOf<String?>(null)

    var saveOptions by mutableStateOf(SaveOptions())

    /** The "Save as" dialog is open (also opened from the menu and Ctrl+S). */
    var saveDialogOpen by mutableStateOf(false)

    /** A photo waiting for "Discard changes?" before it replaces the current one. */
    var pendingOpen by mutableStateOf<File?>(null)

    val hasUnsavedChanges: Boolean get() = photo != null && edits != savedEdits

    private data class PreviewRequest(val photo: Photo, val edits: PhotoEdits, val wholeFrame: Boolean)
    private val requests = MutableStateFlow<PreviewRequest?>(null)

    init {
        scope.launch(Dispatchers.Default) {
            requests.collectLatest { r ->
                if (r == null) return@collectLatest
                val bmp = runCatching {
                    PhotoRenderer.render(r.photo.image, r.edits, maxSide = PREVIEW_SIDE, ignoreCrop = r.wholeFrame).toComposeImageBitmap()
                }.getOrNull()
                withContext(Dispatchers.Main) { if (photo === r.photo && bmp != null) preview = bmp }
            }
        }
    }

    private fun requestPreview() {
        val p = photo ?: return
        requests.value = PreviewRequest(p, edits, cropMode)
    }

    private var openJob: Job? = null

    /** Opens [target], first asking (via [pendingOpen]) if edits are unsaved. */
    fun requestOpen(target: File) {
        if (hasUnsavedChanges) pendingOpen = target else open(target)
    }

    fun confirmPendingOpen() {
        pendingOpen?.let { open(it) }
        pendingOpen = null
    }

    fun open(target: File) {
        openJob?.cancel()
        openJob = scope.launch {
            busy = "Opening ${target.name}..."
            message = null
            try {
                val p = withContext(Dispatchers.IO) { PhotoIo.read(target) }
                show(target, p)
            } catch (e: PhotoException) {
                message = e.message
            } catch (e: OutOfMemoryError) {
                message = "Not enough memory to open this photo."
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = "Can't open this file."
            } finally {
                busy = null
            }
        }
    }

    /** Shows an opened photo. [renderNow] draws the preview at once (tests). */
    internal fun show(target: File, p: Photo, renderNow: Boolean = false) {
        file = target
        photo = p
        preview = if (renderNow) PhotoRenderer.render(p.image, PhotoEdits(), maxSide = PREVIEW_SIDE).toComposeImageBitmap() else null
        history.reset(PhotoEdits())
        edits = PhotoEdits()
        savedEdits = edits
        savedFile = null
        cropMode = false
        cropAspect = CropAspect.Free
        saveOptions = saveOptions.copy(
            format = if (p.format.canWrite) p.format else PhotoFormat.Png,
            keepLocation = false
        )
        syncHistory()
        if (!renderNow) requestPreview()
    }

    /** Shows [value] now without adding an undo step (while dragging). */
    fun preview(value: PhotoEdits) {
        if (photo == null) return
        edits = value
        requestPreview()
    }

    /** Shows [value] and records it as one undo step. */
    fun commit(value: PhotoEdits = edits) {
        if (photo == null) return
        edits = value
        history.push(value)
        syncHistory()
        requestPreview()
    }

    fun undo() { history.undo()?.let { edits = it; syncHistory(); requestPreview() } }
    fun redo() { history.redo()?.let { edits = it; syncHistory(); requestPreview() } }

    fun toggleCrop() {
        if (photo == null) return
        if (cropMode) commit()
        cropMode = !cropMode
        requestPreview()
    }

    fun resetAll() = commit(PhotoEdits())

    private fun syncHistory() {
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    val outputSize: PhotoGeometry.Size?
        get() = photo?.let { PhotoGeometry.outputSize(it.width, it.height, edits) }

    /** Frame (rotated picture) size, used by the crop box maths. */
    val frameSize: PhotoGeometry.Size?
        get() = photo?.let { PhotoGeometry.frameSize(it.width, it.height, edits) }

    fun suggestedSaveFile(format: PhotoFormat): File {
        val src = savedFile ?: file ?: File(System.getProperty("user.home"), "photo")
        val base = if (savedFile != null) src.nameWithoutExtension else src.nameWithoutExtension + "-edited"
        return File(src.parentFile, "$base.${format.extension}")
    }

    fun save(target: File, options: SaveOptions, onDone: () -> Unit = {}) {
        val p = photo ?: return
        val e = edits
        scope.launch {
            busy = "Saving ${target.name}..."
            try {
                withContext(Dispatchers.Default) {
                    val img = if (e.isIdentity) p.image else PhotoRenderer.render(p.image, e)
                    val bytes = PhotoIo.encode(img, options, p.exif)
                    withContext(Dispatchers.IO) { PhotoIo.writeAtomically(target, bytes) }
                }
                savedEdits = e
                savedFile = target
                saveOptions = options
                message = "Saved ${target.name}"
                onDone()
            } catch (ex: OutOfMemoryError) {
                message = "Not enough memory to save this photo. Try a smaller size."
            } catch (ex: Exception) {
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                message = "Could not save: ${ex.message ?: ex.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    companion object {
        /** Longest side of the on-screen preview. */
        const val PREVIEW_SIDE = 2048
    }
}

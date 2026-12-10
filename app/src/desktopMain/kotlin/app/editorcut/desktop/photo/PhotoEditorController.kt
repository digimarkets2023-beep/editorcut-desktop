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
import app.editorcut.desktop.core.photo.ColorPipeline
import app.editorcut.desktop.core.photo.Looks
import app.editorcut.desktop.core.photo.Resize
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

    /** Which tool tab is shown on the right. */
    var panel by mutableStateOf(PanelTab.Crop)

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

    /** While true the preview shows the photo without colour changes ("hold to compare"). */
    var compare by mutableStateOf(false)
        private set

    /** Brightness spread of the current preview (256 bins), for the curves panel. */
    var histogram by mutableStateOf<IntArray?>(null)
        private set

    /** Small previews of every look on the current photo (by look id; "" = none). */
    var lookThumbs by mutableStateOf<Map<String, ImageBitmap>>(emptyMap())
        private set

    private data class PreviewRequest(val photo: Photo, val edits: PhotoEdits, val wholeFrame: Boolean, val compare: Boolean)
    private val requests = MutableStateFlow<PreviewRequest?>(null)
    private val thumbRequests = MutableStateFlow<Pair<Photo, PhotoEdits>?>(null)

    // The shaped (cropped, turned, sized) preview is kept, so moving a colour slider only redoes the colour pass.
    private var shapedKey: Triple<Photo, PhotoEdits, Boolean>? = null
    private var shaped: org.jetbrains.skia.Image? = null

    init {
        scope.launch(Dispatchers.Default) {
            requests.collectLatest { r ->
                if (r == null) return@collectLatest
                val result = runCatching {
                    val key = Triple(r.photo, r.edits.geometryOnly(), r.wholeFrame)
                    val cached = shaped
                    val base = if (key == shapedKey && cached != null) cached else {
                        dropShaped()
                        PhotoRenderer.render(r.photo.image, key.second, maxSide = PREVIEW_SIDE, ignoreCrop = r.wholeFrame)
                            .also { shaped = it; shapedKey = key }
                    }
                    // While cropping the whole frame is shown, so the vignette is left out (it follows the crop).
                    val coloured = if (r.compare) base else PhotoRenderer.render(base, r.edits.colorOnly(), skipVignette = r.wholeFrame)
                    try {
                        coloured.toComposeImageBitmap() to histogramOf(coloured)
                    } finally {
                        if (coloured !== base) coloured.close()
                    }
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    if (photo === r.photo && result != null) { preview = result.first; histogram = result.second }
                }
            }
        }
        scope.launch(Dispatchers.Default) {
            thumbRequests.collectLatest { req ->
                if (req == null) return@collectLatest
                val (p, shape) = req
                val small = runCatching { PhotoRenderer.render(p.image, shape, maxSide = THUMB_SIDE) }.getOrNull() ?: return@collectLatest
                val map = LinkedHashMap<String, ImageBitmap>()
                try {
                    map[""] = small.toComposeImageBitmap()
                    for (look in Looks.all) {
                        kotlinx.coroutines.yield() // stop early if the photo changes again
                        runCatching {
                            val img = PhotoRenderer.render(small, PhotoEdits(look = look.id))
                            try { img.toComposeImageBitmap() } finally { if (img !== small) img.close() }
                        }.getOrNull()?.let { map[look.id] = it }
                    }
                } finally {
                    if (small !== p.image) small.close()
                }
                withContext(Dispatchers.Main) { if (photo === p) lookThumbs = map }
            }
        }
    }

    private fun histogramOf(image: org.jetbrains.skia.Image): IntArray {
        // Measured on a small copy: fast, and plenty for a 256-bin chart.
        val w = minOf(256, image.width)
        val h = maxOf(1, image.height * w / image.width)
        val small = PhotoRenderer.render(image, PhotoEdits(resize = Resize.Exact(w, h)))
        try { return histogramOfSmall(small, w, h) } finally { if (small !== image) small.close() }
    }

    private fun histogramOfSmall(small: org.jetbrains.skia.Image, w: Int, h: Int): IntArray {
        val px = IntArray(w * h)
        val info = org.jetbrains.skia.ImageInfo(w, h, org.jetbrains.skia.ColorType.BGRA_8888, org.jetbrains.skia.ColorAlphaType.UNPREMUL, org.jetbrains.skia.ColorSpace.sRGB)
        val bmp = org.jetbrains.skia.Bitmap().apply { allocPixels(info) }
        try {
            if (!small.readPixels(bmp)) return IntArray(256)
            val b = bmp.readPixels(info, w * 4, 0, 0) ?: return IntArray(256)
            for (i in px.indices) {
                px[i] = ((b[i * 4 + 2].toInt() and 0xFF) shl 16) or ((b[i * 4 + 1].toInt() and 0xFF) shl 8) or (b[i * 4].toInt() and 0xFF)
            }
        } finally { bmp.close() }
        return ColorPipeline.histogram(px)
    }

    /** Frees the cached shaped preview. Only called from the preview coroutine. */
    private fun dropShaped() {
        val old = shaped
        val source = shapedKey?.first?.image
        shaped = null
        shapedKey = null
        if (old != null && old !== source) old.close()
    }

    private fun requestPreview() {
        val p = photo ?: return
        requests.value = PreviewRequest(p, edits, cropMode, compare)
        val shape = edits.geometryOnly()
        if (thumbRequests.value?.let { it.first !== p || it.second != shape } != false) thumbRequests.value = p to shape
    }

    /** Draws preview, histogram and filter thumbnails at once (screenshot tests). */
    internal fun renderAllNow() {
        val p = photo ?: return
        val img = PhotoRenderer.render(p.image, edits, maxSide = PREVIEW_SIDE, ignoreCrop = cropMode)
        preview = img.toComposeImageBitmap()
        histogram = histogramOf(img)
        val small = PhotoRenderer.render(p.image, edits.geometryOnly(), maxSide = THUMB_SIDE)
        lookThumbs = mapOf("" to small.toComposeImageBitmap()) +
            Looks.all.associate { it.id to PhotoRenderer.render(small, PhotoEdits(look = it.id)).toComposeImageBitmap() }
    }

    /** Shows the photo without colour changes while [on] (the "compare" button is held). */
    fun showOriginal(on: Boolean) {
        if (compare == on) return
        compare = on
        requestPreview()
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
        compare = false
        preview = if (renderNow) PhotoRenderer.render(p.image, PhotoEdits(), maxSide = PREVIEW_SIDE).toComposeImageBitmap() else null
        lookThumbs = emptyMap()
        histogram = null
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

    fun undo() { history.undo()?.let { compare = false; edits = it; syncHistory(); requestPreview() } }
    fun redo() { history.redo()?.let { compare = false; edits = it; syncHistory(); requestPreview() } }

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
                    val bytes = try { PhotoIo.encode(img, options, p.exif) } finally { if (img !== p.image) img.close() }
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
        /** Longest side of the filter thumbnails. */
        const val THUMB_SIDE = 160
    }
}

enum class PanelTab(val label: String) { Crop("Crop"), Adjust("Adjust"), Curves("Curves"), Filters("Filters") }

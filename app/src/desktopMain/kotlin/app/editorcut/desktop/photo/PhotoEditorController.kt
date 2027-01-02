package app.editorcut.desktop.photo

import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.mascot.Cheers
import app.editorcut.desktop.core.designsystem.mascot.CuttoMood
import app.editorcut.desktop.core.designsystem.i18n.tr
import kotlinx.coroutines.ensureActive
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
import app.editorcut.desktop.core.photo.LayerImage
import app.editorcut.desktop.core.ai.AiCancelledException
import app.editorcut.desktop.core.ai.AiEngine
import app.editorcut.desktop.core.ai.AiException
import app.editorcut.desktop.core.ai.AiModel
import app.editorcut.desktop.core.ai.AiModels
import app.editorcut.desktop.core.ai.AiTask
import app.editorcut.desktop.core.photo.ImageLayer
import app.editorcut.desktop.core.photo.Layer
import app.editorcut.desktop.core.photo.LayerFonts
import app.editorcut.desktop.core.photo.Layers
import app.editorcut.desktop.core.photo.TextLayer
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
class PhotoEditorController(
    private val scope: CoroutineScope,
    /** On-device AI (null in tests that do not need it). */
    val ai: AiEngine? = null
) {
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
    /** True while [busy] is a save. */
    var saving by mutableStateOf(false)
        private set
    private var busyJob: Job? = null

    /** Cancel on the progress card. Work that cannot be interrupted halfway ends unseen, and its result is dropped. */
    fun cancelBusy() { if (busy != null) { busyJob?.cancel(); message = tr("Stopped.") } }

    /** Grows with every finished change: the picture then dissolves into the next one (not while dragging). */
    var step by mutableStateOf(0)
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

    // The shaped (cropped, turned, sized) preview is kept, so moving a colour slider only redoes the colour pass,
    // and the coloured one too, so moving a layer only redraws the layers. Only used by the preview coroutine.
    private var shapedKey: Triple<Photo, PhotoEdits, Boolean>? = null
    private var shaped: org.jetbrains.skia.Image? = null
    private var colouredKey: Triple<Triple<Photo, PhotoEdits, Boolean>, PhotoEdits, Boolean>? = null
    private var coloured: org.jetbrains.skia.Image? = null

    /** Selected layer (its id), shown with handles on the picture. */
    var selectedLayer by mutableStateOf<Long?>(null)

    private var nextLayerId = 1L

    init {
        refreshModels()
        scope.launch(Dispatchers.Default) {
            requests.collectLatest { r ->
                if (r == null) return@collectLatest
                val result = runCatching {
                    val key = Triple(r.photo, r.edits.geometryOnly(), r.wholeFrame)
                    val cached = shaped
                    val base = if (key == shapedKey && cached != null) cached else {
                        dropCaches()
                        PhotoRenderer.render(r.photo.image, key.second, maxSide = PREVIEW_SIDE, ignoreCrop = r.wholeFrame)
                            .also { shaped = it; shapedKey = key }
                    }
                    val cKey = Triple(key, r.edits.colorOnly(), r.compare)
                    val cachedColour = coloured
                    var newHistogram: IntArray? = null
                    val colourImage = if (cKey == colouredKey && cachedColour != null) cachedColour else {
                        dropColoured()
                        // While cropping the whole frame is shown, so the vignette is left out (it follows the crop).
                        val img = if (r.compare) base else PhotoRenderer.render(base, cKey.second, skipVignette = r.wholeFrame)
                        coloured = img; colouredKey = cKey
                        newHistogram = histogramOf(img)
                        img
                    }
                    // Layers are hidden while cropping (they belong to the cropped picture).
                    val final = if (r.wholeFrame) colourImage else Layers.drawOn(colourImage, r.edits.layers)
                    try {
                        final.toComposeImageBitmap() to newHistogram
                    } finally {
                        if (final !== colourImage) final.close()
                    }
                }.getOrNull()
                withContext(Dispatchers.Main) {
                    if (photo === r.photo && result != null) {
                        preview = result.first
                        result.second?.let { histogram = it }
                    }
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

    /** Frees the cached coloured preview. Only called from the preview coroutine. */
    private fun dropColoured() {
        val old = coloured
        coloured = null
        colouredKey = null
        if (old != null && old !== shaped) old.close()
    }

    /** Frees both cached previews. Only called from the preview coroutine. */
    private fun dropCaches() {
        dropColoured()
        val old = shaped
        val source = shapedKey?.first?.image
        val base = shapedKey?.second?.base?.image
        shaped = null
        shapedKey = null
        if (old != null && old !== source && old !== base) old.close()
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
        val img = PhotoRenderer.render(p.image, edits, maxSide = PREVIEW_SIDE, ignoreCrop = cropMode, ignoreLayers = cropMode)
        preview = img.toComposeImageBitmap()
        histogram = histogramOf(PhotoRenderer.render(p.image, edits, maxSide = PREVIEW_SIDE, ignoreCrop = cropMode, ignoreLayers = true))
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
        aiCancel.set(true)
        openJob = scope.launch {
            busyJob = coroutineContext[Job]
            busy = tr("Opening {0}...", target.name)
            message = null
            try {
                val p = letGo(Dispatchers.IO, { it.image.close() }) { PhotoIo.read(target) }
                show(target, p)
            } catch (e: PhotoException) {
                message = trMessage(e.message)
            } catch (e: OutOfMemoryError) {
                message = tr("Not enough memory to open this photo.")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = tr("Can't open this file.")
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
        selectedLayer = null
        preview = if (renderNow) PhotoRenderer.render(p.image, PhotoEdits(), maxSide = PREVIEW_SIDE).toComposeImageBitmap() else null
        lookThumbs = emptyMap()
        histogram = null
        aiCancel.set(true) // an AI job for the previous photo is no longer needed
        history.reset(PhotoEdits())
        limitAiPictures()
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
        aiPlan?.photoChanged()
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
        step++
        limitAiPictures()
        syncHistory()
        requestPreview()
    }

    private var aiPictures = 0

    /**
     * AI results are full-size pictures kept for undo. At most [MAX_AI_PICTURES] are kept (the oldest
     * undo steps go first); dropped ones are freed by the garbage collector, which is nudged because
     * it cannot see how big these pictures are.
     */
    private fun limitAiPictures() {
        fun count() = history.values().mapNotNull { it.base?.image }.let { list ->
            java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Any, Boolean>()).apply { addAll(list) }.size
        }
        var n = count()
        while (n > MAX_AI_PICTURES && history.dropOldest()) n = count()
        if (n < aiPictures) scope.launch(Dispatchers.Default) { System.gc() }
        aiPictures = n
    }

    fun undo() { history.undo()?.let { compare = false; edits = it; step++; dropMissingSelection(); syncHistory(); requestPreview() } }
    fun redo() { history.redo()?.let { compare = false; edits = it; step++; dropMissingSelection(); syncHistory(); requestPreview() } }

    private fun dropMissingSelection() { if (layer(selectedLayer) == null) selectedLayer = null }

    fun toggleCrop() {
        if (photo == null) return
        if (cropMode) commit()
        cropMode = !cropMode
        requestPreview()
    }

    // ---- AI ----

    /** A running AI task: what it is and how far (0..1, null = unknown). */
    data class AiProgress(val label: String, val progress: Float?, val mood: CuttoMood = CuttoMood.Thinking, val counter: String? = null)

    var aiTask by mutableStateOf<AiProgress?>(null)
        private set

    /** Models that can be used now (built in, or downloaded and checked), by id. */
    var readyModels by mutableStateOf<Set<String>>(emptySet())
        private set

    /** Downloads in progress: model id to 0..1. */
    var downloads by mutableStateOf<Map<String, Float>>(emptyMap())
        private set

    private val aiCancel = java.util.concurrent.atomic.AtomicBoolean(false)
    private val downloadCancel = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicBoolean>()

    /** Checks which models are on disk (hashing happens off the screen thread). */
    fun refreshModels() {
        val engine = ai ?: return
        scope.launch {
            val ready = withContext(Dispatchers.IO) { AiModels.all.filter { runCatching { engine.store.isReady(it) }.getOrDefault(false) }.map { it.id }.toSet() }
            readyModels = ready
        }
    }

    fun downloadModel(m: AiModel) {
        val engine = ai ?: return
        if (m.id in downloads) return
        val flag = java.util.concurrent.atomic.AtomicBoolean(false)
        downloadCancel[m.id] = flag
        downloads = downloads + (m.id to 0f)
        scope.launch {
            try {
                var shown = 0f
                withContext(Dispatchers.IO) {
                    engine.store.download(m, progress = { p ->
                        if (p - shown >= 0.01f || p >= 1f) {
                            shown = p
                            scope.launch { if (m.id in downloads) downloads = downloads + (m.id to p) }
                        }
                    }, isCancelled = { flag.get() })
                }
                message = tr("{0} is ready.", tr(m.title))
            } catch (e: AiCancelledException) {
                message = tr("Download stopped.")
            } catch (e: AiException) {
                message = trMessage(e.message)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = tr("Could not download {0}.", tr(m.title))
            } finally {
                downloads = downloads - m.id
                downloadCancel.remove(m.id)
                refreshModels()
            }
        }
    }

    fun cancelDownload(m: AiModel) { downloadCancel[m.id]?.set(true) }

    fun deleteModel(m: AiModel) {
        val engine = ai ?: return
        scope.launch {
            if (aiTask != null) { message = tr("Wait for the AI tool to finish first."); return@launch }
            val ok = withContext(Dispatchers.IO) { engine.unload(m); engine.store.delete(m) }
            if (!ok) message = tr("Could not delete {0}. Close other programs using it and try again.", tr(m.title))
            refreshModels()
        }
    }

    fun cancelAi() = aiCancel.set(true)

    /** "Tell the AI what you want"; null when this build has no AI. */
    val aiPlan: AiPlan? = ai?.let { AiPlan(scope, this, it) }

    /** A run of several AI steps: progress and Cancel go through it, and it ends by itself when another photo is opened. */
    internal inner class AiRun(val job: Int, val photo: Photo) {
        val isCancelled: () -> Boolean = { aiCancel.get() || aiJob != job }
        private var shown = -1f

        fun progress(f: Float) {
            if (f - shown < 0.005f && f < 1f) return
            shown = f
            scope.launch { if (aiJob == job) aiTask = aiTask?.copy(progress = f.coerceIn(0f, 1f)) }
        }

        fun next(label: String, mood: CuttoMood, counter: String?) { if (aiJob == job) aiTask = aiTask?.copy(label = label, mood = mood, counter = counter) }
    }

    internal fun beginAi(label: String, mood: CuttoMood): AiRun? {
        val p = photo ?: return null
        if (aiTask != null || ai == null) return null
        if (cropMode) toggleCrop()
        aiCancel.set(false)
        message = null
        aiTask = AiProgress(label, null, mood)
        return AiRun(++aiJob, p)
    }

    internal fun endAi(run: AiRun) { if (aiJob == run.job) aiTask = null }

    internal fun sizeWith(e: PhotoEdits): PhotoGeometry.Size? = photo?.let { PhotoGeometry.outputSize(e.base?.image?.width ?: it.width, e.base?.image?.height ?: it.height, e) }

    /**
     * One AI step that makes a new picture, as its own undo step. Colour edits stay as edits on top, unless [withColour]: then
     * they are built in first (a new white background must stay white).
     */
    internal suspend fun replacePicture(
        run: AiRun, title: String, withColour: Boolean, work: (org.jetbrains.skia.Image) -> app.editorcut.desktop.core.ai.edit.StepResult
    ): app.editorcut.desktop.core.ai.edit.StepResult {
        val start = edits
        val result = withContext(Dispatchers.Default) {
            val shaped = PhotoRenderer.render(run.photo.image, if (withColour) start.copy(layers = emptyList()) else start.geometryOnly())
            try { work(shaped) } finally { if (shaped !== run.photo.image && shaped !== start.base?.image) shaped.close() }
        }
        val image = result.image ?: return result
        if (photo !== run.photo || run.isCancelled()) { image.close(); throw AiCancelledException() }
        if (edits != start) { image.close(); throw AiException(tr("The photo was changed while the AI tool was working, so nothing was applied. Try again.")) }
        val kept = if (withColour) start.copy(adjust = app.editorcut.desktop.core.photo.Adjustments.NONE, curves = app.editorcut.desktop.core.photo.Curves(), look = null, lookStrength = 1f) else start
        commit(kept.withBase(LayerImage(title, image)))
        return result
    }

    /** A see-through picture can only be saved in some formats: choose one. */
    internal fun keepSeeThrough() { if (!saveOptions.format.alpha) saveOptions = saveOptions.copy(format = PhotoFormat.Png) }

    private var aiJob = 0

    /** Removes the background of the picture as it looks now (shape edits are built in). */
    fun removeBackground(m: AiModel) = runAi(tr("Removing the background"), m, CuttoMood.Cutting) { engine, img, progress, cancelled ->
        progress(null)
        engine.removeBackground(img, m, cancelled)
    }

    /** Makes the picture [times] times bigger. */
    fun upscale(m: AiModel, times: Int) = runAi(tr("Making the photo {0}× bigger", times), m, CuttoMood.Painting) { engine, img, progress, cancelled ->
        engine.upscale(img, m, times, progress = { p -> progress(p) }, isCancelled = cancelled)
    }

    /** Size after upscaling the current picture, or null if it would be too big. */
    fun upscaledSize(times: Int): PhotoGeometry.Size? {
        val out = outputSize ?: return null
        return ai?.upscaledSize(out.width, out.height, times)?.let { (w, h) -> PhotoGeometry.Size(w, h) }
    }

    private fun runAi(
        label: String, m: AiModel, mood: CuttoMood,
        work: (AiEngine, org.jetbrains.skia.Image, (Float?) -> Unit, () -> Boolean) -> org.jetbrains.skia.Image
    ) {
        val engine = ai ?: return
        val p = photo ?: return
        if (aiTask != null) return
        if (cropMode) toggleCrop()
        val start = edits
        aiCancel.set(false)
        val job = ++aiJob
        aiTask = AiProgress(label, null, mood)
        var shown = -1f
        scope.launch {
            try {
                val result = withContext(Dispatchers.Default) {
                    // The picture as shaped now (crop, turns, size); colour and layers stay as edits on top.
                    val shaped = PhotoRenderer.render(p.image, start.geometryOnly())
                    try {
                        work(engine, shaped, { f ->
                            // Only real changes, and only for this job (a late update must not reach the next one).
                            if (f == null || f - shown >= 0.01f || f >= 1f) {
                                if (f != null) shown = f
                                scope.launch { if (aiJob == job) aiTask = aiTask?.copy(progress = f) }
                            }
                        }, { aiCancel.get() })
                    } finally {
                        if (shaped !== p.image) shaped.close()
                    }
                }
                if (photo !== p) { result.close(); return@launch }
                if (edits != start) {
                    result.close()
                    message = tr("The photo was changed while the AI tool was working, so nothing was applied. Try again.")
                    return@launch
                }
                commit(start.withBase(LayerImage(m.title, result)))
                if (m.task == AiTask.RemoveBackground && !saveOptions.format.alpha) {
                    saveOptions = saveOptions.copy(format = PhotoFormat.Png)
                    message = tr("Background removed. Save as PNG or WebP to keep it transparent.")
                } else {
                    message = tr("Done.")
                }
                Cheers.done(tr("Done."))
            } catch (e: AiCancelledException) {
                message = tr("Stopped.")
            } catch (e: AiException) {
                message = trMessage(e.message)
            } catch (e: OutOfMemoryError) {
                message = tr("Not enough memory for this. Try a smaller photo.")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = tr("The AI tool failed: {0}", e.message ?: e.javaClass.simpleName)
            } catch (e: LinkageError) { // a missing library must never end the whole app
                message = tr("The AI tool failed: {0}", e.javaClass.simpleName)
            } finally {
                aiTask = null
            }
        }
    }

    fun resetAll() {
        commit(PhotoEdits())
        selectedLayer = null
    }

    // ---- Layers ----

    val layers: List<Layer> get() = edits.layers

    fun layer(id: Long?): Layer? = id?.let { i -> edits.layers.firstOrNull { it.id == i } }

    private fun canAddLayer(): Boolean {
        if (edits.layers.size < Layers.MAX_LAYERS) return true
        message = tr("A photo can have up to {0} layers.", Layers.MAX_LAYERS)
        return false
    }

    /** Adds a text layer in the middle and selects it. */
    fun addText() {
        if (photo == null || !canAddLayer()) return
        if (cropMode) toggleCrop()
        val layer = TextLayer(nextLayerId++, font = LayerFonts.DEFAULT)
        commit(edits.copy(layers = edits.layers + layer))
        selectedLayer = layer.id
        panel = PanelTab.Layers
    }

    /** Adds [file] as a picture layer (shrunk if very large) and selects it. */
    fun addImageLayer(file: File) {
        if (photo == null || !canAddLayer()) return
        scope.launch {
            busyJob = coroutineContext[Job]
            busy = tr("Adding {0}...", file.name)
            try {
                val prepared = withContext(Dispatchers.IO) {
                    val p = PhotoIo.read(file)
                    val li = try {
                        withContext(Dispatchers.Default) { Layers.prepareImage(file.name, p.image) }
                    } catch (e: Throwable) {
                        p.image.close(); throw e
                    }
                    // A big picture is shrunk to a copy; free the full-size one now.
                    if (li.image !== p.image) p.image.close()
                    li
                }
                val used = edits.layers.filterIsInstance<ImageLayer>().map { it.image }.distinct()
                    .sumOf { it.image.width.toLong() * it.image.height }
                if (used + prepared.image.width.toLong() * prepared.image.height > Layers.MAX_IMAGE_PIXELS) {
                    prepared.image.close()
                    message = tr("Too many large pictures on this photo. Remove one or use a smaller picture.")
                    return@launch
                }
                if (photo == null || !canAddLayer()) { prepared.image.close(); return@launch }
                if (cropMode) toggleCrop()
                val layer = ImageLayer(nextLayerId++, prepared)
                commit(edits.copy(layers = edits.layers + layer))
                selectedLayer = layer.id
                panel = PanelTab.Layers
            } catch (ex: PhotoException) {
                message = trMessage(ex.message)
            } catch (ex: OutOfMemoryError) {
                message = tr("Not enough memory to add this picture.")
            } catch (ex: Exception) {
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                message = tr("Could not add {0}: {1}", file.name, ex.message ?: ex.javaClass.simpleName)
            } finally {
                busy = null
            }
        }
    }

    /** Changes layer [id]; [live] = while dragging (no undo step yet, call [commit] at the end). */
    fun updateLayer(id: Long, live: Boolean = false, change: (Layer) -> Layer) {
        val list = edits.layers
        val i = list.indexOfFirst { it.id == id }
        if (i < 0) return
        val updated = change(list[i]).sanitized()
        if (updated == list[i]) return
        val next = edits.copy(layers = list.toMutableList().also { it[i] = updated })
        if (live) preview(next) else commit(next)
    }

    fun removeLayer(id: Long) {
        commit(edits.copy(layers = edits.layers.filterNot { it.id == id }))
        if (selectedLayer == id) selectedLayer = null
    }

    /** Moves layer [id] one step towards the top ([up]) or bottom. */
    fun moveLayer(id: Long, up: Boolean) {
        val list = edits.layers.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = if (up) i + 1 else i - 1
        if (i < 0 || j !in list.indices) return
        list[i] = list[j].also { list[j] = list[i] }
        commit(edits.copy(layers = list))
    }

    /** Makes a copy of layer [id] just above it, a little offset. */
    fun duplicateLayer(id: Long) {
        val l = layer(id) ?: return
        if (!canAddLayer()) return
        val copy = when (l) {
            is TextLayer -> l.copy(id = nextLayerId++)
            is ImageLayer -> l.copy(id = nextLayerId++)
        }.with(x = l.x + 0.03f, y = l.y + 0.03f)
        val list = edits.layers.toMutableList()
        list.add(list.indexOf(l) + 1, copy)
        commit(edits.copy(layers = list))
        selectedLayer = copy.id
    }

    private fun syncHistory() {
        canUndo = history.canUndo
        canRedo = history.canRedo
    }

    val outputSize: PhotoGeometry.Size?
        get() = photo?.let { PhotoGeometry.outputSize(sourceWidth(it), sourceHeight(it), edits) }

    /** Frame (rotated picture) size, used by the crop box maths. */
    val frameSize: PhotoGeometry.Size?
        get() = photo?.let { PhotoGeometry.frameSize(sourceWidth(it), sourceHeight(it), edits) }

    // An AI result replaces the original picture (and may be bigger).
    private fun sourceWidth(p: Photo) = edits.base?.image?.width ?: p.width
    private fun sourceHeight(p: Photo) = edits.base?.image?.height ?: p.height

    fun suggestedSaveFile(format: PhotoFormat): File {
        val src = savedFile ?: file ?: File(System.getProperty("user.home"), "photo")
        val base = if (savedFile != null) src.nameWithoutExtension else src.nameWithoutExtension + "-edited"
        return File(src.parentFile, "$base.${format.extension}")
    }

    fun save(target: File, options: SaveOptions, onDone: () -> Unit = {}) {
        val p = photo ?: return
        val e = edits
        scope.launch {
            busyJob = coroutineContext[Job]
            saving = true
            busy = tr("Saving {0}...", target.name)
            try {
                letGo(Dispatchers.Default) {
                    val img = if (e.isIdentity) p.image else PhotoRenderer.render(p.image, e)
                    val bytes = try { PhotoIo.encode(img, options, p.exif) } finally { if (img !== p.image) img.close() }
                    ensureActive() // cancelled while drawing: nothing is written
                    PhotoIo.writeAtomically(target, bytes)
                }
                savedEdits = e
                savedFile = target
                saveOptions = options
                message = tr("Saved {0}", target.name)
                Cheers.done(tr("Saved {0}", target.name))
                onDone()
            } catch (ex: OutOfMemoryError) {
                message = tr("Not enough memory to save this photo. Try a smaller size.")
            } catch (ex: Exception) {
                if (ex is kotlinx.coroutines.CancellationException) throw ex
                message = tr("Could not save: {0}", ex.message ?: ex.javaClass.simpleName)
            } finally {
                saving = false
                busy = null
            }
        }
    }

    companion object {
        /** AI result pictures kept for undo (each can be hundreds of MB). */
        const val MAX_AI_PICTURES = 3
        /** Longest side of the on-screen preview. */
        const val PREVIEW_SIDE = 2048
        /** Longest side of the filter thumbnails. */
        const val THUMB_SIDE = 160
    }
}

enum class PanelTab(val label: String) { Crop("Crop"), Adjust("Adjust"), Curves("Curves"), Filters("Filters"), Layers("Layers"), Ai("AI") }

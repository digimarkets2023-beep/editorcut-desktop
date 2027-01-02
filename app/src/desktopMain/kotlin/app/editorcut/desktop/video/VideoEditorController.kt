package app.editorcut.desktop.video

import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.mascot.Cheers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import app.editorcut.desktop.core.media.probe.MediaInfo
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.photo.History
import app.editorcut.desktop.core.video.Aspect
import app.editorcut.desktop.core.video.Clip
import app.editorcut.desktop.core.video.ClipDecoder
import app.editorcut.desktop.core.video.ClipKind
import app.editorcut.desktop.core.video.RgbaFrame
import app.editorcut.desktop.core.video.Timeline
import app.editorcut.desktop.core.video.TimelinePlayer
import app.editorcut.desktop.core.video.US_PER_SECOND
import app.editorcut.desktop.core.video.VideoProject
import app.editorcut.desktop.core.video.ExportException
import app.editorcut.desktop.core.video.ExportFormat
import app.editorcut.desktop.core.video.ExportSettings
import app.editorcut.desktop.core.video.MusicItem
import app.editorcut.desktop.core.video.Transition
import app.editorcut.desktop.core.video.VideoExporter
import app.editorcut.desktop.core.video.VideoText
import app.editorcut.desktop.core.video.secondsToUs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * The video editor's state: the timeline (with undo), the selected clip, the playhead and the
 * preview picture. Decoding and playback run off the screen thread; state is changed on it.
 */
class VideoEditorController(
    private val scope: CoroutineScope,
    /** The user's OpenH264 download (Settings), used when the computer has no H.264 encoder. */
    private val openH264: () -> app.editorcut.desktop.core.video.OpenH264Library? = { null }
) {
    /** The bundled FFmpeg once it passed its start-up check; nothing works without it. */
    var ffmpeg by mutableStateOf<FfmpegInstall?>(null)
        private set

    private val history = History(VideoProject())
    var project by mutableStateOf(VideoProject())
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set

    var selected by mutableStateOf<Long?>(null)
    /** Playhead, in microseconds from the start of the video. */
    var positionUs by mutableStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    /** The picture under the playhead (or the one playing now). */
    var frame by mutableStateOf<ImageBitmap?>(null)
        private set
    /** Small pictures for the timeline, by clip id. */
    var strips by mutableStateOf<Map<Long, List<ImageBitmap>>>(emptyMap())
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    /** Pixels per second on the timeline. */
    var zoom by mutableStateOf(60f)

    val hasClips: Boolean get() = project.clips.isNotEmpty()
    /** Ids are unique across clips, texts and music, so [selected] says which kind too. */
    val selectedClip: Clip? get() = project.clip(selected)
    val selectedText: VideoText? get() = selected?.let { id -> project.texts.firstOrNull { it.id == id } }
    val selectedMusic: MusicItem? get() = selected?.let { id -> project.music.firstOrNull { it.id == id } }
    /** The clip whose transition (from the clip before it) is being edited, if any. */
    var transitionFor by mutableStateOf<Long?>(null)

    var exportSettings by mutableStateOf(ExportSettings())
    /** 0..1 while a video is being made, else null. */
    var exportProgress by mutableStateOf<Float?>(null)
        private set
    /** The last video made (for "Show in folder"). */
    var lastExport by mutableStateOf<File?>(null)
        private set
    private var exportJob: Job? = null

    private var player: TimelinePlayer? = null
    private var tickJob: Job? = null
    private val wanted = MutableStateFlow<Pair<VideoProject, Long>?>(null)
    private val stripKeys = HashMap<Long, Triple<String, Long, Long>>()
    private val stripLimit = Semaphore(2)
    private val stripJobs = HashMap<Long, Job>()

    init {
        // The first use of the sound system can take a second on some computers: do it now, quietly.
        scope.launch(Dispatchers.IO) { runCatching { app.editorcut.desktop.core.video.JavaSoundOutput.open()?.close() } }
        // Paused: show the picture under the playhead. Newest request wins; older ones are cancelled.
        scope.launch {
            wanted.collectLatest { req ->
                val (p, t) = req ?: return@collectLatest
                val install = ffmpeg ?: return@collectLatest
                val (i, offset) = p.at(t) ?: run { frame = null; return@collectLatest }
                val (bw, bh) = previewBox(p)
                val f = try {
                    val d = p.transitionUs(i)
                    if (d > 0 && offset < d) {
                        // In a transition: the blend of both clips, as it plays.
                        ClipDecoder(install).blendFrame(p.clips[i - 1], p.clips[i], d, p.clips[i].transition!!.kind, bw, bh, offset)
                    } else ClipDecoder(install).frame(p.clips[i], offset, bw, bh)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                if (f != null && !playing) frame = toBitmap(f)
            }
        }
    }

    fun setEngine(install: FfmpegInstall?) {
        if (install == ffmpeg) return
        ffmpeg = install
        refreshStrips()
        showFrame()
    }

    // ---------------------------------------------------------------- import

    private var importJob: Job? = null

    /** Stops adding files; nothing of that import is added. */
    fun cancelImport() {
        if (importJob?.isActive == true) busy = null // a job that never began cannot clear it itself
        importJob?.cancel()
        importJob = null
    }

    /** Adds videos and photos after the selected clip (or at the end). */
    fun import(files: List<File>) {
        val install = ffmpeg ?: run { message = tr("The video engine is not ready yet."); return }
        if (files.isEmpty() || locked) return
        pause()
        busy = if (files.size == 1) tr("Adding {0}...", files[0].name) else tr("Adding {0} files...", files.size)
        importJob = scope.launch {
            val skipped = mutableListOf<String>()
            val clips = mutableListOf<Clip>()
            try {
                val probe = MediaProbe(install)
                for (f in files.take(Timeline.MAX_CLIPS)) {
                    val clip = try {
                        if (!f.isFile || !Timeline.isSafeLocalPath(f.absolutePath)) null else clipFrom(f, probe.probe(f))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                    if (clip == null) skipped += f.name else clips += clip
                }
            } finally {
                busy = null
            }
            if (clips.isNotEmpty()) {
                val at = selected?.let { project.indexOf(it) + 1 }?.takeIf { it > 0 } ?: project.clips.size
                val before = project
                commit(Timeline.add(project, clips, at))
                val added = project.clips.filter { c -> before.clip(c.id) == null }
                added.firstOrNull()?.let { selected = it.id; seek(project.startOf(project.indexOf(it.id))) }
            }
            message = when {
                skipped.isEmpty() -> null
                clips.isEmpty() -> tr("Could not add {0}: not a video or photo this app can read.", skipped.joinToString())
                else -> tr("Skipped {0} (not a video or photo this app can read).", skipped.joinToString())
            }
        }
    }

    internal fun clipFrom(f: File, info: MediaInfo): Clip? {
        if (VideoExporter.isListFormat(info)) return null // a playlist would read other files
        val v = info.video.firstOrNull() ?: return null // sound-only files arrive with music in stage 8
        if (v.displayWidth <= 0 || v.displayHeight <= 0) return null
        val still = info.container.endsWith("_pipe") || info.container == "image2" ||
            (!info.hasAudio && (info.durationSeconds ?: 0.0) <= 0.05)
        return if (still) {
            Clip(0, f.absolutePath, ClipKind.Photo, Timeline.MAX_PHOTO_US, 0, Timeline.PHOTO_US, v.displayWidth, v.displayHeight, false)
        } else {
            val d = secondsToUs(info.durationSeconds ?: v.durationSeconds ?: 0.0)
            if (d < Timeline.MIN_CLIP_US) return null
            Clip(0, f.absolutePath, ClipKind.Video, d, 0, d, v.displayWidth, v.displayHeight, info.hasAudio, v.fps)
        }
    }

    // ---------------------------------------------------------------- editing

    /** Shows [value] without an undo step (while dragging). */
    fun preview(value: VideoProject) {
        if (locked) return
        project = value
        afterChange(live = true)
    }

    /** Shows [value] and records it as one undo step. */
    fun commit(value: VideoProject = project) {
        if (locked) return
        project = value
        history.push(value)
        sync()
        afterChange()
    }

    fun undo() { if (locked) return; history.undo()?.let { project = it; sync(); afterChange() } }
    fun redo() { if (locked) return; history.redo()?.let { project = it; sync(); afterChange() } }

    private fun sync() {
        canUndo = history.canUndo
        canRedo = history.canRedo
        if (project.clip(selected) == null && selectedText == null && selectedMusic == null) selected = null
        transitionFor?.let { id -> if (project.indexOf(id) <= 0) transitionFor = null }
    }

    /** True while a project file is opened or saved: changes wait, so none can get lost. */
    var locked by mutableStateOf(false)

    /** Called after every change of the project (for the recovery copy). */
    var onChanged: () -> Unit = {}

    /** Shows another project from its start, with nothing to undo. */
    fun load(value: VideoProject) {
        pause()
        cancelImport() // files still being added belong to the project before
        stripJobs.values.forEach { it.cancel() }
        stripJobs.clear(); stripKeys.clear()
        strips = emptyMap()
        frame = null
        selected = null
        transitionFor = null
        positionUs = 0
        lastExport = null
        message = null
        history.reset(value)
        project = value
        sync()
        afterChange()
    }

    private var restartJob: Job? = null

    /**
     * [live]: a drag or slider still moving. Then timeline pictures wait for the final value and a
     * playing preview restarts only once the value rests for a moment (not on every mouse move).
     */
    private fun afterChange(live: Boolean = false) {
        onChanged()
        positionUs = positionUs.coerceIn(0, project.durationUs)
        if (!live) refreshStrips()
        restartJob?.cancel()
        if (!playing) { showFrame(); return }
        if (!live) { restartPlayback(); return }
        playerPositionNow()
        stopPlayer()
        restartJob = scope.launch { delay(200); if (playing) restartPlayback() }
    }

    /** Keeps the playhead where the running preview is, before it is replaced. */
    private fun playerPositionNow() { player?.let { positionUs = it.clockUs().coerceIn(0, project.durationUs) } }

    fun split() {
        if (locked) return
        val p = Timeline.split(project, positionUs)
        if (p == project) { message = tr("Move the playhead inside a clip, a little away from its ends, to split it."); return }
        commit(p)
        // The part after the cut is selected, so pressing Delete removes the end.
        p.at(positionUs)?.let { (i, _) -> selected = p.clips[i].id }
    }

    fun deleteSelected() {
        if (locked) return
        transitionFor?.let { setTransition(it, null); transitionFor = null; return }
        val id = selected ?: return
        when {
            selectedText != null -> commit(Timeline.removeText(project, id))
            selectedMusic != null -> commit(Timeline.removeMusic(project, id))
            else -> commit(Timeline.remove(project, id))
        }
        selected = null
    }

    /** Selects a clip, text or music piece (and stops editing a transition). */
    fun select(id: Long?) { selected = id; transitionFor = null }

    // ---------------------------------------------------------------- transitions

    fun setTransition(clipId: Long, t: Transition?, live: Boolean = false) {
        val p = Timeline.setTransition(project, clipId, t)
        if (live) preview(p) else commit(p)
    }

    fun setAllTransitions(t: Transition?) = commit(Timeline.setAllTransitions(project, t))

    fun editTransition(clipId: Long) { pause(); selected = null; transitionFor = clipId }

    // ---------------------------------------------------------------- texts

    fun addText() {
        if (!hasClips || locked) return
        pause()
        val (p, id) = Timeline.addText(project, positionUs)
        if (id < 0) { message = tr("A video can have up to {0} texts.", Timeline.MAX_TEXTS); return }
        commit(p)
        select(id)
    }

    fun updateText(id: Long, live: Boolean = false, change: (VideoText) -> VideoText) {
        val p = Timeline.updateText(project, id, change)
        if (live) preview(p) else commit(p)
    }

    /** Texts showing at [t], with how visible each is (fades). */
    fun textsAt(t: Long): List<Pair<VideoText, Float>> =
        project.texts.mapNotNull { x -> x.alphaAt(t).takeIf { it > 0f && t < project.durationUs }?.let { x to it } }

    // ---------------------------------------------------------------- music

    /** Adds sound files (music, voice, or the sound of a video) to the music track at the playhead. */
    fun importMusic(files: List<File>) {
        val install = ffmpeg ?: run { message = tr("The video engine is not ready yet."); return }
        if (files.isEmpty() || !hasClips || locked) return
        pause()
        busy = if (files.size == 1) tr("Adding {0}...", files[0].name) else tr("Adding {0} files...", files.size)
        importJob = scope.launch {
            val skipped = mutableListOf<String>()
            val items = mutableListOf<MusicItem>()
            try {
                val probe = MediaProbe(install)
                for (f in files.take(Timeline.MAX_MUSIC)) {
                    val info = try { if (f.isFile && Timeline.isSafeLocalPath(f.absolutePath)) probe.probe(f) else null } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                    val d = secondsToUs(info?.audio?.firstOrNull()?.durationSeconds ?: info?.durationSeconds ?: 0.0)
                    if (info == null || !info.hasAudio || d < Timeline.MIN_ITEM_US) skipped += f.name
                    else items += MusicItem(0, f.absolutePath, d)
                }
            } finally {
                busy = null
            }
            if (items.isNotEmpty()) {
                val before = project
                val p = Timeline.addMusic(project, items, positionUs)
                if (p.music.size == before.music.size) message = tr("A video can have up to {0} music pieces.", Timeline.MAX_MUSIC)
                else { commit(p); select(p.music.last().id) }
            }
            if (skipped.isNotEmpty()) message = tr("Skipped {0} (no sound this app can read).", skipped.joinToString())
        }
    }

    fun updateMusic(id: Long, live: Boolean = false, change: (MusicItem) -> MusicItem) {
        val p = Timeline.updateMusic(project, id, change)
        if (live) preview(p) else commit(p)
    }

    // ---------------------------------------------------------------- export

    val exporting: Boolean get() = exportProgress != null

    /** A file name to suggest: the first clip's name, in its folder. */
    fun suggestedExportFile(): File {
        val first = project.clips.firstOrNull()?.let { File(it.path) }
        val dir = first?.parentFile ?: File(System.getProperty("user.home"))
        val base = first?.nameWithoutExtension?.let { tr("{0} edited", it) } ?: tr("EditorCut video")
        return File(dir, "$base.${exportSettings.format.extension}")
    }

    /** Makes the video file [out] with [exportSettings]. Editing waits until it is done. */
    fun export(out: File) {
        val install = ffmpeg ?: run { message = tr("The video engine is not ready yet."); return }
        if (!hasClips || exporting || locked) return
        pause()
        val settings = exportSettings.sanitized()
        val p = project
        exportProgress = 0f
        lastExport = null
        exportJob = scope.launch {
            try {
                val exporter = VideoExporter(install, openH264 = openH264)
                val (w, h) = settings.frameSize(p)
                val encoder = exporter.findEncoder(settings, w, h) ?: throw ExportException(
                    if (settings.format == ExportFormat.Mp4) tr("This computer has no H.264 (MP4) encoder that the app can use at {0} x {1}. Download OpenH264 in Settings, or choose WebM.", w, h)
                    else tr("The WebM encoder did not start.")
                )
                exporter.export(p, settings, encoder, out) { f -> scope.launch { if (exportProgress != null) exportProgress = f } }
                lastExport = out
                message = tr("Saved {0}", out.name)
                Cheers.done(tr("Saved {0}", out.name))
            } catch (e: CancellationException) {
                message = tr("Export stopped. Nothing was saved.")
                throw e
            } catch (e: ExportException) {
                message = e.message?.let { m -> trMessage(m) } ?: tr("The video could not be made.")
            } catch (e: Exception) {
                // Other errors can name folders (with the user's name): show a fixed text.
                message = tr("The video could not be saved there. Try another folder.")
            } finally {
                exportProgress = null
                exportJob = null
            }
        }
    }

    fun cancelExport() { exportJob?.cancel() }

    /** Stops the export and waits (briefly) until its half-written file is deleted; editing goes on. */
    suspend fun stopExport() {
        val job = exportJob ?: return
        job.cancel()
        kotlinx.coroutines.withTimeoutOrNull(3000) { job.join() }
    }

    fun duplicateSelected() { selected?.let { commit(Timeline.duplicate(project, it)) } }

    fun move(id: Long, to: Int, live: Boolean = false) {
        val p = Timeline.move(project, id, to)
        if (live) preview(p) else commit(p)
    }

    fun trim(id: Long, inUs: Long, outUs: Long, live: Boolean = false) {
        val p = Timeline.trim(project, id, inUs, outUs)
        if (live) preview(p) else commit(p)
    }

    fun setPhotoDuration(id: Long, us: Long, live: Boolean = false) {
        val p = Timeline.setPhotoDuration(project, id, us)
        if (live) preview(p) else commit(p)
    }

    fun setVolume(id: Long, v: Float, live: Boolean = false) {
        val p = Timeline.setVolume(project, id, v)
        if (live) preview(p) else commit(p)
    }

    fun setMuted(id: Long, muted: Boolean) = commit(Timeline.setMuted(project, id, muted))

    fun setAspect(a: Aspect) = commit(Timeline.setAspect(project, a))

    fun clearAll() {
        pause()
        commit(VideoProject(aspect = project.aspect, nextId = project.nextId))
        selected = null
        transitionFor = null
        positionUs = 0
    }

    // ---------------------------------------------------------------- playhead and playback

    fun seek(t: Long) {
        positionUs = t.coerceIn(0, project.durationUs)
        if (playing) restartPlayback() else showFrame()
    }

    /** One picture forward or back (1/30 s). */
    fun step(frames: Int) { pause(); seek(positionUs + frames * US_PER_SECOND / 30) }

    fun jumpToStart() = seek(0)
    fun jumpToEnd() = seek(project.durationUs)

    /** Moves the playhead to the previous / next cut between clips. */
    fun jumpCut(forward: Boolean) {
        val edges = (0..project.clips.size).map(project::startOf)
        val t = if (forward) edges.firstOrNull { it > positionUs + 1000 } ?: project.durationUs
        else edges.lastOrNull { it < positionUs - 1000 } ?: 0L
        seek(t)
    }

    fun togglePlay() = if (playing) pause() else play()

    fun play() {
        if (playing || !hasClips || ffmpeg == null) return
        if (positionUs >= project.durationUs - 50_000) positionUs = 0
        playing = true
        restartPlayback()
        tickJob?.cancel()
        tickJob = scope.launch {
            while (playing) {
                player?.let { positionUs = it.clockUs() }
                delay(33)
            }
        }
    }

    fun pause() {
        if (!playing) return
        player?.let { positionUs = it.clockUs() }
        playing = false
        tickJob?.cancel()
        stopPlayer()
        showFrame()
    }

    private val pendingFrame = AtomicReference<RgbaFrame?>(null)
    private val framePosted = AtomicBoolean(false)

    private fun restartPlayback() {
        stopPlayer()
        val install = ffmpeg ?: return
        val p = project
        val (bw, bh) = previewBox(p)
        lateinit var me: TimelinePlayer
        me = TimelinePlayer(
            ClipDecoder(install), p, positionUs, bw, bh,
            onFrame = { f ->
                // Only the newest picture is handed to the screen; it is converted off the screen thread.
                pendingFrame.set(f)
                if (framePosted.compareAndSet(false, true)) scope.launch {
                    framePosted.set(false)
                    val next = pendingFrame.getAndSet(null) ?: return@launch
                    val bmp = withContext(Dispatchers.Default) { toBitmap(next) }
                    if (player === me && playing) frame = bmp
                }
            },
            onEnd = { scope.launch { if (player === me) { pause(); positionUs = project.durationUs; showFrame() } } },
            onError = { msg -> scope.launch { if (player === me) { message = msg; pause() } } }
        )
        player = me
        // Starting FFmpeg and the sound card can take a moment: not on the screen thread.
        scope.launch(Dispatchers.IO) { if (player === me) me.start() }
    }

    private fun stopPlayer() {
        val old = player ?: return
        player = null
        scope.launch(Dispatchers.IO) { old.stop() }
    }

    private fun showFrame() { wanted.value = project to positionUs }

    /** Stops everything at once (on quit): FFmpeg programs are killed, nothing is waited for. */
    /** Stops everything and waits (briefly) until a half-written export is deleted. */
    suspend fun stopAndWait() {
        val job = exportJob
        dispose()
        if (job != null) kotlinx.coroutines.withTimeoutOrNull(3000) { job.join() }
    }

    fun dispose() {
        cancelImport()
        exportJob?.cancel()
        playing = false
        tickJob?.cancel()
        restartJob?.cancel()
        player?.signalStop()
        player = null
        stripJobs.values.forEach { it.cancel() }
        stripJobs.clear()
    }

    // ---------------------------------------------------------------- timeline pictures

    private fun refreshStrips() {
        val install = ffmpeg ?: return
        val live = project.clips.associateBy { it.id }
        strips = strips.filterKeys { it in live }
        stripKeys.keys.retainAll(live.keys)
        // Clips that are gone: stop making their pictures.
        stripJobs.keys.filter { it !in live }.forEach { stripJobs.remove(it)?.cancel() }
        for (c in project.clips) {
            val key = Triple(c.path, c.inUs, c.outUs)
            if (stripKeys[c.id] == key) continue
            stripKeys[c.id] = key
            stripJobs.remove(c.id)?.cancel() // the clip changed: the old pictures are not wanted
            stripJobs[c.id] = scope.launch {
                val frames = try {
                    stripLimit.withPermit { ClipDecoder(install).strip(c, STRIP_COUNT, STRIP_HEIGHT) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    emptyList()
                }
                if (stripKeys[c.id] != key) return@launch
                val bitmaps = withContext(Dispatchers.Default) { frames.map(::toBitmap) }
                strips = strips + (c.id to bitmaps)
            }
        }
    }

    companion object {
        const val STRIP_COUNT = 8
        const val STRIP_HEIGHT = 54

        /** The preview picture size: the video's shape, at most 960 x 540. */
        fun previewBox(p: VideoProject): Pair<Int, Int> {
            val (w, h) = p.frameSize()
            return ClipDecoder.fit(w, h, 960, 540)
        }

        /** One copy into Skia's memory; the frame's own bytes can be dropped straight after. */
        fun toBitmap(f: RgbaFrame): ImageBitmap =
            org.jetbrains.skia.Image.makeRaster(ImageInfo(f.width, f.height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), f.bytes, f.width * 4)
                .toComposeImageBitmap()
    }
}

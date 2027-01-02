package app.editorcut.desktop.projects

import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.video.ClipKind
import app.editorcut.desktop.core.video.ExportException
import app.editorcut.desktop.core.video.ProjectException
import app.editorcut.desktop.core.video.ProjectFiles
import app.editorcut.desktop.core.video.ProjectStore
import app.editorcut.desktop.core.video.RecentProject
import app.editorcut.desktop.core.video.SoundEdit
import app.editorcut.desktop.core.video.Timeline
import app.editorcut.desktop.core.video.VideoExporter
import app.editorcut.desktop.core.video.VideoProject
import app.editorcut.desktop.core.video.secondsToUs
import app.editorcut.desktop.video.VideoEditorController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The video project as a file: new, open, save, a packed copy, recent projects, and a recovery
 * copy of unsaved work. The editing itself is in [VideoEditorController].
 */
class ProjectsController(
    private val scope: CoroutineScope,
    val video: VideoEditorController,
    private val store: ProjectStore,
    /** Where packed media goes when the project's own folder cannot be written. */
    private val mediaDir: File?,
    /** How long the project must rest before the recovery copy is written. */
    private val autosaveMs: Long = 2000
) {
    /** The file "Save" writes to; null until the project was saved. */
    var file by mutableStateOf<File?>(null)
        private set
    /** The name shown for the project, also for one that has no file yet. */
    var name by mutableStateOf<String?>(null)
        private set
    private var saved by mutableStateOf<VideoProject?>(VideoProject())
    var recent by mutableStateOf<List<RecentProject>>(emptyList())
        private set
    /** Long work on a project file, with a Stop button. */
    var work by mutableStateOf<Work?>(null)
        private set
    /** An action waiting for the answer to "Save your changes first?". */
    var pending by mutableStateOf<(() -> Unit)?>(null)
        private set
    /** Work left by a run of the app that ended unexpectedly. */
    var lost by mutableStateOf<File?>(null)
        private set
    private var missingPaths by mutableStateOf<Set<String>>(emptySet())
    /** Shown in the video editor's status bar (one place for all messages). */
    var message: String?
        get() = video.message
        set(v) { video.message = v }

    data class Work(val title: String, val progress: Float? = null)

    /** Asks where to save (the window's dialog); null = the user cancelled. */
    var chooseSaveFile: (suggested: File) -> File? = { null }

    private var job: Job? = null
    private var autosave: Job? = null

    /** True if closing or opening another project would lose something. */
    val unsaved: Boolean get() = video.project.let { p -> p != saved && !(isEmpty(p) && file == null) }
    private fun isEmpty(p: VideoProject) = p.clips.isEmpty() && p.texts.isEmpty() && p.music.isEmpty()

    /** Files the project uses that were not found. */
    val missing: List<String> get() = if (missingPaths.isEmpty()) emptyList() else
        (video.project.clips.map { it.path } + video.project.music.map { it.path }).distinct().filter { it in missingPaths }

    init { video.onChanged = ::scheduleAutosave }

    /** Reads the recent list and looks for lost work. Call once at start. */
    fun start() {
        scope.launch {
            recent = store.recent()
            lost = store.lost().firstOrNull()
        }
    }

    // ---------------------------------------------------------------- the question before losing work

    /** Runs [action] now, or after the user decided what happens to unsaved changes. */
    fun guarded(action: () -> Unit) {
        if (work != null) { message = tr("Wait until the current work is finished."); return }
        if (pending != null) { message = tr("Answer the open question first."); return }
        if (video.exporting) { message = tr("Wait until the video is exported, or stop it first."); return }
        // Files still being added are changes too.
        if (unsaved || video.busy != null) pending = action else action()
    }

    fun pendingSave() {
        val action = pending ?: return
        pending = null
        save { action() }
    }

    fun pendingDiscard() {
        val action = pending ?: return
        pending = null
        action()
    }

    fun pendingCancel() { pending = null }

    // ---------------------------------------------------------------- new, open

    fun new(onDone: () -> Unit = {}) = guarded {
        show(VideoProject(), null, null, VideoProject(), emptySet())
        suggestedDir = null
        onDone()
    }

    private fun show(p: VideoProject, file: File?, name: String?, saved: VideoProject?, missing: Set<String>) {
        this.file = file
        this.name = name
        this.saved = saved
        missingPaths = missing
        message = null
        video.load(p)
    }

    fun open(f: File, onOpened: () -> Unit = {}) = guarded {
        video.cancelImport()
        run(tr("Opening {0}", f.name)) {
            val o = ProjectFiles.open(f, mediaDir) { p -> progress(p) }
            // A packed copy stays as it is: saving asks for a new place.
            val packed = o.unpackedTo != null
            show(o.project, if (packed) null else f.absoluteFile, f.nameWithoutExtension, o.project, o.missing.toSet())
            suggestedDir = f.absoluteFile.parentFile
            recent = store.addRecent(f, o.project)
            if (packed) message = tr("The media was unpacked to the folder \"{0}\".", o.unpackedTo!!.name)
            onOpened
        }
    }

    private var suggestedDir: File? = null

    // ---------------------------------------------------------------- save

    private fun suggested(suffix: String = ""): File {
        val first = video.project.clips.firstOrNull()?.let { File(it.path) }
        val dir = file?.parentFile ?: suggestedDir ?: first?.parentFile ?: File(System.getProperty("user.home"))
        val base = name ?: first?.nameWithoutExtension ?: tr("My video")
        val plain = File(dir, "$base$suffix.${ProjectFiles.EXTENSION}")
        // Do not offer to replace a packed copy with a file that has no media in it.
        return if (file == null && plain.exists()) File(dir, "$base$suffix (2).${ProjectFiles.EXTENSION}") else plain
    }

    fun save(onSaved: () -> Unit = {}) {
        val f = file
        if (f == null) saveAs(onSaved) else saveTo(f, onSaved)
    }

    fun saveAs(onSaved: () -> Unit = {}) {
        if (work != null) return
        saveTo(chooseSaveFile(suggested()) ?: return, onSaved)
    }

    private fun saveTo(f: File, onSaved: () -> Unit) {
        if (video.busy != null) { message = tr(BUSY); return }
        val p = video.project
        run(tr("Saving {0}", f.name)) {
            ProjectFiles.save(p, f)
            file = f.absoluteFile
            name = f.nameWithoutExtension
            saved = p
            autosave?.cancel()
            store.forget()
            recent = store.addRecent(f, p)
            message = tr("Saved {0}", f.name)
            onSaved
        }
    }

    /** A copy with all media inside, for another computer. The open project is not affected. */
    fun savePacked() {
        if (work != null || !video.hasClips) return
        if (video.busy != null) { message = tr(BUSY); return }
        missing.firstOrNull()?.let { message = tr("A file is missing: {0}", ProjectFiles.fileName(it)); return }
        val f = chooseSaveFile(suggested(" with media")) ?: return
        if (f.absoluteFile == file) { message = tr("Choose a different name: this is the open project."); return }
        val p = video.project
        val install = video.ffmpeg ?: run { message = tr("The video engine is not ready yet."); return }
        run(tr("Packing {0}", f.name)) {
            // Only media goes into a copy that is meant to be given away: a project from someone else
            // could name a private file of this computer.
            val probe = MediaProbe(install)
            for (path in (p.clips.map { it.path } + p.music.map { it.path }).distinct()) {
                if (!Timeline.isSafeLocalPath(path) || !File(path).isFile) throw ProjectException("A file is missing: ${ProjectFiles.fileName(path)}")
                val info = try { probe.probe(File(path)) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                if (info == null || !(info.hasVideo || info.hasAudio)) throw ProjectException(tr("{0} is not a video, photo or sound, so no copy was made.", ProjectFiles.fileName(path)))
            }
            ProjectFiles.pack(p, f) { x -> progress(x) }
            message = tr("Saved {0} with all its media", f.name)
            null
        }
    }

    private fun progress(p: Float) { scope.launch { work = work?.copy(progress = p) } }

    /** Runs [block]; the action it returns (if any) follows once this work is over, so it may start new work. */
    private fun run(title: String, block: suspend () -> (() -> Unit)?) {
        if (work != null) return
        work = Work(title)
        video.locked = true
        job = scope.launch {
            var then: (() -> Unit)? = null
            try {
                then = block()
            } catch (e: CancellationException) {
                message = tr("Stopped.")
                throw e
            } catch (e: ProjectException) {
                message = trMessage(e.message)
            } catch (e: ExportException) {
                message = trMessage(e.message)
            } catch (e: Exception) {
                // Other errors can name folders: show a fixed text.
                message = tr("The project file could not be read or written there.")
            } finally {
                work = null
                job = null
                video.locked = false
                then?.invoke()
            }
        }
    }

    fun stopWork() { job?.cancel() }

    fun removeRecent(r: RecentProject) { scope.launch { recent = store.removeRecent(r.path) } }

    // ---------------------------------------------------------------- missing files

    /** Looks in [folder] (and the folders in it) for the missing files, by name. */
    fun findMissing(folder: File) {
        val install = video.ffmpeg ?: return
        val wanted = missing
        if (wanted.isEmpty()) return
        if (video.busy != null) { message = tr(BUSY); return }
        if (!Timeline.isSafeLocalPath(folder.absolutePath)) { message = tr("Choose a folder on this computer."); return }
        run(tr("Looking for the missing files")) {
            val byName = wanted.groupBy { ProjectFiles.fileName(it).lowercase() }
            val candidates = withContext(Dispatchers.IO) {
                val ctx = kotlin.coroutines.coroutineContext
                folder.walkTopDown().maxDepth(8).onEnter { ctx.ensureActive(); true }.take(200_000)
                    .filter { it.name.lowercase() in byName && it.isFile }.groupBy { it.name.lowercase() }
            }
            val probe = MediaProbe(install)
            var p = video.project
            val found = HashSet<String>()
            val taken = HashSet<File>()
            for ((key, paths) in byName) {
                // Several missing files with one name (day1/clip.mp4, day2/clip.mp4): the folders decide.
                val pairs = paths.flatMap { path -> candidates[key].orEmpty().map { f -> Triple(path, f, sameEnd(path, f.path)) } }
                    .filter { paths.size == 1 || it.third >= 2 }.sortedByDescending { it.third }.take(50)
                for ((path, f, _) in pairs) {
                    if (path in found || f in taken) continue
                    val info = try { probe.probe(f) } catch (e: CancellationException) { throw e } catch (e: Exception) { null } ?: continue
                    p = relink(p, path, f, info) ?: continue
                    found += path
                    taken += f
                }
            }
            val done = {
                // Undo brings the old paths back; they are then still known as missing.
                if (found.isNotEmpty()) video.commit(p)
                message = when (found.size) {
                    0 -> tr("None of the missing files are in that folder.")
                    wanted.size -> tr("All missing files were found.")
                    else -> tr("Found {0} of {1} missing files.", found.size, wanted.size)
                }
            }
            done
        }
    }

    /** How many names at the end of both paths are the same (1 = only the file name). */
    private fun sameEnd(a: String, b: String): Int {
        fun parts(s: String) = s.lowercase().split('/', '\\').asReversed()
        return parts(a).zip(parts(b)).takeWhile { (x, y) -> x == y }.size
    }

    /** [p] with [path] replaced by [f]; null if [f] is a different kind of file or too short for the parts used. */
    private fun relink(p: VideoProject, path: String, f: File, info: app.editorcut.desktop.core.media.probe.MediaInfo): VideoProject? {
        val new = video.clipFrom(f, info)
        val sound = secondsToUs(info.audio.firstOrNull()?.durationSeconds ?: info.durationSeconds ?: 0.0)
        val slack = 100_000L // lengths may be read a little differently
        val clips = p.clips.map { c ->
            if (c.path != path) return@map c
            if (new == null || new.kind != c.kind) return null
            if (c.kind == ClipKind.Photo) c.copy(path = f.absolutePath, width = new.width, height = new.height)
            else if (c.outUs > new.sourceDurationUs + slack) return null
            else c.copy(path = f.absolutePath, width = new.width, height = new.height, hasAudio = new.hasAudio, fps = new.fps, sourceDurationUs = new.sourceDurationUs)
        }
        val music = p.music.map { m ->
            if (m.path != path) return@map m
            if (sound < SoundEdit.MIN_US || VideoExporter.isListFormat(info) || m.outUs > sound + slack) return null
            m.copy(path = f.absolutePath, sourceDurationUs = sound)
        }
        return Timeline.sanitized(p.copy(clips = clips, music = music))
    }

    // ---------------------------------------------------------------- recovery

    private fun scheduleAutosave() {
        autosave?.cancel()
        autosave = scope.launch {
            delay(autosaveMs)
            if (unsaved) store.keep(video.project, file) else store.forget()
        }
    }

    /** Opens the lost work as unsaved changes of the project it belongs to. */
    fun restoreLost(onOpened: () -> Unit = {}) = guarded {
        val f = lost ?: return@guarded
        run(tr("Restoring your work")) {
            val o = ProjectFiles.open(f, mediaDir)
            // If the project was saved again after this copy was made, Save must not replace it.
            val home = o.original?.takeIf { it.isFile && it.lastModified() <= f.lastModified() }
            show(o.project, home, home?.nameWithoutExtension ?: o.original?.let { it.nameWithoutExtension + " restored" } ?: tr("Restored video"), null, o.missing.toSet())
            lost = null
            // The old copy goes only once the new one is on the disk.
            if (store.keep(o.project, home)) store.deleteLost(f)
            message = tr("Your work is back. Save it to keep it.")
            onOpened
        }
    }

    fun deleteLost() {
        val f = lost ?: return
        lost = null
        scope.launch { store.deleteLost(f) }
    }

    /** Not now: asked again at the next start. */
    fun postponeLost() { lost = null }

    private companion object { const val BUSY = "Wait until the files are added." }

    /** The app closes on purpose: nothing is left to recover. */
    suspend fun close() {
        autosave?.cancel()
        val j = job
        j?.cancel()
        kotlinx.coroutines.withTimeoutOrNull(3000) { j?.join() }
        store.close()
    }
}

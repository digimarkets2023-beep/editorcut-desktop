package app.editorcut.desktop.audio

import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.mascot.Cheers
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.photo.BatchConverter
import app.editorcut.desktop.core.photo.History
import app.editorcut.desktop.core.video.ExportException
import app.editorcut.desktop.core.video.SoundEdit
import app.editorcut.desktop.core.video.SoundFormat
import app.editorcut.desktop.core.video.SoundPlayer
import app.editorcut.desktop.core.video.SoundSettings
import app.editorcut.desktop.core.video.SoundTools
import app.editorcut.desktop.core.video.Timeline
import app.editorcut.desktop.core.video.VideoExporter
import app.editorcut.desktop.core.video.secondsToUs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What the open sound file is, for the header line. */
data class SoundInfo(val name: String, val codec: String, val sampleRate: Int, val channels: Int, val durationUs: Long)

/** One file in "Convert many". */
data class BatchItem(val file: File, val status: Status = Status.Waiting, val note: String = "") {
    enum class Status { Waiting, Working, Done, Failed }
}

/**
 * The audio screen: one sound file to trim, level, fade and save (any format FFmpeg reads,
 * including the sound of a video), and a list of files to convert in one go.
 */
class AudioEditorController(private val scope: CoroutineScope) {
    var ffmpeg by mutableStateOf<FfmpegInstall?>(null)
        private set
    private var tools: SoundTools? = null

    var file by mutableStateOf<File?>(null)
        private set
    var info by mutableStateOf<SoundInfo?>(null)
        private set
    private val history = History<SoundEdit?>(null)
    var edit by mutableStateOf<SoundEdit?>(null)
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    /** The loudest point per part of the whole file (0..1); null while it is being read. */
    var peaks by mutableStateOf<FloatArray?>(null)
        private set
    var settings by mutableStateOf(SoundSettings())
    /** Playhead, inside the kept part. */
    var positionUs by mutableStateOf(0L)
        private set
    var playing by mutableStateOf(false)
        private set
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    var saveProgress by mutableStateOf<Float?>(null)
        private set
    var lastSaved by mutableStateOf<File?>(null)
        private set

    val batch = mutableStateListOf<BatchItem>()
    var batchOutput by mutableStateOf<File?>(null)
        private set
    private var batchOutputChosen = false
    var batchRunning by mutableStateOf(false)
        private set

    private var openJob: Job? = null
    private var waveJob: Job? = null
    private var saveJob: Job? = null
    private var batchJob: Job? = null
    private var player: SoundPlayer? = null
    private var tick: Job? = null

    val saving: Boolean get() = saveJob?.isActive == true
    val hasFile: Boolean get() = edit != null

    fun setEngine(install: FfmpegInstall?) {
        if (install == ffmpeg) return
        ffmpeg = install
        tools = install?.let { SoundTools(it) }
    }

    // ---------------------------------------------------------------- open

    /** Opens [f] (a sound file, or a video for its sound). */
    fun open(f: File) {
        val t = tools ?: run { message = tr("The sound engine is not ready yet."); return }
        val install = ffmpeg ?: return
        if (saving) { message = tr("Wait until the file is saved."); return }
        pause()
        openJob?.cancel()
        openJob = scope.launch {
            busy = tr("Opening {0}...", f.name)
            try {
                val probed = withContext(Dispatchers.IO) {
                    if (!Timeline.isSafeLocalPath(f.absolutePath) || !f.isFile) null
                    else runCatching { MediaProbe(install).probe(f) }.getOrNull()?.takeIf { !VideoExporter.isListFormat(it) }
                }
                val a = probed?.audio?.firstOrNull()
                val d = secondsToUs(a?.durationSeconds ?: probed?.durationSeconds ?: 0.0)
                if (probed == null || a == null || d < SoundEdit.MIN_US) {
                    message = tr("{0} has no sound this app can read.", f.name)
                    return@launch
                }
                val e = SoundEdit(f.absolutePath, d, channels = a.channels.coerceAtLeast(1)).sanitized()
                file = f
                info = SoundInfo(f.name, a.codec, a.sampleRate, a.channels, d)
                history.reset(e)
                edit = e
                positionUs = 0
                lastSaved = null
                message = null
                syncHistory()
                // Saving as the same type as the file is the usual wish.
                SoundFormat.forExtension(f.extension)?.let { settings = settings.copy(format = it) }
                peaks = null
                waveJob?.cancel()
                waveJob = scope.launch {
                    peaks = try { t.waveform(e.path, e.sourceDurationUs, WAVE_BUCKETS) } catch (x: CancellationException) { throw x } catch (x: Exception) { FloatArray(WAVE_BUCKETS) }
                }
            } finally {
                busy = null
            }
        }
    }

    fun close() {
        pause()
        openJob?.cancel(); waveJob?.cancel()
        file = null; info = null; edit = null; peaks = null; positionUs = 0
        history.reset(null); syncHistory()
    }

    // ---------------------------------------------------------------- edit

    /** Changes the edit. [live] changes (a slider or handle being dragged) are not undo steps. */
    fun update(live: Boolean = false, change: (SoundEdit) -> SoundEdit) {
        val e = edit ?: return
        val n = change(e).sanitized()
        val wasPlaying = playing
        if (wasPlaying) pause()
        edit = n
        positionUs = positionUs.coerceIn(0, n.durationUs)
        if (!live) {
            history.push(n)
            syncHistory()
        }
        if (wasPlaying && !live) play()
    }

    /** Ends a live change: records it as one undo step. */
    fun commitLive() {
        val e = edit ?: return
        if (history.push(e)) syncHistory()
    }

    fun undo() { history.undo()?.let { edit = it; positionUs = positionUs.coerceIn(0, it.durationUs) }; syncHistory() }
    fun redo() { history.redo()?.let { edit = it; positionUs = positionUs.coerceIn(0, it.durationUs) }; syncHistory() }

    private fun syncHistory() { canUndo = history.canUndo && edit != null; canRedo = history.canRedo && edit != null }

    /** Keeps from the playhead on. */
    fun startAtPlayhead() = update { it.copy(inUs = it.inUs + positionUs) }.also { positionUs = 0 }

    /** Keeps up to the playhead. */
    fun endAtPlayhead() = update { it.copy(outUs = it.inUs + positionUs) }

    /** Keeps the whole file again. */
    fun keepAll() = update { it.copy(inUs = 0, outUs = it.sourceDurationUs) }

    // ---------------------------------------------------------------- play

    fun togglePlay() { if (playing) pause() else play() }

    fun play() {
        val t = tools ?: return
        val e = edit ?: return
        if (playing) return
        if (positionUs >= e.durationUs - 50_000) positionUs = 0
        lateinit var p0: SoundPlayer
        val p = SoundPlayer(t, e, positionUs,
            onEnd = { scope.launch { if (player === p0) { player = null; playing = false; tick?.cancel(); positionUs = e.durationUs } } },
            onError = { m -> scope.launch { message = m; pause() } })
        p0 = p
        player = p
        playing = true
        scope.launch(Dispatchers.IO) { p.start() }
        tick?.cancel()
        tick = scope.launch {
            while (isActive && player === p) {
                positionUs = p.clockUs()
                delay(30)
            }
        }
    }

    fun pause() {
        val p = player ?: run { playing = false; return }
        player = null
        positionUs = p.clockUs()
        p.signalStop()
        playing = false
        tick?.cancel()
    }

    /** Moves the playhead to [fileUs] (time in the whole file). */
    fun seekFile(fileUs: Long) {
        val e = edit ?: return
        val wasPlaying = playing
        if (wasPlaying) pause()
        positionUs = (fileUs - e.inUs).coerceIn(0, e.durationUs)
        if (wasPlaying) play()
    }

    fun seek(us: Long) { val e = edit ?: return; seekFile(e.inUs + us) }

    // ---------------------------------------------------------------- save

    fun suggestedSaveFile(): File {
        val f = file ?: File(System.getProperty("user.home"), "sound")
        return File(f.absoluteFile.parentFile, "${f.nameWithoutExtension} edited.${settings.format.extension}")
    }

    fun save(out: File) {
        val t = tools ?: return
        val e = edit ?: return
        if (saving) return
        pause()
        val s = settings.sanitized()
        saveProgress = 0f
        lastSaved = null
        saveJob = scope.launch {
            try {
                t.export(e, s, out) { f -> scope.launch { if (saveProgress != null) saveProgress = f } }
                lastSaved = out
                message = tr("Saved {0}", out.name)
                Cheers.done(tr("Saved {0}", out.name))
            } catch (x: CancellationException) {
                message = tr("Saving stopped. Nothing was saved.")
                throw x
            } catch (x: ExportException) {
                message = x.message?.let { m -> trMessage(m) } ?: tr("The sound file could not be made.")
            } catch (x: Exception) {
                message = tr("The sound file could not be saved there. Try another folder.")
            } finally {
                saveProgress = null
                saveJob = null
            }
        }
    }

    fun cancelOpen() { openJob?.cancel() }

    fun cancelSave() { saveJob?.cancel() }

    // ---------------------------------------------------------------- convert many

    fun addBatch(files: List<File>) {
        if (batchRunning) return
        val known = batch.map { it.file.absoluteFile }.toHashSet()
        val fresh = files.filter { Timeline.isSafeLocalPath(it.absolutePath) && it.isFile && known.add(it.absoluteFile) }
        fresh.take((MAX_BATCH - batch.size).coerceAtLeast(0)).forEach { batch += BatchItem(it) }
        if (fresh.size > 0 && batch.size >= MAX_BATCH) message = tr("Up to {0} files at a time.", MAX_BATCH)
        if (!batchOutputChosen) batchOutput = batch.firstOrNull()?.file?.absoluteFile?.parentFile?.let { File(it, "converted") }
    }

    fun removeBatch(item: BatchItem) { if (!batchRunning) batch.remove(item) }

    fun clearBatch() { if (!batchRunning) { batch.clear(); if (!batchOutputChosen) batchOutput = null } }

    fun chooseBatchOutput(dir: File) {
        if (batchRunning) return
        if (!Timeline.isSafeLocalPath(dir.absolutePath)) { message = tr("Choose a folder on this computer."); return }
        batchOutput = dir
        batchOutputChosen = true
    }

    /** Converts every waiting or failed file with [settings] into [batchOutput]. */
    fun startBatch() {
        val t = tools ?: run { message = tr("The sound engine is not ready yet."); return }
        val install = ffmpeg ?: return
        val out = batchOutput ?: run { message = tr("Choose where to save the files."); return }
        if (batchRunning || batch.isEmpty()) return
        if (!Timeline.isSafeLocalPath(out.absolutePath)) { message = tr("Choose a folder on this computer."); return }
        val s = settings.sanitized()
        batchRunning = true
        batchJob = scope.launch {
            var done = 0
            var failed = 0
            try {
                withContext(Dispatchers.IO) { out.mkdirs() }
                if (!out.isDirectory) { message = tr("The folder {0} could not be made.", out.name); return@launch }
                for (i in batch.indices) {
                    val item = batch.getOrNull(i) ?: break
                    if (item.status == BatchItem.Status.Done) continue
                    batch[i] = item.copy(status = BatchItem.Status.Working, note = "")
                    val result = try {
                        val f = item.file
                        val a = withContext(Dispatchers.IO) {
                            if (!Timeline.isSafeLocalPath(f.absolutePath)) null else runCatching { MediaProbe(install).probe(f) }.getOrNull()
                        }
                        val sound = a?.audio?.firstOrNull() ?: throw ExportException(tr("No sound this app can read"))
                        val d = secondsToUs(sound.durationSeconds ?: a.durationSeconds ?: 0.0)
                        if (d < SoundEdit.MIN_US) throw ExportException(tr("No sound this app can read"))
                        val e = SoundEdit(f.absolutePath, d, channels = sound.channels.coerceAtLeast(1))
                        // Never replace a file: if one of the chosen name appears meanwhile, take the next name.
                        var saved: File? = null
                        for (attempt in 0 until 3) {
                            val target = withContext(Dispatchers.IO) {
                                BatchConverter.candidateNames(f.nameWithoutExtension, s.format.extension).map { File(out, it) }.firstOrNull { !it.exists() }
                            } ?: throw ExportException(tr("Too many files with this name"))
                            try {
                                t.export(e, s, target, replace = false) {}
                                saved = target
                                break
                            } catch (x: java.nio.file.FileAlreadyExistsException) {
                                continue
                            }
                        }
                        val name = saved?.name ?: throw ExportException(tr("Too many files with this name"))
                        done++
                        item.copy(status = BatchItem.Status.Done, note = name)
                    } catch (x: CancellationException) {
                        batch[i] = item.copy(status = BatchItem.Status.Waiting, note = "")
                        throw x
                    } catch (x: ExportException) {
                        failed++
                        item.copy(status = BatchItem.Status.Failed, note = x.message?.let { m -> trMessage(m) } ?: tr("Failed"))
                    } catch (x: Exception) {
                        failed++
                        item.copy(status = BatchItem.Status.Failed, note = tr("Could not be saved"))
                    }
                    batch[i] = result
                }
                message = when {
                    failed == 0 -> tr("Converted files: {0}.", done)
                    else -> tr("Converted {0}, {1} could not be converted.", done, failed)
                }
            } catch (x: CancellationException) {
                message = tr("Stopped. Converted files: {0}.", done)
                throw x
            } finally {
                batchRunning = false
                batchJob = null
            }
        }
    }

    fun stopBatch() { batchJob?.cancel() }

    fun dispose() {
        pause()
        saveJob?.cancel(); batchJob?.cancel(); openJob?.cancel(); waveJob?.cancel()
    }

    /** Stops everything and waits (briefly) until half-written files are deleted. */
    suspend fun stopAndWait() {
        val jobs = listOfNotNull(saveJob, batchJob)
        dispose()
        kotlinx.coroutines.withTimeoutOrNull(3000) { jobs.forEach { it.join() } }
    }

    companion object {
        const val WAVE_BUCKETS = 3000
        const val MAX_BATCH = 500
    }
}

package app.editorcut.desktop.photo

import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.core.designsystem.i18n.tr
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.editorcut.desktop.core.photo.BatchConverter
import app.editorcut.desktop.core.photo.BatchOptions
import app.editorcut.desktop.core.photo.BatchResult
import app.editorcut.desktop.core.photo.PhotoException
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.core.photo.SaveOptions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** State of the batch "Convert photos" screen. */
class ConvertController(private val scope: CoroutineScope, private val converter: BatchConverter = BatchConverter()) {
    val inputs = mutableStateListOf<File>()
    var outputDir by mutableStateOf<File?>(null)
        private set
    private var outputChosen = false
    var options by mutableStateOf(BatchOptions(SaveOptions(PhotoFormat.Jpeg, quality = 90)))
    var includeSubfolders by mutableStateOf(false)

    var running by mutableStateOf(false)
        private set
    var done by mutableStateOf(0)
        private set
    var total by mutableStateOf(0)
        private set
    val results = mutableStateListOf<BatchResult>()
    var message by mutableStateOf<String?>(null)

    private var job: Job? = null

    /** Adds photos (and folders) without blocking the window: disk checks run in the background. */
    fun addFiles(files: List<File>) {
        if (files.isEmpty()) return
        scope.launch {
            val existing = inputs.toHashSet()
            val (photos, skipped, folders) = withContext(Dispatchers.IO) {
                val plain = files.filter { it.isFile }
                val ok = plain.filter { PhotoFormat.fromExtension(it.name) != null }.map { it.absoluteFile }.distinct().filter { it !in existing }
                Triple(ok, plain.size - plain.count { PhotoFormat.fromExtension(it.name) != null }, files.filter { it.isDirectory })
            }
            add(photos, skipped)
            folders.forEach { addFolder(it) }
        }
    }

    private fun add(photos: List<File>, skipped: Int) {
        val existing = inputs.toHashSet()
        val fresh = photos.filter { it !in existing }
        val room = BatchConverter.MAX_FILES - inputs.size
        inputs.addAll(fresh.take(room)) // one batch: one screen update
        message = buildList {
            if (skipped > 0) add(tr("{0} file(s) skipped: not a photo format", skipped))
            if (fresh.size > room) add(tr("Only {0} photos at a time", BatchConverter.MAX_FILES))
        }.joinToString(". ").ifEmpty { null }
        defaultOutput()
    }

    var scanning by mutableStateOf(false)
        private set

    fun addFolder(dir: File) {
        scope.launch {
            scanning = true
            val job = coroutineContext[Job]
            val found = try {
                withContext(Dispatchers.IO) {
                    BatchConverter.listPhotos(dir, includeSubfolders, exclude = outputDir?.takeIf { outputChosen }, isActive = { job?.isActive != false })
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                message = tr("Can't read the folder {0}.", dir.name)
                return@launch
            } finally {
                scanning = false
            }
            if (found.isEmpty()) message = tr("No photos found in {0}.", dir.name)
            else add(found.map { it.absoluteFile }, 0)
        }
    }

    private fun defaultOutput() {
        if (!outputChosen) outputDir = inputs.firstOrNull()?.parentFile?.let { File(it, "converted") }
    }

    fun chooseOutput(dir: File) {
        outputDir = dir
        outputChosen = true
    }

    fun clear() {
        if (running) return
        inputs.clear(); results.clear(); done = 0; total = 0; message = null
        if (!outputChosen) outputDir = null
    }

    fun start(onFinished: (File) -> Unit = {}) {
        val out = outputDir ?: return
        if (running || inputs.isEmpty()) return
        // The automatic "converted" folder must be a real folder, not a link planted to send files elsewhere.
        if (!outputChosen && out.exists() && !isPlainFolder(out)) {
            message = tr("The folder \"{0}\" is a link. Choose where to save with Change...", out.name)
            return
        }
        val list = inputs.toList()
        results.clear()
        done = 0
        total = list.size
        running = true
        message = null
        job = scope.launch {
            try {
                converter.convert(list, out, options) { d, _, r ->
                    scope.launch(Dispatchers.Main) { done = d; results += r }
                }
                onFinished(out)
            } catch (e: PhotoException) {
                message = trMessage(e.message)
            } catch (e: kotlinx.coroutines.CancellationException) {
                message = tr("Stopped. Photos already converted are kept.")
                throw e
            } catch (e: Exception) {
                message = tr("Converting stopped: {0}", e.message ?: e.javaClass.simpleName)
            } catch (e: OutOfMemoryError) {
                message = tr("Converting stopped: not enough memory.")
            } finally {
                running = false
            }
        }
    }

    fun cancel() { job?.cancel() }

    private fun isPlainFolder(f: File): Boolean = runCatching {
        val p = f.toPath()
        // A link or junction resolves somewhere else: its real parent differs from the folder it sits in.
        !java.nio.file.Files.isSymbolicLink(p) && p.toRealPath().parent == p.toAbsolutePath().normalize().parent.toRealPath()
    }.getOrDefault(false)

    val succeeded: Int get() = results.count { it is BatchResult.Done }
    val failed: Int get() = results.count { it is BatchResult.Failed }
}

package app.editorcut.desktop.core.photo

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.FileVisitOption
import java.nio.file.Files
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.coroutines.coroutineContext
import kotlin.io.path.extension

/** Settings for converting many photos at once. */
data class BatchOptions(
    val save: SaveOptions = SaveOptions(),
    /** Longest side at most this many pixels (smaller photos are not enlarged); null = keep size. */
    val maxLongSide: Int? = null
)

sealed interface BatchResult {
    val input: File
    data class Done(override val input: File, val output: File) : BatchResult
    data class Failed(override val input: File, val reason: String) : BatchResult
}

/**
 * Converts photos one at a time (bounded memory) into [outputDir].
 * Never overwrites: an existing name gets " (1)", " (2)"... and the input files are never changed.
 */
class BatchConverter(private val io: CoroutineDispatcher = Dispatchers.IO) {

    companion object {
        const val MAX_FILES = 10_000

        /** Most folder entries one scan looks at (stops runaway scans of huge trees). */
        const val MAX_VISITED = 200_000

        /**
         * Photos in [dir] (and its subfolders if [recursive], up to 16 levels).
         * Never leaves [dir]: links and Windows junctions that point elsewhere, or back to a folder
         * already scanned, are skipped. Hidden files and folders, unreadable folders and
         * [exclude] (the output folder) are skipped too. [isActive] = false stops the scan.
         */
        fun listPhotos(dir: File, recursive: Boolean, exclude: File? = null, isActive: () -> Boolean = { true }): List<File> {
            val root = dir.toPath().toAbsolutePath().normalize()
            val rootReal = root.toRealPath()
            val skip = exclude?.toPath()?.toAbsolutePath()?.normalize()
            val skipReal = runCatching { exclude?.toPath()?.toRealPath() }.getOrNull()
            val seen = HashSet<Path>()
            val found = ArrayList<File>()
            var visited = 0
            Files.walkFileTree(root, emptySet<FileVisitOption>(), if (recursive) 16 else 1, object : SimpleFileVisitor<Path>() {
                fun stop() = !isActive() || ++visited > MAX_VISITED || found.size >= MAX_FILES
                override fun preVisitDirectory(d: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (stop()) return FileVisitResult.TERMINATE
                    if (d != root && (attrs.isSymbolicLink || attrs.isOther || d.fileName.toString().startsWith("."))) return FileVisitResult.SKIP_SUBTREE
                    val real = runCatching { d.toRealPath() }.getOrNull() ?: return FileVisitResult.SKIP_SUBTREE
                    if (!real.startsWith(rootReal) || !seen.add(real)) return FileVisitResult.SKIP_SUBTREE
                    if ((skip != null && d.startsWith(skip)) || (skipReal != null && real.startsWith(skipReal))) return FileVisitResult.SKIP_SUBTREE
                    return FileVisitResult.CONTINUE
                }
                override fun visitFile(f: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (stop()) return FileVisitResult.TERMINATE
                    if (attrs.isRegularFile && !f.fileName.toString().startsWith(".") &&
                        f.extension.lowercase() in PhotoFormat.readableExtensions &&
                        (skip == null || !f.startsWith(skip))
                    ) found += f.toFile()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(f: Path, exc: IOException) = FileVisitResult.CONTINUE // unreadable: skip
            })
            return found.sortedBy { it.path.lowercase() }
        }

        /** "name.ext", or "name (n).ext" — the first that does not exist yet. */
        fun candidateNames(base: String, ext: String): Sequence<String> =
            sequenceOf("$base.$ext") + generateSequence(1) { it + 1 }.take(9_999).map { "$base ($it).$ext" }
    }

    suspend fun convert(
        inputs: List<File>,
        outputDir: File,
        options: BatchOptions,
        onProgress: (done: Int, total: Int, last: BatchResult) -> Unit = { _, _, _ -> }
    ): List<BatchResult> = withContext(io) {
        if (!outputDir.isDirectory && !outputDir.mkdirs()) throw PhotoException("Can't create the folder $outputDir.")
        val results = ArrayList<BatchResult>(inputs.size)
        for ((i, input) in inputs.withIndex()) {
            coroutineContext.ensureActive()
            val result = try {
                convertOne(input, outputDir, options)
            } catch (e: PhotoException) {
                BatchResult.Failed(input, e.message ?: "Could not convert.")
            } catch (e: OutOfMemoryError) {
                BatchResult.Failed(input, "Not enough memory for this photo.")
            } catch (e: StackOverflowError) {
                BatchResult.Failed(input, "This file is damaged or not supported.")
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                BatchResult.Failed(input, "Could not convert (${e.javaClass.simpleName}).")
            }
            results += result
            onProgress(i + 1, inputs.size, result)
        }
        results
    }

    private suspend fun convertOne(input: File, outputDir: File, options: BatchOptions): BatchResult {
        val photo = PhotoIo.read(input)
        coroutineContext.ensureActive()
        val edits = PhotoEdits(resize = options.maxLongSide?.let { Resize.LongSide(it) })
        val image = if (edits.isIdentity) photo.image else PhotoRenderer.render(photo.image, edits)
        val bytes = PhotoIo.encode(image, options.save, photo.exif)
        coroutineContext.ensureActive()
        val base = input.nameWithoutExtension.ifBlank { "photo" }
        for (name in candidateNames(base, options.save.format.extension)) {
            val target = File(outputDir, name)
            if (target.exists()) continue
            if (PhotoIo.writeAtomically(target, bytes, overwrite = false)) return BatchResult.Done(input, target)
        }
        throw PhotoException("Too many files with this name in the output folder.")
    }
}

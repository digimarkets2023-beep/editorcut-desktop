package app.editorcut.desktop.core.video

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** A message that can be shown to the user (never contains folders). */
class ProjectException(message: String) : IOException(message)

/** One media file a project uses. */
@Serializable
data class MediaRef(
    /** The text used as `path` in the project's clips and music. */
    val path: String,
    /** The same file seen from the project file's folder, so both can be moved together. */
    val relative: String? = null,
    /** Its place inside the project file, when the media is packed in. */
    val packed: String? = null
)

/** What `project.json` holds. [format] goes up only when older app versions could not read it. */
@Serializable
data class ProjectDocument(
    val format: Int = ProjectFiles.FORMAT,
    val app: String = "EditorCut Desktop",
    val project: VideoProject = VideoProject(),
    val media: List<MediaRef> = emptyList(),
    /** Only in recovery copies: the project file the work belongs to. */
    val original: String? = null
)

/** A project read from disk, ready to edit. */
data class OpenedProject(
    val project: VideoProject,
    /** Files the project uses that were not found (their clips are kept). */
    val missing: List<String>,
    /** Where packed media was unpacked to, if the project had any. */
    val unpackedTo: File? = null,
    val original: File? = null
)

/**
 * `.ecproj` files: a zip with `project.json` and, in a packed copy, the media under `media/`.
 * A project file may come from someone else, so everything read from it is checked: sizes,
 * numbers, paths, and the names given to unpacked files.
 */
object ProjectFiles {
    const val EXTENSION = "ecproj"
    const val FORMAT = 1
    private const val JSON_NAME = "project.json"
    private const val MEDIA_DIR = "media/"
    private const val MAX_JSON = 16 * 1024 * 1024
    /** Free space that is always left on the disk when unpacking or packing. */
    private const val KEEP_FREE = 500L * 1024 * 1024
    /** Packed media is not compressed; much more than the project file's own size is a file made to fill the disk. */
    private const val MAX_GROWTH = 5

    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true; encodeDefaults = true }

    /** Types an unpacked file may keep; anything else gets ".media" added, so it can never be a program. */
    private val MEDIA_EXTENSIONS = setOf(
        "mp4", "m4v", "mov", "mkv", "webm", "avi", "wmv", "flv", "3gp", "3g2", "mts", "m2ts", "ts", "mpg", "mpeg", "ogv", "gif", "mxf", "vob",
        "mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "wma", "aif", "aiff", "mka", "ac3", "amr",
        "jpg", "jpeg", "png", "webp", "bmp", "tif", "tiff", "heic", "heif", "avif", "jxl"
    )

    private fun mediaPaths(p: VideoProject) = (p.clips.map { it.path } + p.music.map { it.path }).distinct()

    private fun VideoProject.mapPaths(f: (String) -> String) =
        copy(clips = clips.map { it.copy(path = f(it.path)) }, music = music.map { it.copy(path = f(it.path)) })

    // ---------------------------------------------------------------- save

    /** Saves [project] to [out]; the media stays where it is. The old file is replaced only when the new one is complete. */
    suspend fun save(project: VideoProject, out: File, original: File? = null) = withContext(Dispatchers.IO) {
        val folder = out.absoluteFile.parentFile
        val media = mediaPaths(project).map { MediaRef(it, relative = relative(folder, it)) }
        write(out) { zip -> writeJson(zip, ProjectDocument(project = project, media = media, original = original?.absolutePath)) }
    }

    /**
     * Saves a copy with every media file inside, to move to another computer. The folders the media
     * came from are not written into it.
     */
    suspend fun pack(project: VideoProject, out: File, onProgress: (Float) -> Unit = {}) = withContext(Dispatchers.IO) {
        val paths = mediaPaths(project)
        for (path in paths) {
            if (!Timeline.isSafeLocalPath(path) || !File(path).isFile) throw ProjectException("A file is missing: ${fileName(path)}")
            if (File(path).canonicalFile == out.canonicalFile) throw ProjectException("Choose a different name: ${out.name} is used in the video.")
        }
        val total = paths.sumOf { File(it).length() }
        checkSpace(out.absoluteFile.parentFile, total)
        val names = paths.withIndex().associate { (i, p) -> p to MEDIA_DIR + safeName(i + 1, fileName(p)) }
        val ctx = coroutineContext
        write(out) { zip ->
            val media = names.values.map { MediaRef(path = it, packed = it) }
            writeJson(zip, ProjectDocument(project = project.mapPaths { names.getValue(it) }, media = media))
            zip.setLevel(0) // videos and photos are compressed already
            var done = 0L
            for ((path, name) in names) {
                zip.putNextEntry(ZipEntry(name))
                File(path).inputStream().use { input ->
                    copy(input, ctx, Long.MAX_VALUE) { buf, n -> zip.write(buf, 0, n); done += n; onProgress(if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else 1f) }
                }
                zip.closeEntry()
            }
        }
    }

    private fun writeJson(zip: ZipOutputStream, doc: ProjectDocument) {
        val bytes = json.encodeToString(ProjectDocument.serializer(), doc).encodeToByteArray()
        if (bytes.size > MAX_JSON) throw ProjectException("This project is too large to save.")
        zip.putNextEntry(ZipEntry(JSON_NAME))
        zip.write(bytes)
        zip.closeEntry()
    }

    private suspend fun write(out: File, content: (ZipOutputStream) -> Unit) {
        val part = partFileFor(out, EXTENSION)
        try {
            FileOutputStream(part).use { file ->
                val zip = ZipOutputStream(file.buffered(1 shl 16))
                content(zip)
                zip.finish()
                zip.flush()
                file.fd.sync() // on the disk before it replaces the old project
            }
            moveIntoPlace(part, out, "The project could not be saved.")
        } finally {
            withContext(NonCancellable) { deletePart(part) }
        }
    }

    // ---------------------------------------------------------------- open

    /**
     * Opens [file]. Packed media is unpacked next to it, or into [fallbackDir] when that folder
     * cannot be written; files unpacked earlier are used again.
     */
    suspend fun open(file: File, fallbackDir: File?, onProgress: (Float) -> Unit = {}): OpenedProject = withContext(Dispatchers.IO) {
        if (!file.isFile) throw ProjectException("${file.name} was not found.")
        val zip = try { ZipFile(file) } catch (e: IOException) { throw ProjectException("${file.name} is not an EditorCut project, or it is damaged.") }
        zip.use {
            val doc = readDocument(zip, file.name)
            val folder = file.absoluteFile.parentFile
            val used = mediaPaths(doc.project).toHashSet()
            val refs = doc.media.filter { it.path in used }.take(Timeline.MAX_CLIPS + Timeline.MAX_MUSIC).associateBy { it.path }
            val packed = refs.values.filter { it.packed != null }
            val unpacked = if (packed.isEmpty()) null else unpack(zip, packed, file, fallbackDir, onProgress)

            val found = HashMap<String, String>()
            val sameName = used.groupingBy { fileName(it).lowercase() }.eachCount()
            for (path in used) found[path] = unpacked?.second?.get(path)?.absolutePath
                ?: locate(path, refs[path]?.relative, folder, guess = sameName[fileName(path).lowercase()] == 1)
            // From a network folder there may be no usable place for a file: better to stop than to lose its clips.
            if (found.values.any { !Timeline.isSafeLocalPath(it) })
                throw ProjectException("${file.name} uses files that cannot be reached. Copy the project and its files to this computer first.")
            val project = Timeline.sanitizedFromFile(doc.project.mapPaths { found.getValue(it) })
            OpenedProject(
                project = project,
                missing = mediaPaths(project).filter { !File(it).isFile },
                unpackedTo = unpacked?.first,
                original = doc.original?.takeIf { Timeline.isSafeLocalPath(it) }?.let(::File)
            )
        }
    }

    private fun readDocument(zip: ZipFile, name: String): ProjectDocument {
        val bytes = try {
            val entry = zip.getEntry(JSON_NAME) ?: throw ProjectException("$name is not an EditorCut project.")
            zip.getInputStream(entry).use { it.readNBytes(MAX_JSON + 1) }
        } catch (e: ProjectException) { throw e } catch (e: Exception) { throw ProjectException("$name is damaged.") }
        if (bytes.size > MAX_JSON) throw ProjectException("$name is damaged.")
        // A StackOverflowError would come from absurdly nested text: treat it as damage too.
        val doc = try { json.decodeFromString(ProjectDocument.serializer(), bytes.decodeToString()) }
        catch (e: Exception) { throw ProjectException("$name is damaged.") }
        catch (e: StackOverflowError) { throw ProjectException("$name is damaged.") }
        if (doc.format > FORMAT) throw ProjectException("$name was made with a newer version of EditorCut. Please update the app.")
        return doc
    }

    /** Where a file of the project is now: its old place, else its place relative to the project file, else a guess next to it. */
    private fun locate(path: String, relative: String?, folder: File, guess: Boolean): String {
        // The safety check comes first: merely looking at a network path would contact that computer.
        if (Timeline.isSafeLocalPath(path) && File(path).isFile) return path
        val beside = if (relative.isNullOrBlank() || relative.length > 4096 || relative.any { it < ' ' }) null
        else runCatching { File(folder, relative.replace('\\', '/')).toPath().normalize().toFile() }.getOrNull()
        if (beside != null && Timeline.isSafeLocalPath(beside.path) && beside.isFile) return beside.path
        val sibling = File(folder, fileName(path)).path
        if (guess && Timeline.isSafeLocalPath(sibling) && File(sibling).isFile) return sibling
        // Not found. A path this computer cannot have (another system, a network place) is replaced
        // by one that is safe to keep, so the clip stays and can be found again by its name.
        return if (Timeline.isSafeLocalPath(path)) path else sibling
    }

    private suspend fun unpack(
        zip: ZipFile, refs: List<MediaRef>, file: File, fallbackDir: File?, onProgress: (Float) -> Unit
    ): Pair<File, Map<String, File>> {
        val entries = refs.map { ref ->
            val e = ref.packed!!.takeIf { it.startsWith(MEDIA_DIR) }?.let { zip.getEntry(it) }?.takeIf { !it.isDirectory }
                ?: throw ProjectException("${file.name} is damaged: a media file in it is missing.")
            if (e.size < 0 || e.crc < 0) throw ProjectException("${file.name} is damaged.")
            ref to e
        }.distinctBy { it.second.name } // several names for one entry: unpacked once
        val limit = file.length().coerceAtMost(Long.MAX_VALUE / 10) * MAX_GROWTH + 1024 * 1024
        var total = 0L
        for ((_, e) in entries) { total += e.size; if (total < 0 || total > limit) throw ProjectException("${file.name} is damaged.") }
        val dir = mediaFolder(file, fallbackDir)
        val made = mutableListOf<File>()
        var complete = false
        try {
            val result = unpackTo(dir, zip, entries, total, file, made, onProgress)
            complete = true
            return dir to refs.associate { it.path to result.getValue(it.packed!!) }
        } finally {
            // Stopped or failed: nothing half-done stays (files that were there before are kept).
            if (!complete) withContext(NonCancellable) {
                made.forEach { it.delete() }
                dir.delete() // only works when it is empty
            }
        }
    }

    private suspend fun unpackTo(
        dir: File, zip: ZipFile, entries: List<Pair<MediaRef, ZipEntry>>, total: Long, file: File, made: MutableList<File>, onProgress: (Float) -> Unit
    ): Map<String, File> {
        val result = HashMap<String, File>()
        val ctx = coroutineContext
        // Only what is not there yet needs space.
        val targets = entries.mapIndexed { i, (ref, e) -> Triple(ref, e, freeOrSame(File(dir, safeName(i + 1, fileName(ref.packed!!))), e, ctx)) }
        checkSpace(dir, targets.filter { !it.third.isFile }.sumOf { it.second.size })
        var done = 0L
        for ((_, e, target) in targets) {
            if (target.isFile) { done += e.size; result[e.name] = target; continue }
            val part = partFileFor(target, target.extension.ifEmpty { "media" })
            try {
                val crc = CRC32()
                var size = 0L
                part.outputStream().use { o ->
                    zip.getInputStream(e).use { input ->
                        copy(input, ctx, e.size) { buf, n -> o.write(buf, 0, n); crc.update(buf, 0, n); size += n; done += n; onProgress(if (total > 0) (done.toFloat() / total).coerceAtMost(1f) else 1f) }
                    }
                }
                // Java does not check this by itself: a damaged copy must not look fine.
                if (size != e.size || crc.value != e.crc) throw ProjectException("${file.name} is damaged: the media in it cannot be read.")
                java.nio.file.Files.move(part.toPath(), target.toPath()) // never replaces a file
            } catch (x: ProjectException) {
                throw x
            } catch (x: IOException) {
                throw ProjectException("The media in ${file.name} could not be unpacked.")
            } finally {
                withContext(NonCancellable) { deletePart(part) }
            }
            made += target
            result[e.name] = target
        }
        return result
    }

    /** A folder named after the project, next to it if possible. */
    private fun mediaFolder(file: File, fallbackDir: File?): File {
        val name = clean(file.nameWithoutExtension).take(100).ifEmpty { "Project" } + " media"
        for (parent in listOfNotNull(file.absoluteFile.parentFile, fallbackDir)) {
            val d = File(parent, name)
            if (!Timeline.isSafeLocalPath(d.path)) continue // FFmpeg is only given local files
            if (!d.isDirectory && !d.mkdirs()) continue
            val probe = runCatching { File.createTempFile(".ec", ".tmp", d) }.getOrNull() ?: continue
            probe.delete()
            return d
        }
        throw ProjectException("There is no folder to unpack the media of ${file.name} to.")
    }

    /** [wanted] if it is free or already holds exactly this entry, else a numbered name. */
    private fun freeOrSame(wanted: File, e: ZipEntry, ctx: CoroutineContext): File {
        for (k in 0 until 1000) {
            val f = if (k == 0) wanted else File(wanted.parentFile, "${wanted.nameWithoutExtension} ($k).${wanted.extension}")
            if (!f.exists()) return f
            if (f.isFile && f.length() == e.size && crc(f, ctx) == e.crc) return f
        }
        throw ProjectException("The media could not be unpacked: too many files with the same name.")
    }

    private fun crc(f: File, ctx: CoroutineContext): Long {
        val c = CRC32()
        f.inputStream().use { copy(it, ctx, Long.MAX_VALUE) { buf, n -> c.update(buf, 0, n) } }
        return c.value
    }

    /** Copies in pieces, stopping when cancelled or when more than [limit] bytes arrive. */
    private inline fun copy(input: InputStream, ctx: CoroutineContext, limit: Long, sink: (ByteArray, Int) -> Unit) {
        val buf = ByteArray(1 shl 18)
        var n = 0L
        while (true) {
            ctx.ensureActive()
            val got = input.read(buf)
            if (got < 0) return
            n += got
            if (n > limit) throw ProjectException("The project file is damaged.")
            sink(buf, got)
        }
    }

    private fun checkSpace(dir: File, needed: Long) {
        if (needed > dir.usableSpace - KEEP_FREE) throw ProjectException("There is not enough free space on the disk.")
    }

    // ---------------------------------------------------------------- names

    private fun relative(folder: File, path: String): String? = runCatching {
        folder.toPath().relativize(File(path).toPath()).toString().replace('\\', '/')
    }.getOrNull() // another drive

    fun fileName(path: String) = path.substringAfterLast('/').substringAfterLast('\\')

    private fun clean(s: String) = s.map { if (it.isLetterOrDigit() || it in " ._-()") it else '_' }.joinToString("").trim(' ', '.')

    /** "3-beach.mp4": the number keeps names apart (and is never a device name). */
    internal fun safeName(number: Int, name: String): String {
        val c = clean(name.replace(Regex("""^\d{1,4}-"""), ""))
        val ext = c.substringAfterLast('.', "").lowercase()
        val base = (if (ext in MEDIA_EXTENSIONS) c.substringBeforeLast('.') else c).take(80).trim(' ', '.').ifEmpty { "file" }
        return "$number-$base." + if (ext in MEDIA_EXTENSIONS) ext else "media"
    }
}

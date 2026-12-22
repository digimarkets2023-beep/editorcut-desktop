package app.editorcut.desktop.core.video

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.util.UUID

/** A project shown in "Recent projects". */
@Serializable
data class RecentProject(val path: String, val savedAt: Long = 0, val clips: Int = 0, val durationUs: Long = 0) {
    val name: String get() = ProjectFiles.fileName(path).substringBeforeLast('.')
}

/**
 * The app's own notes about projects, in [dir] (null = nothing is kept): the recent list, and a
 * recovery copy of unsaved work, written every few seconds and deleted when the work is saved or
 * given up. A copy left behind means the app or the computer stopped unexpectedly.
 */
class ProjectStore(private val dir: File?) {
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }
    private val list = ListSerializer(RecentProject.serializer())
    private val mutex = Mutex()
    private val recoveryDir = dir?.let { File(it, "recovery") }
    private val id = UUID.randomUUID().toString()
    private val own = recoveryDir?.let { File(it, "$id.${ProjectFiles.EXTENSION}") }
    /** Held while the app runs, so another window of the app does not take this work for lost. */
    private var lock: FileLock? = null

    // ---------------------------------------------------------------- recent

    suspend fun recent(): List<RecentProject> = withContext(Dispatchers.IO) { mutex.withLock { readRecent() } }

    private fun readRecent(): List<RecentProject> {
        val f = dir?.let { File(it, RECENT) } ?: return emptyList()
        return runCatching {
            val bytes = f.inputStream().use { it.readNBytes(MAX_RECENT_BYTES + 1) }
            if (bytes.size > MAX_RECENT_BYTES) emptyList()
            else json.decodeFromString(list, bytes.decodeToString()).filter { Timeline.isSafeLocalPath(it.path) }.distinctBy { it.path }.take(MAX_RECENT)
        }.getOrDefault(emptyList())
    }

    /** Puts [file] on top of the list and returns the new list. */
    suspend fun addRecent(file: File, project: VideoProject): List<RecentProject> = changeRecent { old ->
        val path = file.absolutePath
        if (!Timeline.isSafeLocalPath(path)) old
        else (listOf(RecentProject(path, System.currentTimeMillis(), project.clips.size, project.durationUs)) + old.filter { it.path != path }).take(MAX_RECENT)
    }

    suspend fun removeRecent(path: String): List<RecentProject> = changeRecent { old -> old.filter { it.path != path } }

    private suspend fun changeRecent(change: (List<RecentProject>) -> List<RecentProject>) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val new = change(readRecent())
            val d = dir
            if (d != null) runCatching {
                d.mkdirs()
                val out = File(d, RECENT)
                val part = partFileFor(out, "json")
                try {
                    part.writeText(json.encodeToString(list, new))
                    moveIntoPlace(part, out, "")
                } finally { deletePart(part) }
            }
            new
        }
    }

    // ---------------------------------------------------------------- recovery

    /** Writes the recovery copy of unsaved work. False if it could not be written. */
    suspend fun keep(project: VideoProject, original: File?): Boolean = withContext(Dispatchers.IO) {
        val f = own ?: return@withContext false
        mutex.withLock {
            try {
                f.parentFile.mkdirs()
                if (lock == null) lock = RandomAccessFile(lockFile(f), "rw").channel.tryLock()
                ProjectFiles.save(project, f, original)
                true
            } catch (e: java.io.IOException) { false }
        }
    }

    /** The work is saved or given up: no recovery copy is needed. */
    suspend fun forget() = withContext(Dispatchers.IO) { mutex.withLock { own?.delete(); Unit } }

    /** Deletes this run's copy and its lock (at the end of the app). */
    suspend fun close() = withContext(Dispatchers.IO) {
        mutex.withLock {
            own?.delete()
            lock?.let { runCatching { it.channel().close() } }
            lock = null
            own?.let { lockFile(it).delete() }
            Unit
        }
    }

    /** Recovery copies left by a run that ended unexpectedly, newest first. Very old ones are deleted. */
    suspend fun lost(): List<File> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val old = System.currentTimeMillis() - KEEP_DAYS * 24 * 3600_000L
            recoveryDir?.listFiles { f -> f.extension == ProjectFiles.EXTENSION && !f.name.startsWith(".") && f != own }.orEmpty()
                .filter { !inUse(it) }
                .filter { f -> (f.lastModified() >= old).also { if (!it) { f.delete(); lockFile(f).delete() } } }
                .sortedByDescending { it.lastModified() }
        }
    }

    suspend fun deleteLost(f: File) = withContext(Dispatchers.IO) {
        if (f.parentFile == recoveryDir) { f.delete(); lockFile(f).delete() }
        Unit
    }

    private fun lockFile(f: File) = File(f.parentFile, f.nameWithoutExtension + ".lock")

    private fun inUse(f: File): Boolean {
        val l = lockFile(f)
        if (!l.isFile) return false
        return try {
            RandomAccessFile(l, "rw").use { r -> r.channel.tryLock()?.let { it.release(); false } ?: true }
        } catch (e: java.nio.channels.OverlappingFileLockException) { true } catch (e: java.io.IOException) { true }
    }

    private companion object {
        const val RECENT = "recent-projects.json"
        const val MAX_RECENT = 20
        const val MAX_RECENT_BYTES = 256 * 1024
        const val KEEP_DAYS = 30
    }
}

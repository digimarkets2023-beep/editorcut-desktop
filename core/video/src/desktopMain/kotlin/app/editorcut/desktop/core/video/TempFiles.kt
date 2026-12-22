package app.editorcut.desktop.core.video

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/** Deleting the app's temporary folders without ever following a link out of them. */
object TempFiles {
    /**
     * Deletes [file] and what is in it. Links (and Windows junctions) are removed themselves; what they
     * point to is left alone. Kotlin's deleteRecursively() would go into them.
     */
    fun deleteTree(file: File): Boolean = try {
        Files.walkFileTree(file.toPath(), object : SimpleFileVisitor<Path>() {
            override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (!attrs.isOther) return FileVisitResult.CONTINUE
                Files.delete(dir) // a junction: only the link goes
                return FileVisitResult.SKIP_SUBTREE
            }
            override fun visitFile(f: Path, attrs: BasicFileAttributes): FileVisitResult { Files.delete(f); return FileVisitResult.CONTINUE }
            override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult { Files.delete(dir); return FileVisitResult.CONTINUE }
        })
        true
    } catch (e: IOException) { false }

    /**
     * True if [file] is a plain file or folder of this user. The temp folder is shared between all
     * users on Linux: anyone can put something there with our name on it.
     */
    fun isOurs(file: File): Boolean = runCatching {
        val p = file.toPath()
        val a = Files.readAttributes(p, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (a.isSymbolicLink || a.isOther) return false
        // Windows gives every user a temp folder of their own.
        if (System.getProperty("os.name").lowercase().startsWith("windows")) return true
        val home = File(System.getProperty("user.home")).toPath()
        Files.getAttribute(p, "unix:uid", LinkOption.NOFOLLOW_LINKS) == Files.getAttribute(home, "unix:uid")
    }.getOrDefault(false)
}

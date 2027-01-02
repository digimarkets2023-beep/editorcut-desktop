package app.editorcut.desktop.start

import app.editorcut.desktop.JAR_TIME
import java.io.File

/**
 * Keeps the class archive ("fast start", app/build.gradle.kts) usable. Java only accepts it while the app's
 * jar files carry the exact time they had at build. Windows Installer writes file times in the computer's own
 * time zone, so after an installation they are off by some hours: put back once, then every later start is fast.
 */
object StartArchive {
    /** The installed app's jar folder; null when run from Gradle or a test. */
    fun appFolder(): File? = System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }
        ?.let { File(it).absoluteFile.parentFile }?.takeIf { File(it, "editorcut.jsa").isFile }

    /** Returns how many files were put right. Files that may not be changed are left alone. */
    fun repair(folder: File, time: Long = JAR_TIME): Int =
        folder.listFiles { f -> f.isFile && f.extension == "jar" }.orEmpty().count { it.lastModified() != time && it.setLastModified(time) }
}

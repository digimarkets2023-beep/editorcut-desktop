package app.editorcut.desktop.start

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.concurrent.TimeUnit

/**
 * "Fast start" (Windows): Java can keep the classes of the app ready to use in one file, its class archive.
 * Java 21 accepts that file only in the folder where it was made, so it cannot come with the installer.
 * The installer brings the list of classes (app/build.gradle.kts), and the app makes the file itself, once,
 * in the background after its first start. Without the file the app works the same, it only opens slower.
 */
object StartArchive {
    const val LIST = "editorcut.classes"
    const val ARCHIVE = "editorcut.jsa"
    private const val TRIES = "editorcut.tries"

    /** The installed app's jar folder; null when run from Gradle or a test, or where there is no class list. */
    fun appFolder(): File? = System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }
        ?.let { File(it).absoluteFile.parentFile }?.takeIf { File(it, LIST).isFile }

    /** True when this very start used the archive. */
    val inUse: Boolean get() = "sharing" in System.getProperty("java.vm.info").orEmpty()

    /** At most three tries, so that a computer where it cannot work is not kept busy at every start. */
    internal fun mayTry(folder: File): Boolean {
        val f = File(folder, TRIES)
        val n = runCatching { f.readText().trim().toInt() }.getOrDefault(0)
        return n < 3 && runCatching { f.writeText("${n + 1}") }.isSuccess
    }

    /** Makes the archive with the app's own program file. Returns whether it is there. */
    fun make(folder: File, program: File): Boolean {
        val new = File(folder, "$ARCHIVE.new")
        try {
            new.delete()
            val p = ProcessBuilder(program.path, "--self-check").redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).apply {
                // This variable wins over the options in the app's own start file. Java ends after writing the file.
                environment()["_JAVA_OPTIONS"] = "-Xshare:dump -XX:-UseSerialGC -XX:+UseG1GC \"-XX:SharedClassListFile=${File(folder, LIST).path}\" \"-XX:SharedArchiveFile=${new.path}\""
            }.start()
            if (!p.waitFor(300, TimeUnit.SECONDS)) { p.descendants().forEach { it.destroyForcibly() }; p.destroyForcibly(); return false }
            if (!new.isFile || new.length() < 1_000_000) return false
            Files.move(new.toPath(), File(folder, ARCHIVE).toPath(), ATOMIC_MOVE) // never a half-written file under the real name
            return true
        } catch (e: Exception) {
            return false
        } finally {
            new.delete()
        }
    }

    /** Called once per start, in the background. */
    fun prepare() {
        if (inUse) return
        val folder = appFolder() ?: return
        val program = ProcessHandle.current().info().command().orElse(null)?.let(::File)?.takeIf { it.parentFile == folder.parentFile } ?: return
        if (mayTry(folder)) make(folder, program)
    }
}

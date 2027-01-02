package app.editorcut.desktop.start

import app.editorcut.desktop.JAR_TIME
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class StartArchiveTest {
    @Test
    fun putsBackTheTimesAnInstallerChanged() {
        val dir = Files.createTempDirectory("ec-start").toFile()
        try {
            // Windows Installer shifts file times by the time zone, for example 5 and a half hours.
            val shifted = File(dir, "a.jar").apply { writeText("x"); setLastModified(JAR_TIME + 19_800_000) }
            val right = File(dir, "b.jar").apply { writeText("x"); setLastModified(JAR_TIME) }
            val other = File(dir, "notes.txt").apply { writeText("x"); setLastModified(5_000) }
            assertEquals(1, StartArchive.repair(dir))
            assertEquals(JAR_TIME, shifted.lastModified())
            assertEquals(JAR_TIME, right.lastModified())
            assertEquals(5_000, other.lastModified())
            assertEquals(0, StartArchive.repair(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun aFolderThatIsGoneDoesNothing() = assertEquals(0, StartArchive.repair(File("does-not-exist-ec")))
}

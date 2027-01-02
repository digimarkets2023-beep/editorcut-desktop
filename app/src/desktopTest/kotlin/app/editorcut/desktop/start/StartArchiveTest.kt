package app.editorcut.desktop.start

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class StartArchiveTest {
    private fun inFolder(block: (File) -> Unit) {
        val dir = Files.createTempDirectory("ec-start").toFile()
        try { block(dir) } finally { dir.deleteRecursively() }
    }

    @Test
    fun triesAtMostThreeTimes() = inFolder { dir ->
        assertEquals(listOf(true, true, true, false, false), List(5) { StartArchive.mayTry(dir) })
        assertFalse(StartArchive.mayTry(File(dir, "gone")), "a folder that cannot be written is left alone")
    }

    /** The real thing is tried with the finished installer on GitHub (build.yml, --prepare-start). */
    @Test
    fun aFailedTryLeavesNothingBehind() = inFolder { dir ->
        assertFalse(StartArchive.make(dir, File(dir, "no-such-program")))
        assertFalse(StartArchive.make(dir, File(ProcessHandle.current().info().command().get())))
        assertEquals(emptyList(), dir.list().orEmpty().toList())
    }

    @Test
    fun nothingToDoOutsideTheInstalledApp() = assertNull(StartArchive.appFolder())
}

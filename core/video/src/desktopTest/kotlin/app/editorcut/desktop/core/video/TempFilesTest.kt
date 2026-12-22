package app.editorcut.desktop.core.video

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TempFilesTest {
    @Test
    fun linksAreNotFollowed() {
        val dir = Files.createTempDirectory("ec-tmp").toFile()
        val precious = File(dir, "home/photo.jpg").apply { parentFile.mkdirs(); writeText("precious") }
        val junk = File(dir, "editorcut-export1").apply { mkdirs() }
        File(junk, "a/b").mkdirs(); File(junk, "a/b/c.txt").writeText("x")
        val link = File(junk, "link")
        if (System.getProperty("os.name").startsWith("Windows")) {
            // A junction needs no administrator rights.
            val p = ProcessBuilder("cmd", "/c", "mklink", "/J", link.path, precious.parent).redirectErrorStream(true).start()
            p.inputStream.readAllBytes(); check(p.waitFor() == 0)
        } else Files.createSymbolicLink(link.toPath(), precious.parentFile.toPath())
        assertTrue(File(link, "photo.jpg").isFile)
        assertFalse(TempFiles.isOurs(link))
        assertTrue(TempFiles.isOurs(junk))
        assertTrue(TempFiles.deleteTree(junk))
        assertFalse(junk.exists())
        assertTrue(precious.isFile, "what the link points to stays")
        assertTrue(TempFiles.deleteTree(dir))
    }
}

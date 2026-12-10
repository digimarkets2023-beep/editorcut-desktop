package app.editorcut.desktop.ui

import app.editorcut.desktop.core.photo.PhotoFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class FileDialogsTest {
    @Test
    fun extensions() {
        val d = File("C:/p")
        assertEquals(File(d, "IMG_001.jpg"), FileDialogs.withExtension(File(d, "IMG_001"), PhotoFormat.Jpeg))
        assertEquals(File(d, "a.jpg"), FileDialogs.withExtension(File(d, "a.png"), PhotoFormat.Jpeg), "photo extension replaced")
        assertEquals(File(d, "a.JPEG"), FileDialogs.withExtension(File(d, "a.JPEG"), PhotoFormat.Jpeg))
        assertEquals(File(d, "trip.v2.webp"), FileDialogs.withExtension(File(d, "trip.v2"), PhotoFormat.Webp))
        assertEquals(listOf(File("/x/y.png")), FileDialogs.droppedFiles(listOf("file:/x/y.png", "https://evil.example/a.png", "file://server/share/a.png", "::bad")))
    }
}

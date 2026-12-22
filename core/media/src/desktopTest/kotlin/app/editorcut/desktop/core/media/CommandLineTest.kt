package app.editorcut.desktop.core.media

import app.editorcut.desktop.core.media.process.CommandLine
import kotlin.test.Test
import kotlin.test.assertEquals

class CommandLineTest {
    private val hindi = "C:\\My films\\\u092E\u0947\u0930\u093E.ecproj"

    @Test
    fun lostLettersComeBack() {
        val full = listOf("app.exe", "--self-check", hindi)
        assertEquals(listOf("--self-check", hindi), CommandLine.fix(listOf("--self-check", "C:\\My films\\????.ecproj"), full))
        // Not the same line: nothing is guessed.
        assertEquals(listOf("a", "b?"), CommandLine.fix(listOf("a", "b?"), listOf("app.exe", "x", "b1")))
        assertEquals(listOf("?", "?"), CommandLine.fix(listOf("?", "?"), listOf("x")))
        assertEquals(listOf("plain"), CommandLine.repaired(arrayOf("plain")))
    }

    @Test
    fun windowsSplitsTheLine() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        assertEquals(listOf("C:\\a b\\app.exe", "--x", hindi), CommandLine.split("\"C:\\a b\\app.exe\" --x \"$hindi\""))
    }
}

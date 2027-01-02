package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.i18n.Tr
import java.awt.Font
import javax.swing.UIManager
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MenuFontTest {
    @AfterTest
    fun back() { Tr.use("en"); MenuFont.use("en") }

    /** Hindi and back with the same menu: the menus stay, and their letters can be shown. */
    @Test
    fun menusThatAreThereGetTheLetters() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        javax.swing.SwingUtilities.invokeAndWait {
            val item = javax.swing.JMenuItem("x"); val menu = javax.swing.JMenu("x").apply { add(item) }; val bar = javax.swing.JMenuBar().apply { add(menu) }
            for (code in listOf("hi", "ta", "en", "hi")) {
                Tr.use(code); MenuFont.use(code); MenuFont.refresh(bar)
                assertEquals(1, bar.menuCount)
                listOf(menu, item).forEach { assertEquals(-1, it.font.canDisplayUpTo(MenuFont.sample()), code) }
            }
        }
    }

    @Test
    fun theUsualFontStaysWhenItHasTheLetters() = assertNull(MenuFont.fontFor("File Edit", Font("SansSerif", Font.PLAIN, 12)))

    /** Every Windows has fonts for all languages of the app. (Linux on GitHub has hardly any.) */
    @Test
    fun noEmptyBoxesInAnyLanguageOnWindows() {
        if (!System.getProperty("os.name").startsWith("Windows")) return
        val normal = UIManager.getFont("Menu.font") ?: Font("Segoe UI", Font.PLAIN, 12)
        val missing = Tr.languages.map { it.first }.filter { code ->
            Tr.use(code)
            val words = MenuFont.sample()
            (MenuFont.fontFor(words, normal) ?: normal).canDisplayUpTo(words) >= 0
        }
        assertEquals(emptyList(), missing)
    }
}

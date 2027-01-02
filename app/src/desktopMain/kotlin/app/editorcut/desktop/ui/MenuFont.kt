package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.i18n.tr
import java.awt.Font
import java.awt.GraphicsEnvironment
import javax.swing.JMenuBar
import javax.swing.SwingUtilities
import javax.swing.UIManager
import javax.swing.plaf.FontUIResource

/**
 * The menu bar is drawn by Java, whose menu font has no letters for some languages (Hindi, Tamil, Thai...) and
 * then shows empty boxes. For those a font of the computer that has them is used.
 */
object MenuFont {
    private val keys = listOf("MenuBar.font", "Menu.font", "MenuItem.font", "CheckBoxMenuItem.font", "RadioButtonMenuItem.font", "PopupMenu.font")
    private val usual by lazy { keys.associateWith { UIManager.getFont(it) } }

    // Windows, macOS, Linux: fonts that come with the system and cover the app's languages.
    private val others = listOf(
        "Segoe UI", "Nirmala UI", "Leelawadee UI", "Yu Gothic UI", "Malgun Gothic", "Microsoft YaHei UI", "Microsoft JhengHei UI",
        "Kohinoor Devanagari", "Thonburi", "Hiragino Sans", "Apple SD Gothic Neo", "PingFang SC", "Arial Unicode MS",
        "Noto Sans", "Noto Sans Devanagari", "Noto Sans CJK SC", "DejaVu Sans"
    )

    /** The font to use for [sample]: null = the usual one is fine (or nothing better is there). */
    internal fun fontFor(sample: String, normal: Font): Font? {
        if (normal.canDisplayUpTo(sample) < 0) return null
        val there by lazy { GraphicsEnvironment.getLocalGraphicsEnvironment().availableFontFamilyNames }
        val name = others.firstOrNull { it in there && Font(it, Font.PLAIN, 12).canDisplayUpTo(sample) < 0 }
            ?: there.firstOrNull { Font(it, Font.PLAIN, 12).canDisplayUpTo(sample) < 0 } ?: return null
        return FontUIResource(name, normal.style, normal.size)
    }

    /** Words of the menu bar in the language of the app. */
    internal fun sample(): String = listOf("File", "Edit", "Video", "Audio", "Photo", "Undo", "Export video...").joinToString(" ") { tr(it) }

    /** Chooses the font for menus made from now on. [language] only says when to choose again. */
    @Suppress("UNUSED_PARAMETER")
    fun use(language: String) {
        val normal = usual["Menu.font"] ?: return
        val font = fontFor(sample(), normal)
        keys.forEach { UIManager.put(it, font) } // null: back to the usual font
    }

    /** Gives menus that are already there the chosen font. */
    fun refresh(menus: JMenuBar?) {
        menus ?: return
        SwingUtilities.updateComponentTreeUI(menus)
        menus.revalidate()
        menus.repaint()
    }
}

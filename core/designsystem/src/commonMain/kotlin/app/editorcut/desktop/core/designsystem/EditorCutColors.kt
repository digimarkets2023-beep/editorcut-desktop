package app.editorcut.desktop.core.designsystem

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme

/**
 * Brand palette, identical to the EditorCut Android app. Light and dark Material 3 schemes are
 * generated from the Ember seed with the "Tonal spot" style, the same way the phone does it.
 */
object EditorCutColors {
    /** Primary seed - "Ember", the cut mark on the logo. */
    val Ember = Color(0xFFFF5A36)

    /** Secondary accent - "Violet", for selection. */
    val Violet = Color(0xFF7C5CFF)

    /** Success / positive states - "Mint". */
    val Mint = Color(0xFF22C99A)

    /** Near-black brand surface (logo, splash). */
    val Ink = Color(0xFF16161F)

    val Error = Color(0xFFE5484D)

    private val light by lazy { dynamicColorScheme(seedColor = Ember, isDark = false, style = PaletteStyle.TonalSpot) }
    private val dark by lazy { dynamicColorScheme(seedColor = Ember, isDark = true, style = PaletteStyle.TonalSpot) }

    /** Worked out once; safe to ask for from any thread. */
    fun scheme(dark: Boolean): ColorScheme = if (dark) this.dark else light
}

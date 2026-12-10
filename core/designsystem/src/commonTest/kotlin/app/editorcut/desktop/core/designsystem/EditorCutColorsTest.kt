package app.editorcut.desktop.core.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class EditorCutColorsTest {

    private fun contrast(a: Color, b: Color): Double {
        val l1 = a.luminance().toDouble()
        val l2 = b.luminance().toDouble()
        return (maxOf(l1, l2) + 0.05) / (minOf(l1, l2) + 0.05)
    }

    @Test
    fun textColoursMeetWcagAaInLightAndDark() {
        for (dark in listOf(false, true)) {
            val s = EditorCutColors.scheme(dark)
            val pairs = mapOf(
                "onPrimary/primary" to (s.onPrimary to s.primary),
                "onPrimaryContainer/primaryContainer" to (s.onPrimaryContainer to s.primaryContainer),
                "onSecondaryContainer/secondaryContainer" to (s.onSecondaryContainer to s.secondaryContainer),
                "onSurface/surface" to (s.onSurface to s.surface),
                "onSurfaceVariant/surface" to (s.onSurfaceVariant to s.surface),
                "onBackground/background" to (s.onBackground to s.background),
                "onError/error" to (s.onError to s.error)
            )
            for ((name, pair) in pairs) {
                val c = contrast(pair.first, pair.second)
                assertTrue(c >= 4.5, "dark=$dark $name contrast $c < 4.5")
            }
        }
    }

    @Test
    fun themeModeCodesRoundTrip() {
        ThemeMode.entries.forEach { assertEquals(it, ThemeMode.fromCode(it.code)) }
        assertEquals(ThemeMode.System, ThemeMode.fromCode("nonsense"))
        assertEquals(ThemeMode.System, ThemeMode.fromCode(null))
    }
}

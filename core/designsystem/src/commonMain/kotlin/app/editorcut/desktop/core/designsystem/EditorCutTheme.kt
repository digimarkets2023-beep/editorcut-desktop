package app.editorcut.desktop.core.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/** Light, dark, or follow the operating system. */
enum class ThemeMode(val code: String, val label: String) {
    System("system", "System"),
    Light("light", "Light"),
    Dark("dark", "Dark");

    companion object {
        fun fromCode(code: String?): ThemeMode = entries.firstOrNull { it.code == code } ?: System
    }
}

@Composable
fun EditorCutTheme(mode: ThemeMode = ThemeMode.System, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.System -> isSystemInDarkTheme()
        ThemeMode.Light -> false
        ThemeMode.Dark -> true
    }
    val colors = remember(dark) { EditorCutColors.scheme(dark) }
    val fontFamily = EditorCutTypography.inter()
    val typography = remember(fontFamily) { EditorCutTypography.typography(fontFamily) }
    MaterialTheme(
        colorScheme = colors,
        typography = typography,
        shapes = EditorCutShapes.shapes,
        content = content
    )
}

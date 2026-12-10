package app.editorcut.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.settings.AppSettings
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * Renders the main window off-screen in light and dark, and saves PNGs to
 * app/build/screenshots so the look can be reviewed (also uploaded by CI).
 * Fails if a screen cannot be composed.
 */
class ScreenRenderTest {

    private val outDir = File("build/screenshots").apply { mkdirs() }

    private fun render(name: String, content: @Composable () -> Unit) {
        ImageComposeScene(width = 1280, height = 820, content = content).use { scene ->
            // A few frames so fonts and the first animation settle.
            var image = scene.render(0L)
            for (frame in 1..30) image = scene.render(frame * 50_000_000L)
            val png = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
            File(outDir, "$name.png").writeBytes(png)
            assertTrue(png.size > 10_000, "$name rendered an empty image")
        }
    }

    @Test
    fun homeLightAndDark() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            render("home-${mode.code}") {
                EditorCutTheme(mode) { AppShell(AppSettings(themeMode = mode), onSettingsChange = {}) }
            }
        }
    }

    @Test
    fun settingsLightAndDark() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            render("settings-${mode.code}") {
                EditorCutTheme(mode) {
                    Surface(color = MaterialTheme.colorScheme.surface) {
                        SettingsScreen(AppSettings(themeMode = mode), onSettingsChange = {})
                    }
                }
            }
        }
    }
}

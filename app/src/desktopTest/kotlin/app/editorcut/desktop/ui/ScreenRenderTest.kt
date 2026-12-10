package app.editorcut.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.settings.AppSettings
import app.editorcut.desktop.core.media.ffmpeg.FfmpegBuild
import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import app.editorcut.desktop.core.media.ffmpeg.FfmpegStatus
import app.editorcut.desktop.media.OpenH264State
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import app.editorcut.desktop.core.photo.CropAspect
import app.editorcut.desktop.core.photo.CropRect
import app.editorcut.desktop.core.photo.Photo
import app.editorcut.desktop.core.photo.PhotoFormat
import app.editorcut.desktop.photo.ConvertController
import app.editorcut.desktop.photo.PhotoEditorController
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
        ImageComposeScene(width = 1280, height = 1100, content = content).use { scene ->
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
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                        SettingsScreen(
                            AppSettings(themeMode = mode), onSettingsChange = {},
                            engine = EngineUi(
                                ffmpeg = FfmpegStatus.Ready(
                                    FfmpegInstall(File("ff"), File("ff/ffmpeg"), File("ff/ffprobe")),
                                    FfmpegBuild("9.1", listOf("--disable-network"), "LGPL")
                                ),
                                openH264 = if (mode == ThemeMode.Light) OpenH264State.NotInstalled else OpenH264State.Downloading(0.42f),
                                onOpenFfmpegFolder = {}
                            )
                        )
                    }
                }
            }
        }
    }

    /** A colourful 1600 x 1000 test picture (gradient sky, sun, hills). */
    private fun samplePhoto(): Photo {
        val surface = org.jetbrains.skia.Surface.makeRasterN32Premul(1600, 1000)
        val c = surface.canvas
        for (i in 0 until 100) { // sky: blue at the top fading to orange
            val t = i / 99f
            fun mix(a: Int, b: Int) = (a + (b - a) * t).toInt()
            val col = (0xFF shl 24) or (mix(0x2B, 0xF2) shl 16) or (mix(0x58, 0xA6) shl 8) or mix(0x76, 0x5A)
            c.drawRect(org.jetbrains.skia.Rect.makeXYWH(0f, i * 10f, 1600f, 10f), org.jetbrains.skia.Paint().apply { color = col })
        }
        c.drawCircle(1150f, 380f, 120f, org.jetbrains.skia.Paint().apply { color = 0xFFFFE29A.toInt() })
        c.drawCircle(400f, 1400f, 800f, org.jetbrains.skia.Paint().apply { color = 0xFF2F4F3A.toInt() })
        c.drawCircle(1300f, 1500f, 800f, org.jetbrains.skia.Paint().apply { color = 0xFF1E3A2B.toInt() })
        return Photo(surface.makeImageSnapshot(), PhotoFormat.Jpeg, null, 1_000_000)
    }

    @Test
    fun photoEditorAndConvert() {
        for (mode in listOf(ThemeMode.Light, ThemeMode.Dark)) {
            render("photo-empty-${mode.code}") {
                EditorCutTheme(mode) {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    AppShell(AppSettings(themeMode = mode), onSettingsChange = {},
                        nav = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Destination.Photo) },
                        photo = androidx.compose.runtime.remember { PhotoEditorController(scope) })
                }
            }
            for (crop in listOf(false, true)) {
                render("photo-${if (crop) "crop" else "edit"}-${mode.code}") {
                    EditorCutTheme(mode) {
                        val scope = androidx.compose.runtime.rememberCoroutineScope()
                        val photo = androidx.compose.runtime.remember {
                            PhotoEditorController(scope).apply {
                                show(File("sunset.jpg"), samplePhoto(), renderNow = true)
                                if (crop) {
                                    cropAspect = CropAspect.FourThree
                                    commit(edits.copy(crop = CropRect(0.2f, 0.1f, 0.8f, 0.85f), straighten = 4.5f))
                                    cropMode = true
                                }
                            }
                        }
                        AppShell(AppSettings(themeMode = mode), onSettingsChange = {},
                            nav = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Destination.Photo) },
                            photo = photo)
                    }
                }
            }
            render("convert-${mode.code}") {
                EditorCutTheme(mode) {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val convert = androidx.compose.runtime.remember {
                        ConvertController(scope).apply { inputs += listOf(File("C:/Photos/a.jpg"), File("C:/Photos/b.png")); chooseOutput(File("C:/Photos/converted")) }
                    }
                    AppShell(AppSettings(themeMode = mode), onSettingsChange = {},
                        nav = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Destination.Convert) },
                        convert = convert)
                }
            }
        }
    }
}

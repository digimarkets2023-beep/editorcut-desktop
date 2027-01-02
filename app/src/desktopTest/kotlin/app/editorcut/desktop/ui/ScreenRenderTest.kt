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
import app.editorcut.desktop.core.photo.Adjustments
import app.editorcut.desktop.core.photo.CurvePoint
import app.editorcut.desktop.core.photo.Curves
import app.editorcut.desktop.photo.PanelTab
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

    @Test
    fun colourPanels() {
        val curve = listOf(CurvePoint(0f, 0f), CurvePoint(0.3f, 0.22f), CurvePoint(0.7f, 0.8f), CurvePoint(1f, 1f))
        for ((tab, mode) in listOf(PanelTab.Adjust to ThemeMode.Dark, PanelTab.Curves to ThemeMode.Light, PanelTab.Filters to ThemeMode.Dark, PanelTab.Filters to ThemeMode.Light)) {
            render("photo-${tab.name.lowercase()}-${mode.code}") {
                EditorCutTheme(mode) {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val photo = androidx.compose.runtime.remember {
                        PhotoEditorController(scope).apply {
                            show(File("sunset.jpg"), samplePhoto(), renderNow = true)
                            commit(edits.copy(
                                adjust = Adjustments(exposure = 0.1f, contrast = 0.25f, vibrance = 0.3f, vignette = 0.3f),
                                curves = if (tab == PanelTab.Curves) Curves(rgb = curve) else Curves(),
                                look = if (tab == PanelTab.Filters) "tealorange" else null,
                                lookStrength = 0.8f
                            ))
                            panel = tab
                            renderAllNow()
                        }
                    }
                    AppShell(AppSettings(themeMode = mode), onSettingsChange = {},
                        nav = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Destination.Photo) },
                        photo = photo)
                }
            }
        }
    }

    @Test
    fun layersPanel() {
        app.editorcut.desktop.ui.photo.AppFonts.register()
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            render("photo-layers-${mode.code}") {
                EditorCutTheme(mode) {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val photo = androidx.compose.runtime.remember {
                        PhotoEditorController(scope).apply {
                            show(File("sunset.jpg"), samplePhoto(), renderNow = true)
                            val sticker = org.jetbrains.skia.Surface.makeRasterN32Premul(300, 200).run {
                                canvas.clear(0xFFFDD835.toInt())
                                canvas.drawCircle(150f, 100f, 70f, org.jetbrains.skia.Paint().apply { color = 0xFF00897B.toInt() })
                                canvas.drawCircle(150f, 100f, 35f, org.jetbrains.skia.Paint().apply { color = 0xFFFFFFFF.toInt() })
                                makeImageSnapshot()
                            }
                            val pic = app.editorcut.desktop.core.photo.ImageLayer(2, app.editorcut.desktop.core.photo.LayerImage("badge.png", sticker), x = 0.2f, y = 0.25f, scale = 0.8f, rotation = -12f, opacity = 0.9f)
                            val text = app.editorcut.desktop.core.photo.TextLayer(1, text = "Golden hour", outline = true, outlineColor = 0xFF5E35B1.toInt(), x = 0.5f, y = 0.72f, scale = 1.4f, rotation = 4f)
                            commit(edits.copy(layers = listOf(pic, text)))
                            selectedLayer = 1
                            panel = PanelTab.Layers
                            renderAllNow()
                        }
                    }
                    AppShell(AppSettings(themeMode = mode), onSettingsChange = {},
                        nav = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Destination.Photo) },
                        photo = photo)
                }
            }
        }
    }

    @Test
    fun aiPanel() {
        val engine = app.editorcut.desktop.core.ai.AiEngine(app.editorcut.desktop.core.ai.ModelStore(java.nio.file.Files.createTempDirectory("ec-m").toFile()))
        for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
            render("photo-ai-${mode.code}") {
                EditorCutTheme(mode) {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val photo = androidx.compose.runtime.remember {
                        PhotoEditorController(scope, engine).apply {
                            val p = samplePhoto()
                            show(File("sunset.jpg"), p, renderNow = true)
                            // Show a cut-out: the sky made see-through, as after removing the background.
                            val cut = org.jetbrains.skia.Surface.makeRasterN32Premul(p.image.width, p.image.height).run {
                                canvas.clear(0)
                                canvas.save(); canvas.clipRect(org.jetbrains.skia.Rect(0f, 560f, p.image.width.toFloat(), p.image.height.toFloat()))
                                canvas.drawImage(p.image, 0f, 0f); canvas.restore()
                                makeImageSnapshot()
                            }
                            commit(edits.withBase(app.editorcut.desktop.core.photo.LayerImage("Standard", cut)))
                            panel = PanelTab.Ai
                            renderAllNow()
                        }
                    }
                    AppShell(AppSettings(themeMode = mode), onSettingsChange = {},
                        nav = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(Destination.Photo) },
                        photo = photo)
                }
            }
        }
        render("settings-ai-dark") {
            EditorCutTheme(ThemeMode.Dark) {
                val scope = androidx.compose.runtime.rememberCoroutineScope()
                val photo = androidx.compose.runtime.remember { PhotoEditorController(scope, engine) }
                SettingsScreen(AppSettings(themeMode = ThemeMode.Dark), onSettingsChange = {}, photo = photo)
            }
        }
    }

    @Test
    fun aiPlanPanel() {
        val engine = app.editorcut.desktop.core.ai.AiEngine(app.editorcut.desktop.core.ai.ModelStore(java.nio.file.Files.createTempDirectory("ec-m").toFile()))
        for ((mode, where) in listOf(ThemeMode.Light to Destination.Photo, ThemeMode.Dark to Destination.Photo, ThemeMode.Light to Destination.Home)) {
            render("ai-plan-${where.name.lowercase()}-${mode.code}") {
                EditorCutTheme(mode) {
                    val scope = androidx.compose.runtime.rememberCoroutineScope()
                    val photo = androidx.compose.runtime.remember {
                        PhotoEditorController(scope, engine).apply {
                            show(File("sunset.jpg"), samplePhoto(), renderNow = true)
                            panel = PanelTab.Ai
                            if (where == Destination.Photo) {
                                aiPlan!!.type("Remove the car on the left and make it warmer")
                                app.editorcut.desktop.core.ai.edit.AiEditor.planner.plan(aiPlan!!.request).steps.forEach(aiPlan!!::add)
                                aiPlan!!.add(app.editorcut.desktop.core.ai.edit.Step(app.editorcut.desktop.core.ai.edit.EditTool.Recolour, tint = app.editorcut.desktop.core.ai.edit.Tint.Blue))
                            }
                        }
                    }
                    AppShell(AppSettings(themeMode = mode), onSettingsChange = {}, nav = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(where) }, photo = photo)
                }
            }
        }
    }

    /** Every licence text named on the licences screen exists in the project (or in the FFmpeg build). */
    @Test
    fun licencesScreen() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "third_party/licenses").isDirectory }
        val parts = app.editorcut.desktop.legal.LegalParts
        for (f in parts.all.flatMap { it.files }.filter { it.startsWith("legal/") }) {
            val name = f.removePrefix("legal/")
            assertTrue(File(root, name).isFile || File(root, "third_party/licenses/$name").isFile, name)
        }
        assertTrue(parts.forSystem("Mac OS X").none { p -> p.files.any { "mingw" in it || "nv-codec" in it } })
        assertTrue(parts.forSystem("Windows 11").any { p -> p.files.any { "mingw" in it } })
        // And nothing in the folder is forgotten on the screen.
        val named = parts.all.flatMap { it.files }.map { it.substringAfterLast('/') }.toSet()
        File(root, "third_party/licenses").listFiles()!!.forEach { assertTrue(it.name in named, "${it.name} is not on the licences screen") }
        val res = java.nio.file.Files.createTempDirectory("ec-legal").toFile()
        try {
            File(root, "third_party/licenses").copyRecursively(File(res, "legal"))
            File(root, "LICENSE").copyTo(File(res, "legal/LICENSE"))
            assertTrue(parts.read("legal/LICENSE", res)!!.any { "Apache License" in it })
            assertTrue(parts.read(parts.JAVA)!!.any { "GNU General Public License" in it })
            render("licences") { EditorCutTheme(ThemeMode.Light) { androidx.compose.material3.Surface { LicencesScreen({}, res) } } }
        } finally { res.deleteRecursively() }
    }
}

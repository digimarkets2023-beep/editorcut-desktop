package app.editorcut.desktop.ui

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.use
import app.editorcut.desktop.core.designsystem.EditorCutTheme
import app.editorcut.desktop.core.designsystem.ThemeMode
import app.editorcut.desktop.core.designsystem.i18n.Tr
import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.designsystem.i18n.trMessage
import app.editorcut.desktop.settings.AppSettings
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

/** The language files: complete, unbroken, and nothing in them that the app no longer says. */
class LanguagesTest {
    private val place = Regex("\\{\\d\\}")
    private fun rows(code: String) = Tr::class.java.getResourceAsStream("/i18n/$code.tsv")!!.bufferedReader().readLines().filter { it.isNotEmpty() && !it.startsWith("#") }

    @AfterTest
    fun english() = Tr.use("en")

    @Test
    fun everyLanguageHasItsTextsWithTheSamePlaceholders() {
        val wrong = ArrayList<String>()
        for ((code, _) in Tr.languages.filter { it.first != "en" }) {
            val rows = rows(code)
            if (rows.size < 300) wrong += "$code: only ${rows.size} texts"
            val seen = HashSet<String>()
            for (r in rows) {
                val cells = r.split('\t')
                if (cells.size != 2 || cells.any { it.isBlank() }) { wrong += "$code: broken line: $r"; continue }
                val (en, own) = cells
                if (!seen.add(en)) wrong += "$code: twice: $en"
                if (place.findAll(en).map { it.value }.sorted().toList() != place.findAll(own).map { it.value }.sorted().toList()) wrong += "$code: placeholders: $r"
                if (en.endsWith("...") != own.endsWith("...")) wrong += "$code: dots: $r"
                if ('\uFFFD' in own) wrong += "$code: broken letters: $r"
            }
        }
        assertTrue(wrong.isEmpty(), wrong.joinToString("\n"))
    }

    /** A changed English text would lose its translations without a sound. */
    @Test
    fun everyTranslatedTextIsStillInTheApp() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").isFile }
        val code = root.walkTopDown().onEnter { it.name !in setOf("build", ".git", ".gradle", "third_party", "desktopTest") }
            .filter { it.extension == "kt" }.joinToString("\n") { it.readText() }
        val keys = Tr.languages.filter { it.first != "en" }.flatMap { (c, _) -> rows(c).map { it.substringBefore('\t') } }.toSet()
        val gone = keys.filter { k ->
            val literal = k.replace("\"", "\\\"")
            "\"$literal\"" !in code && literal.split(place).filter { it.trim().length > 2 }.let { parts -> parts.isEmpty() || parts.any { it !in code } }
        }
        assertEquals(emptyList(), gone)
    }

    @Test
    fun sentencesFromTheEnginesAreTranslatedToo() {
        Tr.use("de")
        assertEquals("Datei.ecproj ist beschädigt.", trMessage("Datei.ecproj is damaged."))
        assertEquals("Something nobody translated.", trMessage("Something nobody translated."))
        assertNotEquals("Settings", tr("Settings"))
        Tr.use("en")
        assertEquals("Settings", tr("Settings"))
    }

    /** Saves pictures of Home and Settings in scripts that need other fonts or run from right to left. */
    @Test
    fun screensInOtherLanguages() {
        for (code in listOf("de", "ar", "hi", "ja", "ta")) {
            Tr.use(code)
            val s = AppSettings(language = code)
            for (screen in listOf("home", "settings")) ImageComposeScene(1280, 900) {
                EditorCutTheme(ThemeMode.Light) {
                    AppLook(s) {
                        if (screen == "home") AppShell(s, onSettingsChange = {})
                        else androidx.compose.material3.Surface { SettingsScreen(s, onSettingsChange = {}) }
                    }
                }
            }.use { scene ->
                var image = scene.render(0L)
                for (frame in 1..30) image = scene.render(frame * 50_000_000L)
                val png = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
                File("build/screenshots").mkdirs()
                File("build/screenshots/$screen-$code.png").writeBytes(png)
                assertTrue(png.size > 10_000, "$screen in $code is empty")
            }
        }
    }
}

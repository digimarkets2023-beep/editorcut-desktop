package app.editorcut.desktop.settings

import app.editorcut.desktop.core.designsystem.ThemeMode
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SettingsStoreTest {

    private fun tempDir(): File = Files.createTempDirectory("ec-settings").toFile().apply { deleteOnExit() }

    /** An absolute path on whatever OS runs the test (CI runs Windows, macOS and Linux). */
    private val base: String = File(System.getProperty("java.io.tmpdir")).absolutePath

    @Test
    fun missingFileGivesDefaults() {
        assertEquals(AppSettings(), SettingsStore(File(tempDir(), "none")).load())
    }

    @Test
    fun saveThenLoadRoundTripsAndLeavesNoTempFile() {
        val dir = tempDir()
        val store = SettingsStore(dir)
        ThemeMode.entries.forEach {
            store.save(AppSettings(themeMode = it))
            assertEquals(it, store.load().themeMode)
        }
        assertFalse(File(dir, "settings.properties.tmp").exists())
    }

    @Test
    fun corruptFileGivesDefaults() {
        val dir = tempDir()
        File(dir, "settings.properties").writeBytes(byteArrayOf(0, 1, 2) + "theme=\\uZZZZ".toByteArray())
        assertEquals(AppSettings(), SettingsStore(dir).load())
    }

    @Test
    fun oversizedFileGivesDefaults() {
        val dir = tempDir()
        File(dir, "settings.properties").writeText("theme=dark\n" + "#".repeat(70 * 1024))
        assertEquals(AppSettings(), SettingsStore(dir).load())
    }

    @Test
    fun noFolderMeansNothingIsSaved() {
        val store = SettingsStore(null)
        store.save(AppSettings(themeMode = ThemeMode.Dark))
        assertEquals(AppSettings(), store.load())
    }

    @Test
    fun configDirFollowsEachOs() {
        val appData = File(base, "Roaming").path
        assertEquals(File(appData, "EditorCut Desktop"),
            AppDirs.configDir("Windows 11", { if (it == "APPDATA") appData else null }, base))
        assertEquals(File(File(base, "AppData/Roaming").path, "EditorCut Desktop"),
            AppDirs.configDir("Windows 11", { null }, base))
        assertEquals(File(base, "Library/Application Support/EditorCut Desktop"),
            AppDirs.configDir("Mac OS X", { null }, base))
        assertEquals(File(File(base, ".config").path, "editorcut-desktop"),
            AppDirs.configDir("Linux", { null }, base))
        val xdg = File(base, "xdg").path
        assertEquals(File(xdg, "editorcut-desktop"),
            AppDirs.configDir("Linux", { if (it == "XDG_CONFIG_HOME") xdg else null }, base))
    }

    @Test
    fun relativeOrMissingLocationsAreRejected() {
        // A relative XDG_CONFIG_HOME / APPDATA is ignored and the home folder is used instead.
        assertEquals(File(File(base, ".config").path, "editorcut-desktop"),
            AppDirs.configDir("Linux", { if (it == "XDG_CONFIG_HOME") "relative/dir" else null }, base))
        assertEquals(File(File(base, "AppData/Roaming").path, "EditorCut Desktop"),
            AppDirs.configDir("Windows 11", { if (it == "APPDATA") "rel" else null }, base))
        // No usable home folder at all: nothing is saved.
        assertNull(AppDirs.configDir("Linux", { null }, ""))
        assertNull(AppDirs.configDir("Windows 11", { if (it == "APPDATA") "rel" else null }, ""))
        assertNull(AppDirs.configDir("Mac OS X", { null }, "relative"))
    }

    @Test
    fun dataDirFollowsEachOs() {
        val local = File(base, "Local").path
        assertEquals(File(local, "EditorCut Desktop Data"),
            AppDirs.dataDir("Windows 11", { if (it == "LOCALAPPDATA") local else null }, base))
        assertEquals(File(File(base, "AppData/Local").path, "EditorCut Desktop Data"),
            AppDirs.dataDir("Windows 11", { if (it == "LOCALAPPDATA") "rel" else null }, base))
        assertEquals(File(base, "Library/Application Support/EditorCut Desktop"), AppDirs.dataDir("Mac OS X", { null }, base))
        assertEquals(File(File(base, ".local/share").path, "editorcut-desktop"), AppDirs.dataDir("Linux", { null }, base))
        assertNull(AppDirs.dataDir("Linux", { null }, ""))
    }

    @Test
    fun motionMascotAndLanguageAreKept() {
        val dir = tempDir()
        val wanted = AppSettings(motion = MotionMode.Off, mascot = false, language = "hi")
        SettingsStore(dir).save(wanted)
        assertEquals(wanted, SettingsStore(dir).load())
        // A language the app does not know falls back to the computer's own.
        SettingsStore(dir).save(wanted.copy(language = "xx"))
        assertEquals("", SettingsStore(dir).load().language)
    }

    @Test
    fun motionFollowsTheComputerUnlessSetByHand() {
        assertEquals(listOf(false, true), listOf(true, false).map(MotionMode.System::isOn))
        assertEquals(listOf(true, true), listOf(true, false).map(MotionMode.On::isOn))
        assertEquals(listOf(false, false), listOf(true, false).map(MotionMode.Off::isOn))
    }
}

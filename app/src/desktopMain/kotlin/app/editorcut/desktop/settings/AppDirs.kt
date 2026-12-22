package app.editorcut.desktop.settings

import java.io.File

/** Per-user folders for settings and data, following each operating system's convention. */
object AppDirs {
    private const val APP_FOLDER = "EditorCut Desktop"
    /**
     * Never the same as the program's own folder: Windows installs the app to
     * "AppData/Local/EditorCut Desktop" and deletes that whole folder on every update and uninstall.
     */
    private const val WINDOWS_DATA_FOLDER = "EditorCut Desktop Data"

    /**
     * The settings folder, or null if no safe absolute location is known (then nothing is saved,
     * rather than writing into whatever the current folder happens to be).
     */
    fun configDir(
        os: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home").orEmpty()
    ): File? {
        fun absolute(path: String?) = path?.takeIf { it.isNotBlank() && File(it).isAbsolute }
        val homeDir = absolute(home)
        val lower = os.lowercase()
        return when {
            lower.startsWith("windows") ->
                (absolute(env("APPDATA")) ?: homeDir?.let { File(it, "AppData/Roaming").path })
                    ?.let { File(it, APP_FOLDER) }
            lower.startsWith("mac") ->
                homeDir?.let { File(it, "Library/Application Support/$APP_FOLDER") }
            else ->
                // XDG spec: a relative XDG_CONFIG_HOME must be ignored.
                (absolute(env("XDG_CONFIG_HOME")) ?: homeDir?.let { File(it, ".config").path })
                    ?.let { File(it, "editorcut-desktop") }
        }
    }

    /**
     * Folder for downloaded data (codecs, later AI models): not roamed between computers on Windows.
     * Null if no safe absolute location is known.
     */
    fun dataDir(
        os: String = System.getProperty("os.name").orEmpty(),
        env: (String) -> String? = System::getenv,
        home: String = System.getProperty("user.home").orEmpty()
    ): File? {
        fun absolute(path: String?) = path?.takeIf { it.isNotBlank() && File(it).isAbsolute }
        val homeDir = absolute(home)
        val lower = os.lowercase()
        return when {
            lower.startsWith("windows") ->
                (absolute(env("LOCALAPPDATA")) ?: homeDir?.let { File(it, "AppData/Local").path })
                    ?.let { File(it, WINDOWS_DATA_FOLDER) }
            lower.startsWith("mac") ->
                homeDir?.let { File(it, "Library/Application Support/$APP_FOLDER") }
            else ->
                (absolute(env("XDG_DATA_HOME")) ?: homeDir?.let { File(it, ".local/share").path })
                    ?.let { File(it, "editorcut-desktop") }
        }
    }
}

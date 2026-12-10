package app.editorcut.desktop.settings

import app.editorcut.desktop.core.designsystem.ThemeMode
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/** App settings, saved as a small text file in the user's config folder. */
data class AppSettings(val themeMode: ThemeMode = ThemeMode.System)

/** [dir] is null when no safe config folder exists; settings then live only in memory. */
class SettingsStore(private val dir: File?) {

    fun load(): AppSettings {
        val f = dir?.let { File(it, FILE_NAME) } ?: return AppSettings()
        return runCatching {
            // Read at most MAX_BYTES + 1 so a huge file is rejected without loading it.
            val bytes = f.inputStream().use { it.readNBytes(MAX_BYTES + 1) }
            if (bytes.size > MAX_BYTES) return AppSettings()
            val props = Properties().apply { load(ByteArrayInputStream(bytes)) }
            AppSettings(themeMode = ThemeMode.fromCode(props.getProperty(KEY_THEME)))
        }.getOrDefault(AppSettings())
    }

    /**
     * Writes to a temporary file, flushes it to disk, then swaps it in, so a crash or power cut
     * never leaves a half-written settings file. Throws if the folder cannot be written.
     */
    fun save(settings: AppSettings) {
        val d = dir ?: return
        check(d.isDirectory || d.mkdirs()) { "Cannot create $d" }
        val props = Properties().apply { setProperty(KEY_THEME, settings.themeMode.code) }
        val tmp = File(d, "$FILE_NAME.tmp")
        val target = File(d, FILE_NAME)
        try {
            FileOutputStream(tmp).use {
                props.store(it, "EditorCut Desktop settings")
                it.fd.sync()
            }
            try {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } finally {
            tmp.delete() // no-op after a successful move
        }
    }

    private companion object {
        const val FILE_NAME = "settings.properties"
        const val KEY_THEME = "theme"
        const val MAX_BYTES = 64 * 1024
    }
}

package app.editorcut.desktop.ui

import app.editorcut.desktop.core.designsystem.i18n.tr
import app.editorcut.desktop.core.photo.PhotoFormat
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.net.URI
import javax.swing.JFileChooser
import javax.swing.JOptionPane

/** Native open/save dialogs. Call from the UI thread. */
object FileDialogs {
    private val isWindows = System.getProperty("os.name").lowercase().startsWith("windows")

    private fun photoFilter(d: FileDialog) {
        val exts = PhotoFormat.readableExtensions
        d.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in exts }
        // Windows ignores the filter above; a wildcard file name works there instead.
        if (isWindows) d.file = exts.joinToString(";") { "*.$it" }
    }

    /** Videos that FFmpeg reads (plus every photo type) for the video timeline. */
    val videoExtensions = setOf("mp4", "m4v", "mov", "mkv", "webm", "avi", "wmv", "flv", "3gp", "3g2", "mts", "m2ts", "ts", "mpg", "mpeg", "ogv", "gif", "mxf", "vob")

    fun openMedia(parent: Frame?, startDir: File? = null): List<File> {
        val d = FileDialog(parent, tr("Add videos and photos"), FileDialog.LOAD)
        d.isMultipleMode = true
        startDir?.takeIf { it.isDirectory }?.let { d.directory = it.absolutePath }
        val exts = videoExtensions + PhotoFormat.readableExtensions
        d.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in exts }
        if (isWindows) d.file = exts.joinToString(";") { "*.$it" }
        d.isVisible = true
        return d.files.orEmpty().toList()
    }

    /** Sound files, plus videos (their sound is used). */
    val audioExtensions = setOf("mp3", "m4a", "aac", "wav", "flac", "ogg", "oga", "opus", "wma", "aif", "aiff", "mka", "ac3", "amr") + videoExtensions

    fun openAudio(parent: Frame?, startDir: File? = null, title: String = tr("Add music or sound"), multiple: Boolean = true): List<File> {
        val d = FileDialog(parent, title, FileDialog.LOAD)
        d.isMultipleMode = multiple
        startDir?.takeIf { it.isDirectory }?.let { d.directory = it.absolutePath }
        d.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in audioExtensions }
        if (isWindows) d.file = audioExtensions.joinToString(";") { "*.$it" }
        d.isVisible = true
        return d.files.orEmpty().toList()
    }

    /** Where to save a video; the extension is set to [extension]. Null if cancelled. */
    private val isWindowsOrMac = System.getProperty("os.name").lowercase().let { it.startsWith("windows") || it.startsWith("mac") }

    private fun saveMedia(parent: Frame?, title: String, suggested: File, extension: String, known: Set<String>): File? {
        val d = FileDialog(parent, title, FileDialog.SAVE)
        d.directory = suggested.parentFile?.absolutePath
        d.file = suggested.name
        d.isVisible = true
        val name = d.file ?: return null
        val dir = d.directory ?: return null
        val chosen = File(dir, name)
        val ext = chosen.name.substringAfterLast('.', "").lowercase()
        val final = if (ext == extension) chosen
        else File(chosen.parentFile, (if (ext in known) chosen.name.substringBeforeLast('.') else chosen.name.removeSuffix(".")) + ".$extension")
        // Windows and macOS dialogs ask about replacing the name they show; Linux ones may not.
        val dialogAsked = final == chosen && isWindowsOrMac
        if (final.exists() && !dialogAsked) {
            val answer = JOptionPane.showConfirmDialog(
                parent, tr("\"{0}\" already exists. Replace it?", final.name), tr("Replace file?"),
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE
            )
            if (answer != JOptionPane.YES_OPTION) return null
        }
        return final
    }

    fun saveVideo(parent: Frame?, suggested: File, extension: String): File? =
        saveMedia(parent, tr("Export video"), suggested, extension, videoExtensions)

    fun saveSound(parent: Frame?, suggested: File, extension: String): File? =
        saveMedia(parent, tr("Save sound as"), suggested, extension, audioExtensions)

    fun openDocuments(parent: Frame?, extensions: Set<String>, multiple: Boolean, startDir: File? = null, title: String): List<File> {
        val d = FileDialog(parent, title, FileDialog.LOAD)
        d.isMultipleMode = multiple
        startDir?.takeIf { it.isDirectory }?.let { d.directory = it.absolutePath }
        d.setFilenameFilter { _, name -> name.substringAfterLast('.', "").lowercase() in extensions }
        if (isWindows) d.file = extensions.joinToString(";") { "*.$it" }
        d.isVisible = true
        return d.files.orEmpty().toList()
    }

    fun saveDocument(parent: Frame?, suggested: File, title: String): File? =
        saveMedia(parent, title, suggested, suggested.extension, setOf("pdf", "txt", "md", "markdown", "docx"))

    fun openProject(parent: Frame?, startDir: File? = null): File? {
        val d = FileDialog(parent, tr("Open video project"), FileDialog.LOAD)
        startDir?.takeIf { it.isDirectory }?.let { d.directory = it.absolutePath }
        d.setFilenameFilter { _, name -> name.lowercase().endsWith(".ecproj") }
        if (isWindows) d.file = "*.ecproj"
        d.isVisible = true
        return d.files.orEmpty().firstOrNull()
    }

    fun saveProject(parent: Frame?, suggested: File): File? =
        saveMedia(parent, tr("Save video project"), suggested, "ecproj", setOf("ecproj"))

    fun openPhotos(parent: Frame?, multiple: Boolean, startDir: File? = null): List<File> {
        val d = FileDialog(parent, if (multiple) tr("Choose photos") else tr("Open photo"), FileDialog.LOAD)
        d.isMultipleMode = multiple
        startDir?.takeIf { it.isDirectory }?.let { d.directory = it.absolutePath }
        photoFilter(d)
        d.isVisible = true
        return d.files.orEmpty().toList()
    }

    /** Returns the chosen file with the right extension for [format], or null if cancelled. */
    fun savePhoto(parent: Frame?, suggested: File, format: PhotoFormat): File? {
        val d = FileDialog(parent, tr("Save photo as {0}", format.label), FileDialog.SAVE)
        d.directory = suggested.parentFile?.absolutePath
        d.file = suggested.name
        d.isVisible = true
        val name = d.file ?: return null
        val dir = d.directory ?: return null
        val chosen = File(dir, name)
        val final = withExtension(chosen, format)
        // The dialog only asked about replacing the name as typed; ask again if the extension we
        // added makes it an existing file (for example the original photo).
        if (final != chosen && final.exists()) {
            val answer = JOptionPane.showConfirmDialog(
                parent, tr("\"{0}\" already exists. Replace it?", final.name), tr("Replace file?"),
                JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE
            )
            if (answer != JOptionPane.YES_OPTION) return null
        }
        return final
    }

    /** Gives [file] the extension of [format], replacing another photo extension ("a.png" as JPEG -> "a.jpg"). */
    fun withExtension(file: File, format: PhotoFormat): File {
        val ext = file.name.substringAfterLast('.', "").lowercase()
        if (ext in format.extensions) return file
        val base = if (ext in PhotoFormat.readableExtensions) file.name.substringBeforeLast('.') else file.name.removeSuffix(".")
        return File(file.parentFile, base + "." + format.extension)
    }

    fun chooseFolder(parent: Frame?, title: String, start: File?): File? {
        val c = JFileChooser(start)
        c.dialogTitle = title
        c.fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
        c.isAcceptAllFileFilterUsed = false
        return if (c.showDialog(parent, tr("Choose")) == JFileChooser.APPROVE_OPTION) c.selectedFile else null
    }

    /** Files from a drag-and-drop ("file:" URIs only). */
    fun droppedFiles(uris: List<String>): List<File> = uris.mapNotNull { u ->
        runCatching { URI(u).takeIf { it.scheme == "file" }?.let { File(it) } }.getOrNull()
    }
}

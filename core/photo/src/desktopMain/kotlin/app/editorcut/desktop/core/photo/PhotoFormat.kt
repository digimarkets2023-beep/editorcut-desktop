package app.editorcut.desktop.core.photo

/**
 * Photo formats the app reads and writes.
 *
 * @property quality the encoder has a quality setting (lossy).
 * @property alpha transparency is kept.
 * @property metadata camera details (EXIF) can be written.
 */
enum class PhotoFormat(
    val label: String,
    val extensions: List<String>,
    val canWrite: Boolean,
    val quality: Boolean,
    val alpha: Boolean,
    val metadata: Boolean
) {
    Jpeg("JPEG", listOf("jpg", "jpeg", "jpe", "jfif"), canWrite = true, quality = true, alpha = false, metadata = true),
    Png("PNG", listOf("png"), canWrite = true, quality = false, alpha = true, metadata = true),
    Webp("WebP", listOf("webp"), canWrite = true, quality = true, alpha = true, metadata = true),
    Bmp("BMP", listOf("bmp", "dib"), canWrite = true, quality = false, alpha = false, metadata = false),
    Gif("GIF", listOf("gif"), canWrite = true, quality = false, alpha = true, metadata = false),
    Tiff("TIFF", listOf("tif", "tiff"), canWrite = true, quality = false, alpha = true, metadata = false),
    Ico("ICO", listOf("ico"), canWrite = false, quality = false, alpha = true, metadata = false);

    val extension: String get() = extensions.first()

    companion object {
        val writable: List<PhotoFormat> = entries.filter { it.canWrite }

        /** Every extension the app opens, for file dialogs and folder scans. */
        val readableExtensions: Set<String> = entries.flatMap { it.extensions }.toSet()

        fun fromExtension(name: String): PhotoFormat? {
            val ext = name.substringAfterLast('.', "").lowercase()
            return entries.firstOrNull { ext in it.extensions }
        }

        /**
         * Detects the format from the file's first bytes. The file name is never trusted:
         * a renamed file is still read as what it really is.
         */
        fun sniff(head: ByteArray): PhotoFormat? {
            fun at(i: Int) = if (i < head.size) head[i].toInt() and 0xFF else -1
            fun ascii(i: Int, s: String) = s.indices.all { at(i + it) == s[it].code }
            return when {
                at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF -> Jpeg
                at(0) == 0x89 && ascii(1, "PNG\r\n") -> Png
                ascii(0, "RIFF") && ascii(8, "WEBP") -> Webp
                ascii(0, "GIF87a") || ascii(0, "GIF89a") -> Gif
                ascii(0, "BM") && head.size >= 26 -> Bmp
                ascii(0, "II") && at(2) == 42 && at(3) == 0 -> Tiff
                ascii(0, "MM") && at(2) == 0 && at(3) == 42 -> Tiff
                at(0) == 0 && at(1) == 0 && at(2) == 1 && at(3) == 0 -> Ico
                else -> null
            }
        }
    }
}

package app.editorcut.desktop.core.documents

import app.editorcut.desktop.core.photo.PhotoIo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.rendering.PDFRenderer
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import kotlin.math.sqrt

/** Pictures, words and links of pages for the screen, with a small memory. */
class PageImages(private val fileOf: (String) -> File) {
    private class Memory<T>(private val most: Long, private val weight: (T) -> Long) : LinkedHashMap<String, T>(16, 0.75f, true) {
        private var used = 0L
        @Synchronized fun find(key: String): T? = get(key)
        @Synchronized fun keep(key: String, value: T) {
            put(key, value)?.let { used -= weight(it) }
            used += weight(value)
            // Dropped pictures may still be on the screen: the garbage collector frees them, not we.
            while (used > most && this.size > 1) { val first = entries.iterator().next(); used -= weight(first.value); remove(first.key) }
        }
        @Synchronized fun latest(prefix: String): T? = entries.filter { it.key.startsWith(prefix) }.lastOrNull()?.value
        @Synchronized fun forget() { clear(); used = 0 }
    }

    private val pages = Memory<Image>(160L * 1024 * 1024) { it.width.toLong() * it.height * 4 }
    private val pictures = Memory<Image>(80L * 1024 * 1024) { it.width.toLong() * it.height * 4 }
    private val words = Memory<List<Word>>(40) { 1 }
    private val links = Memory<List<WebLink>>(40) { 1 }
    private val drawing = Mutex()
    private val reading = Mutex()
    private var open: Pair<String, PDDocument>? = null

    /** What is there already, also in another size (shown until the sharp one is ready). */
    fun ready(page: DocPage): Image? = key(page)?.let { pages.latest("$it@") }

    suspend fun page(page: DocPage, width: Int): Image? {
        val name = "${key(page) ?: return null}@$width"
        pages.find(name)?.let { return it }
        return withContext(Dispatchers.Default) {
            drawing.withLock {
                currentCoroutineContext().ensureActive() // scrolled past meanwhile
                pages.find(name) ?: render(fileOf(page.source!!), page.index, page.width, page.height, width)?.also { pages.keep(name, it) }
            }
        }
    }

    private fun key(page: DocPage): String? = page.source?.let { "$it#${page.index}" }

    fun picture(file: String): Image? = pictures.find(file) ?: runCatching { PhotoIo.read(fileOf(file)).image }.getOrNull()?.also { pictures.keep(file, it) }

    suspend fun words(page: DocPage): List<Word> = read(words, page) { PdfFile.words(it, page.index) }

    suspend fun links(page: DocPage): List<WebLink> = read(links, page) { PdfFile.links(it, page.index) }

    private suspend fun <T : Any> read(memory: Memory<List<T>>, page: DocPage, get: (PDDocument) -> List<T>): List<T> {
        val name = key(page) ?: return emptyList()
        memory.find(name)?.let { return it }
        return withContext(Dispatchers.IO) {
            reading.withLock { memory.find(name) ?: runCatching { get(document(page.source!!)) }.getOrDefault(emptyList()).also { memory.keep(name, it) } }
        }
    }

    private fun document(source: String): PDDocument {
        open?.let { (name, doc) -> if (name == source) return doc; runCatching { doc.close() } }
        open = null
        return PdfFile.load(fileOf(source)).also { open = source to it }
    }

    /** Waits for work under way, then lets go of every file. */
    suspend fun close() = withContext(Dispatchers.IO) {
        drawing.withLock { Pdfium.close(); pages.forget(); pictures.forget() }
        reading.withLock { runCatching { open?.second?.close() }; open = null; words.forget(); links.forget() }
    }

    companion object {
        private const val MAX_PIXELS = 12_000_000f

        /** PDFium first, PDFBox if that cannot read the file. Keeps the shape and a bearable size, also for a page 10 metres long. */
        fun render(file: File, index: Int, pageW: Float, pageH: Float, width: Int): Image? {
            var w = width.toFloat()
            var h = w * pageH / pageW
            if (w * h > MAX_PIXELS) { val less = sqrt(MAX_PIXELS / (w * h)); w *= less; h *= less }
            val x = w.toInt().coerceAtLeast(1)
            val y = h.toInt().coerceIn(1, 30_000)
            return runCatching { Pdfium.render(file, index, x, y) }.getOrNull() ?: runCatching { withPdfBox(file, index, x / pageW) }.getOrNull()
        }

        internal fun withPdfBox(file: File, index: Int, scale: Float): Image = PdfFile.load(file).use { doc ->
            val b = PDFRenderer(doc).renderImage(index, scale)
            val px = b.getRGB(0, 0, b.width, b.height, null, 0, b.width)
            val bytes = ByteArray(px.size * 4)
            for (i in px.indices) { val c = px[i]; bytes[i * 4] = c.toByte(); bytes[i * 4 + 1] = (c shr 8).toByte(); bytes[i * 4 + 2] = (c shr 16).toByte(); bytes[i * 4 + 3] = -1 }
            Image.makeRaster(ImageInfo(b.width, b.height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB), bytes, b.width * 4)
        }
    }
}

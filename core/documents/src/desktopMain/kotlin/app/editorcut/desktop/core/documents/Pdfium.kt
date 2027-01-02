package app.editorcut.desktop.core.documents

import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorSpace
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File

/**
 * Pictures of PDF pages, drawn by PDFium (Google's viewer, built without JavaScript and XFA). Only the handful of its
 * functions needed for that are used. PDFium may only be used by one thread at a time, so everything here takes turns.
 */
object Pdfium {
    private var library: NativeLibrary? = null
    private var failed = false
    private var open: Triple<String, Long, Pointer>? = null

    private fun folder(): File? = (System.getProperty("editorcut.pdfium.dir")?.let(::File)
        ?: System.getProperty("compose.application.resources.dir")?.let { File(it, "pdfium") })?.takeIf { it.isDirectory }

    private fun load(): NativeLibrary? {
        if (library == null && !failed) {
            // By full path only: never a library of the same name from somewhere else on the computer.
            val file = folder()?.let { dir -> listOf("pdfium.dll", "libpdfium.so", "libpdfium.dylib").map { File(dir, it) }.firstOrNull(File::isFile) }
            library = runCatching { file?.let { f -> NativeLibrary.getInstance(f.absolutePath).also { it.call("FPDF_InitLibrary") } } }.getOrNull()
            failed = library == null
        }
        return library
    }

    val isReady: Boolean @Synchronized get() = load() != null

    private fun NativeLibrary.call(name: String, vararg args: Any?) = getFunction(name).invokeVoid(args)
    private fun NativeLibrary.pointer(name: String, vararg args: Any?): Pointer? = getFunction(name).invokePointer(args)
    private fun NativeLibrary.int(name: String, vararg args: Any?): Int = getFunction(name).invokeInt(args)

    /** The page as it is shown, [width] x [height] pixels on white, or null if PDFium is missing or cannot read it. */
    @Synchronized
    fun render(file: File, index: Int, width: Int, height: Int): Image? {
        val lib = load() ?: return null
        val doc = document(lib, file) ?: return null
        val page = lib.pointer("FPDF_LoadPage", doc, index) ?: return null
        try {
            val stride = width * 4
            Memory(stride.toLong() * height).use { pixels ->
                val bitmap = lib.pointer("FPDFBitmap_CreateEx", width, height, BGRA, pixels, stride) ?: return null
                try {
                    lib.call("FPDFBitmap_FillRect", bitmap, 0, 0, width, height, -1)
                    lib.call("FPDF_RenderPageBitmap", bitmap, page, 0, 0, width, height, 0, WITH_ANNOTATIONS)
                } finally {
                    lib.call("FPDFBitmap_Destroy", bitmap)
                }
                val bytes = pixels.getByteArray(0, stride * height)
                return Image.makeRaster(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE, ColorSpace.sRGB), bytes, stride)
            }
        } finally {
            lib.call("FPDF_ClosePage", page)
        }
    }

    /** The last file stays open: scrolling through it is then much faster. */
    private fun document(lib: NativeLibrary, file: File): Pointer? {
        open?.let { (path, time, doc) ->
            if (path == file.path && time == file.lastModified()) return doc
            lib.call("FPDF_CloseDocument", doc)
            open = null
        }
        // PDFium wants the path as UTF-8 on every system.
        val doc = lib.pointer("FPDF_LoadDocument", (file.absolutePath + "\u0000").toByteArray(), null) ?: return null
        open = Triple(file.path, file.lastModified(), doc)
        return doc
    }

    /** Lets go of the open file, so it can be deleted. */
    @Synchronized
    fun close() {
        val lib = library ?: return
        open?.let { lib.call("FPDF_CloseDocument", it.third) }
        open = null
    }

    private const val BGRA = 4
    private const val WITH_ANNOTATIONS = 1
}

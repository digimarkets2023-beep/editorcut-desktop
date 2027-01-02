package app.editorcut.desktop.core.documents

import org.apache.pdfbox.pdmodel.PDResources
import org.apache.pdfbox.pdmodel.graphics.blend.BlendMode
import org.apache.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Surface
import java.awt.Color
import java.awt.RenderingHints
import java.awt.Shape
import java.awt.geom.PathIterator
import java.awt.image.BufferedImage
import org.apache.pdfbox.cos.COSArray
import org.apache.pdfbox.cos.COSDictionary
import org.apache.pdfbox.cos.COSName
import org.apache.pdfbox.pdmodel.PDDocument
import org.apache.pdfbox.pdmodel.PDDocumentInformation
import org.apache.pdfbox.pdmodel.PDPage
import org.apache.pdfbox.pdmodel.PDPageContentStream
import org.apache.pdfbox.pdmodel.common.PDRectangle
import org.apache.pdfbox.pdmodel.encryption.AccessPermission
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import org.apache.pdfbox.pdmodel.interactive.form.PDCheckBox
import org.apache.pdfbox.pdmodel.interactive.form.PDField
import org.apache.pdfbox.pdmodel.interactive.form.PDRadioButton
import org.apache.pdfbox.util.Matrix as PdfMatrix
import java.io.File
import kotlin.math.max

/** How the copy is written. [pages] are positions in the document; null = all. */
data class WriteOptions(
    val pages: List<Int>? = null,
    /** 0 = pictures stay as they are; otherwise the longest side in pixels. */
    val pictureSide: Int = 0,
    val password: String = "",
    val removeHidden: Boolean = false,
    /** The form can no longer be changed, but its values stay visible. */
    val lockForm: Boolean = false
)

/** Writes the edited document as a new PDF. The original pages stay as they were under the ink: their text can still be selected. */
class PdfWriter(private val folder: File) {

    /** [onProgress] gets 0..1 and may throw to cancel. */
    fun write(doc: EditDoc, out: File, options: WriteOptions, onProgress: (Float) -> Unit) {
        val wanted = (options.pages ?: doc.pages.indices.toList()).mapNotNull { doc.pages.getOrNull(it) }
        require(wanted.isNotEmpty())
        val main = wanted.firstOrNull { it.source != null }?.source
        val open = HashMap<String, PDDocument>()
        val result = main?.let { PdfFile.load(File(folder, it)) } ?: PDDocument()
        try {
            // Filled fields that must be painted, for every file the pages come from.
            val filled = HashMap<String, Filled>()
            fun fill(source: String, file: PDDocument, lock: Boolean) {
                filled[source] = fillForm(file, doc.form.filterKeys { it.startsWith("$source|") }.mapKeys { it.key.substringAfter('|') }, lock)
            }
            main?.let { fill(it, result, options.lockForm) }

            val originals = result.pages.toList().onEach(::keepInherited)
            val used = HashSet<Int>()
            val finals = wanted.map { page ->
                val target = when {
                    page.source == null -> PDPage(PDRectangle(page.width, page.height))
                    page.source == main -> originals.getOrNull(page.index)
                        ?.let { if (used.add(page.index)) it else copyOf(result, it) } ?: PDPage(PDRectangle(page.width, page.height))
                    else -> {
                        val other = open.getOrPut(page.source!!) { PdfFile.load(File(folder, page.source!!)).also { f -> fill(page.source!!, f, lock = true) } }
                        copyOf(result, other.getPage(page.index).also(::keepInherited))
                    }
                }
                page to target
            }
            // Every old page out, the wanted ones in, in the new order.
            originals.forEach(result.pages::remove)
            finals.forEach { (_, page) -> result.addPage(page) }
            if (used.size < originals.size) forgetRemovedPages(result, finals.mapTo(HashSet()) { it.second.cosObject })

            val boxes = HashMap<String, List<FormBox>>()
            finals.forEachIndexed { i, (page, target) ->
                onProgress(0.05f + 0.75f * i / finals.size)
                val written = filled[page.source]
                val drawFields = if (written == null || written.paint.isEmpty()) emptyList()
                else boxes.getOrPut(page.source!!) { PdfFile.formOf(File(folder, page.source!!)) }.filter { it.page == page.index && it.name in written.paint }
                val number = if (doc.pageNumbers) "${i + 1} / ${finals.size}" else null
                overlay(result, target, page, doc, number, drawFields, written?.values.orEmpty())
                if (page.turn != 0) target.rotation = Math.floorMod(target.rotation + page.turn * 90, 360)
            }
            if (options.pictureSide > 0) shrinkPictures(result, options.pictureSide) { onProgress(0.8f + 0.12f * it) }

            PdfFile.removeActiveContent(result)
            if (options.removeHidden) {
                result.documentInformation = PDDocumentInformation()
                result.document.trailer.removeItem(COSName.INFO)
                result.documentCatalog.cosObject.removeItem(COSName.METADATA)
                result.pages.forEach { it.cosObject.removeItem(COSName.METADATA); it.cosObject.removeItem(COSName.getPDFName("PieceInfo")) }
            }
            if (options.password.isNotEmpty()) {
                result.protect(
                    StandardProtectionPolicy(options.password, options.password, AccessPermission()).apply {
                        encryptionKeyLength = 256
                        isPreferAES = true
                    }
                )
            } else {
                result.isAllSecurityToBeRemoved = true
            }
            onProgress(0.94f)
            result.save(out)
            onProgress(1f)
        } finally {
            runCatching { result.close() }
            open.values.forEach { runCatching { it.close() } }
        }
    }

    /** Size, rotation and fonts can be written on the page's parent; they would be lost when the page moves. */
    private fun keepInherited(page: PDPage) {
        page.resources = page.resources ?: org.apache.pdfbox.pdmodel.PDResources()
        page.mediaBox = page.mediaBox
        page.cropBox = page.cropBox
        page.rotation = page.rotation
    }

    private fun copyOf(result: PDDocument, page: PDPage): PDPage = result.importPage(page).also { copy ->
        result.pages.remove(copy) // importPage puts it at the end; it gets its place later
        copy.resources = page.resources
        // The copy must not share form boxes with the first one.
        copy.annotations = copy.annotations.filterNot { it is PDAnnotationWidget }
    }

    /** Words and pictures of deleted pages must really be gone from the saved file. */
    private fun forgetRemovedPages(doc: PDDocument, kept: Set<COSDictionary>) {
        val catalog = doc.documentCatalog.cosObject
        listOf("Outlines", "Dests", "Names", "StructTreeRoot", "MarkInfo", "Threads", "PageLabels").forEach { catalog.removeItem(COSName.getPDFName(it)) }
        val pageKey = COSName.P
        doc.documentCatalog.getAcroForm(null)?.let { form ->
            val widgetsKept = HashSet<COSDictionary>()
            doc.pages.forEach { page ->
                (page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray)?.forEach { item ->
                    ((item as? org.apache.pdfbox.cos.COSObject)?.`object` ?: item).let { if (it is COSDictionary) widgetsKept += it }
                }
            }
            form.fields = form.fields.filter { field -> fieldOn(field, widgetsKept) }
        }
        doc.pages.forEach { page ->
            page.cosObject.removeItem(COSName.B)
            page.cosObject.removeItem(COSName.getPDFName("StructParents"))
            page.annotations = page.annotations.filter { note ->
                val target = note.cosObject.getDictionaryObject(pageKey) as? COSDictionary
                if (target != null && target !in kept) note.cosObject.removeItem(pageKey)
                // jumps to a page that is no longer there
                val jump = (note.cosObject.getDictionaryObject(COSName.DEST) as? COSArray)
                    ?: ((note.cosObject.getDictionaryObject(COSName.A) as? COSDictionary)?.getDictionaryObject(COSName.D) as? COSArray)
                val to = jump?.takeIf { it.size() > 0 }?.getObject(0)
                to !is COSDictionary || to in kept
            }
        }
    }

    private fun fieldOn(field: PDField, widgets: Set<COSDictionary>): Boolean =
        if (field is org.apache.pdfbox.pdmodel.interactive.form.PDNonTerminalField) field.children.any { fieldOn(it, widgets) }
        else field.widgets.any { it.cosObject in widgets }

    /** [paint]: fields whose value must be painted, because the form's own font cannot write these letters. */
    private class Filled(val paint: Set<String>, val values: Map<String, String>)

    private fun fillForm(doc: PDDocument, values: Map<String, String>, lock: Boolean): Filled {
        val form = doc.documentCatalog.getAcroForm(null) ?: return Filled(emptySet(), emptyMap())
        val paint = HashSet<String>()
        values.forEach { (name, value) ->
            val field = runCatching { form.getField(name) }.getOrNull() ?: return@forEach
            val ok = runCatching {
                when (field) {
                    is PDCheckBox -> if (value == MarkPainter.OFF || value.isEmpty()) field.unCheck() else field.setValue(value)
                    is PDRadioButton -> field.setValue(value.ifEmpty { MarkPainter.OFF })
                    else -> field.setValue(value)
                }
            }.isSuccess
            if (!ok && field !is PDCheckBox && field !is PDRadioButton) {
                field.cosObject.setString(COSName.V, value)
                field.widgets.forEach { it.cosObject.removeItem(COSName.AP) }
                paint += name
                if (!lock) form.setNeedAppearances(true)
            }
        }
        if (lock) runCatching { form.flatten() }.onFailure { form.fields.forEach { it.isReadOnly = true } }
        // A form that stays open is redrawn by the reader app itself; painting under it would show the words twice.
        return Filled(if (lock) paint else emptySet(), values)
    }

    private val pictures = HashMap<String, PDImageXObject?>()

    private fun overlay(
        result: PDDocument, target: PDPage, page: DocPage, doc: EditDoc, number: String?, fields: List<FormBox>, values: Map<String, String>
    ) {
        val marks = doc.marksOn(page)
        val ink = fields.flatMap { MarkPainter.field(it.area, values[it.name].orEmpty(), it.kind, page.width, page.height, paper = false) } +
            MarkPainter.ink(marks, page.width, page.height, notes = false) +
            MarkPainter.decor(page.width, page.height, page.turn, number, doc.watermark)
        if (ink.isNotEmpty()) PDPageContentStream(result, target, PDPageContentStream.AppendMode.APPEND, true, true).use { out ->
            out.transform(toPage(target, page))
            out.transform(PdfMatrix(1f, 0f, 0f, -1f, 0f, page.height)) // from here on 0,0 is the top left corner
            InkWriter.write(out, ink) { name ->
                pictures.getOrPut(name) { runCatching { PDImageXObject.createFromFileByContent(File(folder, name), result) }.getOrNull() }
            }
        }
        marks.filterIsInstance<NoteMark>().forEach { note ->
            val m = toPage(target, page)
            val a = m.transformPoint(note.area.left * page.width, (1 - note.area.top) * page.height)
            val b = m.transformPoint(note.area.right * page.width, (1 - note.area.bottom) * page.height)
            val rect = PDRectangle(minOf(a.x, b.x), minOf(a.y, b.y), kotlin.math.abs(a.x - b.x), kotlin.math.abs(a.y - b.y))
            val icon = PDAppearanceStream(result).apply { resources = PDResources(); bBox = PDRectangle(NOTE_SIZE, NOTE_SIZE) }
            PDPageContentStream(result, icon).use { out ->
                out.transform(PdfMatrix(1f, 0f, 0f, -1f, 0f, NOTE_SIZE))
                InkWriter.write(out, MarkPainter.ink(listOf(note.copy(area = Area(0.05f, 0.05f, 0.95f, 0.95f))), NOTE_SIZE, NOTE_SIZE)) { null }
            }
            target.annotations = target.annotations + PDAnnotationText().apply {
                rectangle = rect
                contents = note.text
                name = PDAnnotationText.NAME_NOTE
                appearance = PDAppearanceDictionary().apply { setNormalAppearance(icon) }
            }
        }
    }

    /** From the page as shown (bottom left = 0,0) to the page's own coordinates. */
    private fun toPage(target: PDPage, page: DocPage): PdfMatrix {
        val box = PdfFile.safeCrop(target)
        val x = box.lowerLeftX
        val y = box.lowerLeftY
        val w = box.width
        val h = box.height
        return when (PdfFile.turnOf(target)) {
            0 -> PdfMatrix(1f, 0f, 0f, 1f, x, y)
            1 -> PdfMatrix(0f, 1f, -1f, 0f, x + w, y)
            2 -> PdfMatrix(-1f, 0f, 0f, -1f, x + w, y + h)
            else -> PdfMatrix(0f, -1f, 1f, 0f, x, y + h)
        }
    }

    /** Makes big pictures smaller. A picture that would get bigger, or that is see-through, stays as it is. */
    private fun shrinkPictures(doc: PDDocument, side: Int, onProgress: (Float) -> Unit) {
        val done = HashMap<COSDictionary, PDImageXObject?>()
        val total = doc.numberOfPages
        doc.pages.forEachIndexed { i, page ->
            onProgress(i / total.toFloat())
            shrinkIn(doc, page.resources ?: return@forEachIndexed, side, done, depth = 0)
        }
    }

    private fun shrinkIn(
        doc: PDDocument, resources: org.apache.pdfbox.pdmodel.PDResources, side: Int, done: HashMap<COSDictionary, PDImageXObject?>, depth: Int
    ) {
        if (depth > 4) return
        resources.xObjectNames.toList().forEach { name ->
            val item = runCatching { resources.getXObject(name) }.getOrNull()
            if (item is PDFormXObject) item.resources?.let { shrinkIn(doc, it, side, done, depth + 1) }
            if (item !is PDImageXObject) return@forEach
            val smaller = done.getOrPut(item.cosObject) { runCatching { smaller(doc, item, side) }.getOrNull() }
            if (smaller != null) resources.put(name, smaller)
        }
    }

    private fun smaller(doc: PDDocument, image: PDImageXObject, side: Int): PDImageXObject? {
        if (image.isStencil || image.mask != null) return null
        val pixels = image.width.toLong() * image.height
        if (pixels < 200 * 200 || pixels > 60_000_000) return null
        // Many programs add a see-through layer that hides nothing: such a picture is an ordinary photo.
        image.softMask?.let { mask -> if (mask.width.toLong() * mask.height > 60_000_000 || !hidesNothing(mask)) return null }
        val full = image.opaqueImage ?: return null
        val scale = (side.toFloat() / max(full.width, full.height)).coerceAtMost(1f)
        val less = BufferedImage((full.width * scale).toInt().coerceAtLeast(1), (full.height * scale).toInt().coerceAtLeast(1), BufferedImage.TYPE_INT_RGB)
        less.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC)
            // In steps of a half, so fine lines do not vanish.
            var step: BufferedImage = full
            while (step.width / 2 >= less.width && step.height / 2 >= less.height) step = halved(step)
            drawImage(step, 0, 0, less.width, less.height, null)
            dispose()
        }
        val new = JPEGFactory.createFromImage(doc, less, if (side <= 1000) 0.55f else 0.72f)
        return new.takeIf { it.cosObject.length < image.cosObject.length * 9 / 10 }
    }

    private fun halved(image: BufferedImage) = BufferedImage(image.width / 2, image.height / 2, BufferedImage.TYPE_INT_RGB).also { half ->
        half.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(image, 0, 0, half.width, half.height, null)
            dispose()
        }
    }

    private fun hidesNothing(mask: PDImageXObject): Boolean {
        val grey = mask.opaqueImage ?: return false
        val row = IntArray(grey.width)
        for (y in 0 until grey.height) {
            grey.getRGB(0, y, grey.width, 1, row, 0, grey.width)
            if (row.any { it and 0xFF < 250 }) return false
        }
        return true
    }

    companion object {
        private const val NOTE_SIZE = 40f

        /** Turns a photo into a one-page PDF (A4, upright or sideways like the photo). */
        fun photoPage(photo: Image, out: File) = PDDocument().use { doc ->
            val wide = photo.width > photo.height
            val size = if (wide) PDRectangle(PDRectangle.A4.height, PDRectangle.A4.width) else PDRectangle.A4
            val page = PDPage(size).also(doc::addPage)
            val picture = PDImageXObject.createFromByteArray(doc, packed(photo, 3000), "photo")
            val scale = minOf(size.width / picture.width, size.height / picture.height)
            val w = picture.width * scale
            val h = picture.height * scale
            PDPageContentStream(doc, page).use { it.drawImage(picture, (size.width - w) / 2, (size.height - h) / 2, w, h) }
            doc.save(out)
        }

        /** JPEG, or PNG if it is see-through; at most [side] pixels long. */
        fun packed(photo: Image, side: Int): ByteArray {
            val scale = (side.toFloat() / max(photo.width, photo.height)).coerceAtMost(1f)
            val w = (photo.width * scale).toInt().coerceAtLeast(1)
            val h = (photo.height * scale).toInt().coerceAtLeast(1)
            val opaque = photo.isOpaque
            return Surface.makeRasterN32Premul(w, h).use { s ->
                if (opaque) s.canvas.clear(-1)
                s.canvas.drawImageRect(photo, Rect.makeWH(photo.width.toFloat(), photo.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), SamplingMode.MITCHELL, null, true)
                s.makeImageSnapshot().use { small -> small.encodeToData(if (opaque) EncodedImageFormat.JPEG else EncodedImageFormat.PNG, 90)!!.bytes }
            }
        }
    }
}

/** Writes [Ink] into a PDF; 0,0 is the top left corner. */
internal object InkWriter {
    fun write(out: PDPageContentStream, ink: List<Ink>, picture: (String) -> PDImageXObject?) = ink.forEach { i ->
        out.saveGraphicsState()
        when (i) {
            is Ink.Line -> {
                val alpha = (i.color ushr 24) / 255f
                if (alpha < 1f || i.marker) out.setGraphicsStateParameters(PDExtendedGraphicsState().apply {
                    nonStrokingAlphaConstant = alpha
                    strokingAlphaConstant = alpha
                    if (i.marker) blendMode = BlendMode.MULTIPLY
                })
                val color = Color(i.color and 0xFFFFFF)
                if (i.width > 0f) { out.setStrokingColor(color); out.setLineWidth(i.width); out.setLineCapStyle(1); out.setLineJoinStyle(1) }
                else out.setNonStrokingColor(color)
                if (path(out, i.shape)) { if (i.width > 0f) out.stroke() else if (i.shape.getPathIterator(null).windingRule == PathIterator.WIND_EVEN_ODD) out.fillEvenOdd() else out.fill() }
            }
            is Ink.Picture -> picture(i.file)?.let { out.drawImage(it, PdfMatrix(i.w, 0f, 0f, -i.h, i.x, i.y + i.h)) }
        }
        out.restoreGraphicsState()
    }

    private fun path(out: PDPageContentStream, shape: Shape): Boolean {
        val c = FloatArray(6)
        val it = shape.getPathIterator(null)
        var x = 0f; var y = 0f
        var any = false
        while (!it.isDone) {
            when (it.currentSegment(c)) {
                PathIterator.SEG_MOVETO -> { out.moveTo(c[0], c[1]); x = c[0]; y = c[1]; any = true }
                PathIterator.SEG_LINETO -> { out.lineTo(c[0], c[1]); x = c[0]; y = c[1] }
                // PDF only knows curves with two control points.
                PathIterator.SEG_QUADTO -> {
                    out.curveTo(x + (c[0] - x) * 2 / 3, y + (c[1] - y) * 2 / 3, c[2] + (c[0] - c[2]) * 2 / 3, c[3] + (c[1] - c[3]) * 2 / 3, c[2], c[3])
                    x = c[2]; y = c[3]
                }
                PathIterator.SEG_CUBICTO -> { out.curveTo(c[0], c[1], c[2], c[3], c[4], c[5]); x = c[4]; y = c[5] }
                PathIterator.SEG_CLOSE -> out.closePath()
            }
            it.next()
        }
        return any
    }
}

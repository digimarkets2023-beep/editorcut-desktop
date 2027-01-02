package app.editorcut.desktop.core.ai.edit

import ai.onnxruntime.OnnxTensor
import app.editorcut.desktop.core.ai.AiCancelledException
import app.editorcut.desktop.core.ai.AiEngine
import app.editorcut.desktop.core.ai.AiException
import app.editorcut.desktop.core.ai.AiModel
import app.editorcut.desktop.core.ai.AiModels
import app.editorcut.desktop.core.ai.ModelKind
import org.jetbrains.skia.Image
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Why a step changed nothing. */
enum class NothingDone { NotFound, AlreadyLarge }

/** [image] is null when nothing was changed. */
class StepResult(val image: Image?, val nothing: NothingDone? = null)

/**
 * Does the steps of a plan that need new pixels. Everything runs on this computer. Steps that are only light, colour or shape are
 * ordinary edits of the photo editor and never come here ([needsPixels]).
 */
class AiEditor(private val engine: AiEngine) {
    private val finder = Finder(engine)

    fun needsPixels(tool: EditTool): Boolean = when (tool) {
        EditTool.Repair, EditTool.Unblur, EditTool.RemoveRain, EditTool.Colourise, EditTool.Erase, EditTool.Recolour, EditTool.HideThing,
        EditTool.BlurBackground, EditTool.Sharpen, EditTool.CutOut, EditTool.Enlarge -> true
        else -> false
    }

    private fun modelsFor(step: Step, pixels: Long): List<AiModel> = when (step.tool) {
        EditTool.Repair -> listOf(AiModels.REPAIR)
        EditTool.Unblur -> listOf(AiModels.UNBLUR)
        EditTool.RemoveRain -> listOf(AiModels.RAIN)
        EditTool.Colourise -> listOf(AiModels.COLOURISE)
        EditTool.Erase -> listOf(AiModels.FIND, AiModels.OUTLINE_LOOK, AiModels.OUTLINE, AiModels.FILL)
        EditTool.Recolour, EditTool.HideThing -> listOf(AiModels.FIND, AiModels.OUTLINE_LOOK, AiModels.OUTLINE)
        EditTool.Enlarge -> if (pixels > LARGE) emptyList() else listOf(upscaler(pixels))
        else -> emptyList()
    }

    /** The quick one makes photos four times as wide; for a larger photo twice is enough. */
    private fun upscaler(pixels: Long): AiModel = AiModels.byId(if (pixels * 16 <= MAX_OUT) "esrgan-fast" else "esrgan-x2plus")!!

    /** Downloads that are still missing for [steps]. */
    fun missing(steps: List<Step>, pixels: Long): List<AiModel> = steps.flatMap { modelsFor(it, pixels) }.distinct().filterNot(engine.store::isReady)

    /** How much slower or faster this computer is than the guess, learned from the steps of this run. */
    private val learned = java.util.concurrent.ConcurrentHashMap<EditTool, Float>()

    /** About how long [step] takes here, in seconds, for a photo of [pixels]. */
    fun seconds(step: Step, pixels: Long): Float = guess(step, pixels) * (learned[step.tool] ?: learned.values.takeIf { it.isNotEmpty() }?.average()?.toFloat() ?: 1f)

    private fun guess(step: Step, pixels: Long): Float {
        val mp = pixels / 1e6f
        val slow = (8f / Runtime.getRuntime().availableProcessors()).coerceIn(0.4f, 4f)
        return slow * when (step.tool) {
            EditTool.Repair -> 30f * mp + 2f
            EditTool.Unblur -> 30f * mp + 2f
            EditTool.RemoveRain -> 90f * mp + 2f
            EditTool.Colourise -> 5f + 0.3f * mp
            EditTool.Enlarge -> if (pixels > LARGE) 0.3f * mp else if (pixels * 16 <= MAX_OUT) 30f * mp else 90f * mp
            EditTool.Erase -> 15f + 0.5f * mp
            EditTool.Recolour, EditTool.HideThing -> 10f + 0.3f * mp
            EditTool.CutOut, EditTool.BlurBackground -> 1f + 0.3f * mp
            EditTool.Sharpen -> 0.2f * mp
            else -> 0.05f
        }
    }

    /** [image] is never changed: the result is a new picture. */
    fun run(step: Step, image: Image, progress: (Float) -> Unit = {}, isCancelled: () -> Boolean = { false }): StepResult {
        val began = System.nanoTime()
        fun stop() { if (isCancelled()) throw AiCancelledException() }
        val pixels = image.width.toLong() * image.height
        val made = when (step.tool) {
            EditTool.Erase, EditTool.Recolour, EditTool.HideThing -> onThings(step, WorkPhoto.of(image), isCancelled, progress)
            EditTool.CutOut -> cutOut(image, step.tint, isCancelled)
            EditTool.BlurBackground -> {
                val photo = WorkPhoto.of(image)
                val cut = engine.removeBackground(image, cutter(), isCancelled)
                val alpha = try { WorkPhoto.of(cut) } finally { cut.close() }
                progress(0.5f)
                PixelLooks.blurBehind(photo, { alpha.full[it] ushr 24 }, step.strength) { stop(); progress(0.5f + it / 2) }
                StepResult(photo.toImage())
            }
            EditTool.Sharpen -> WorkPhoto.of(image).let { p -> PixelLooks.sharpen(p, step.strength) { stop(); progress(it) }; StepResult(p.toImage()) }
            EditTool.Enlarge -> enlarge(image, pixels, progress, isCancelled)
            EditTool.Repair, EditTool.Unblur, EditTool.RemoveRain -> StepResult(restore(WorkPhoto.of(image), modelsFor(step, pixels).single(), progress, isCancelled).toImage())
            EditTool.Colourise -> StepResult(colourise(WorkPhoto.of(image), isCancelled).toImage())
            else -> throw AiException("This step is an ordinary edit.")
        }
        if (isCancelled()) { made.image?.close(); throw AiCancelledException() }
        val took = (System.nanoTime() - began) / 1e9f
        val guess = guess(step, pixels)
        if (made.nothing == null && guess >= 1f) { val now = (took / guess).coerceIn(0.1f, 10f); learned.merge(step.tool, now) { a, b -> (a + b) / 2 } }
        return made
    }

    private fun cutter(): AiModel = AiModels.byId("u2net")!!.takeIf(engine.store::isReady) ?: AiModels.U2NETP

    private fun cutOut(image: Image, tint: Tint?, isCancelled: () -> Boolean): StepResult {
        val cut = engine.removeBackground(image, cutter(), isCancelled)
        if (tint == null) return StepResult(cut)
        return cut.use {
            val info = org.jetbrains.skia.ImageInfo(cut.width, cut.height, org.jetbrains.skia.ColorType.N32, org.jetbrains.skia.ColorAlphaType.PREMUL, cut.colorSpace ?: org.jetbrains.skia.ColorSpace.sRGB)
            org.jetbrains.skia.Surface.makeRaster(info).use { s ->
                s.canvas.clear((0xFF shl 24) or tint.rgb); s.canvas.drawImage(cut, 0f, 0f); StepResult(s.makeImageSnapshot())
            }
        }
    }

    private fun enlarge(image: Image, pixels: Long, progress: (Float) -> Unit, isCancelled: () -> Boolean): StepResult {
        // Large enough already: only the details are made crisper.
        if (pixels > LARGE) return WorkPhoto.of(image).let { p -> PixelLooks.sharpen(p, 1) { if (isCancelled()) throw AiCancelledException(); progress(it) }; StepResult(p.toImage(), NothingDone.AlreadyLarge) }
        val m = upscaler(pixels)
        return StepResult(engine.upscale(image, m, m.scale, progress, isCancelled))
    }

    // ---- repair, unblur, rain, colour

    /** Runs a same-size model over the photo in overlapping tiles that are blended into each other. */
    internal fun restore(photo: WorkPhoto, m: AiModel, progress: (Float) -> Unit, isCancelled: () -> Boolean): WorkPhoto {
        require(m.kind == ModelKind.Restore)
        val w = photo.width; val h = photo.height
        fun starts(n: Int) = if (n <= TILE) listOf(0) else (0..(n - TILE + STEP - 1) / STEP).map { min(it * STEP, n - TILE) }.distinct()
        val xs = starts(w); val ys = starts(h)
        val out = photo.full.copyOf()
        var done = 0
        for ((row, top) in ys.withIndex()) for ((column, left) in xs.withIndex()) {
            val tw = min(TILE, w); val th = min(TILE, h)
            val box = Box(left, top, left + tw, top + th)
            // Whole blocks of 16, and NAFNet looks at 512: the edge pixels are repeated to fill up.
            val iw = if (m.id == AiModels.UNBLUR.id) TILE else (tw + 15) / 16 * 16
            val ih = if (m.id == AiModels.UNBLUR.id) TILE else (th + 15) / 16 * 16
            val plane = iw * ih
            val src = photo.pixels(box)
            val input = FloatArray(plane * 3)
            for (y in 0 until ih) for (x in 0 until iw) {
                val p = WorkPhoto.solid(src[min(y, th - 1) * tw + min(x, tw - 1)])
                val o = y * iw + x
                input[o] = (p shr 16 and 255) / 255f; input[plane + o] = (p shr 8 and 255) / 255f; input[2 * plane + o] = (p and 255) / 255f
            }
            val (made, shape) = engine.run(m, input, longArrayOf(1, 3, ih.toLong(), iw.toLong()), isCancelled)
            if (shape.size != 4 || shape[1] != 3L || shape[2] != ih.toLong() || shape[3] != iw.toLong()) throw AiException("The model gave an unexpected result.")
            // Blended into what the tiles above and to the left already wrote.
            val overX = if (column == 0) 0 else xs[column - 1] + TILE - left
            val overY = if (row == 0) 0 else ys[row - 1] + TILE - top
            for (y in 0 until th) for (x in 0 until tw) {
                val k = min(if (x < overX) (x + 1f) / (overX + 1) else 1f, if (y < overY) (y + 1f) / (overY + 1) else 1f)
                val i = (top + y) * w + left + x
                val o = y * iw + x
                val old = out[i]
                fun c(ch: Int, s: Int): Int {
                    val new = made[ch * plane + o].let { if (it.isFinite()) it.coerceIn(0f, 1f) else input[ch * plane + o] } * 255f
                    return ((old shr s and 255) * (1 - k) + new * k + 0.5f).toInt().coerceIn(0, 255) shl s
                }
                out[i] = (photo.full[i] and (0xFF shl 24)) or c(0, 16) or c(1, 8) or c(2, 0)
            }
            progress(++done / (xs.size * ys.size).toFloat())
        }
        return photo.with(out)
    }

    /** The model chooses the colours on a small copy; the photo keeps its own sharp brightness. */
    private fun colourise(photo: WorkPhoto, isCancelled: () -> Boolean): WorkPhoto {
        val n = COLOUR_SIDE
        val small = photo.read(Box(0, 0, photo.width, photo.height), n, n)
        val (made, shape) = engine.run(AiModels.COLOURISE, FloatArray(n * n) { luma(small[it]) / 255f }, longArrayOf(1, 1, n.toLong(), n.toLong()), isCancelled)
        if (shape.size != 4 || shape[1] != 3L || shape[2] != n.toLong() || shape[3] != n.toLong()) throw AiException("The model gave an unexpected result.")
        // Difference between colour and brightness, for red and blue.
        val plane = n * n
        val red = FloatArray(plane); val blue = FloatArray(plane)
        for (i in 0 until plane) {
            val r = made[i].coerceIn(0f, 1f) * 255; val g = made[plane + i].coerceIn(0f, 1f) * 255; val b = made[2 * plane + i].coerceIn(0f, 1f) * 255
            val y = 0.299f * r + 0.587f * g + 0.114f * b
            red[i] = r - y; blue[i] = b - y
        }
        val w = photo.width; val h = photo.height
        val out = IntArray(w * h)
        for (y in 0 until h) {
            val fy = ((y + 0.5f) * n / h - 0.5f).coerceIn(0f, n - 1f); val y0 = fy.toInt(); val y1 = min(n - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until w) {
                val fx = ((x + 0.5f) * n / w - 0.5f).coerceIn(0f, n - 1f); val x0 = fx.toInt(); val x1 = min(n - 1, x0 + 1); val tx = fx - x0
                fun at(v: FloatArray) = (v[y0 * n + x0] * (1 - tx) + v[y0 * n + x1] * tx) * (1 - ty) + (v[y1 * n + x0] * (1 - tx) + v[y1 * n + x1] * tx) * ty
                val p = photo.full[y * w + x]
                val l = luma(p); val r = l + at(red); val b = l + at(blue); val g = (l - 0.299f * r - 0.114f * b) / 0.587f
                out[y * w + x] = (p and (0xFF shl 24)) or (c(r) shl 16) or (c(g) shl 8) or c(b)
            }
        }
        return photo.with(out)
    }

    private fun luma(p: Int) = 0.299f * (p shr 16 and 255) + 0.587f * (p shr 8 and 255) + 0.114f * (p and 255)
    private fun c(v: Float) = (v + 0.5f).toInt().coerceIn(0, 255)

    // ---- things in the photo

    private fun onThings(step: Step, photo: WorkPhoto, isCancelled: () -> Boolean, progress: (Float) -> Unit): StepResult {
        val thing = step.thing ?: return StepResult(null, NothingDone.NotFound)
        val found = pick(finder.find(photo, thing, isCancelled) { progress(it * 0.6f) }, step.where)
        if (found.isEmpty()) return StepResult(null, NothingDone.NotFound)
        val all = found.fold(Selection(photo.workW, photo.workH)) { a, b -> a.plus(b) }
        val short = min(photo.workW, photo.workH)
        val rest: (Float) -> Unit = { progress(0.6f + it * 0.4f) }
        when (step.tool) {
            // The edge holds some of the object's colour, and its shadow belongs to it.
            EditTool.Erase -> erase(photo, Selection.withShadow(all, photo.work).grown((0.008f * short).coerceAtLeast(3f)), isCancelled, rest)
            EditTool.Recolour -> recolour(photo, all, step.tint!!.rgb)
            else -> hide(photo, all.grown(0.005f * short), 0.6f)
        }
        return StepResult(photo.toImage())
    }

    /** "On the left" is the leftmost one; "in the background" is everyone clearly smaller than the main one. */
    internal fun pick(found: List<Selection>, where: Where?): List<Selection> {
        if (found.size < 2 || where == null) return found
        fun middle(s: Selection) = s.bounds()?.let { (it.left + it.right) / 2 } ?: 0
        return when (where) {
            Where.Left -> listOf(found.minBy(::middle))
            Where.Right -> listOf(found.maxBy(::middle))
            Where.Behind -> {
                val sizes = found.map { it.count() }
                val main = sizes.max()
                found.filterIndexed { i, _ -> sizes[i] < main * 0.4f }.ifEmpty { found }
            }
        }
    }

    /** [s]'s rectangle in full photo pixels, with a little room for its smooth edge. */
    private fun fullBox(s: Selection, photo: WorkPhoto): Box? = s.bounds()?.let { b ->
        val sx = photo.width.toFloat() / s.width; val sy = photo.height.toFloat() / s.height
        Box(
            floor((b.left - 1) * sx).toInt().coerceAtLeast(0), floor((b.top - 1) * sy).toInt().coerceAtLeast(0),
            ceil((b.right + 1) * sx).toInt().coerceAtMost(photo.width), ceil((b.bottom + 1) * sy).toInt().coerceAtMost(photo.height)
        )
    }

    private fun erase(photo: WorkPhoto, selection: Selection, isCancelled: () -> Boolean, progress: (Float) -> Unit) {
        val random = java.util.Random(selection.count() * 31L)
        val feather = max(1.5f, EDGE * min(photo.width, photo.height))
        val areas = Fill.plan(selection, photo.width, photo.height)
        areas.forEachIndexed { i, area -> fill(photo, selection, area.crop, feather, random, isCancelled); progress((i + 1f) / areas.size) }
    }

    private fun fill(photo: WorkPhoto, selection: Selection, crop: Box, feather: Float, random: java.util.Random, isCancelled: () -> Boolean) {
        val part = fullBox(selection.within(crop, photo.width, photo.height), photo)?.clip(crop) ?: return
        val side = Fill.MODEL_SIDE
        val plane = side * side
        val seen = photo.read(crop, side, side)
        val mask = FloatArray(plane) { i ->
            val fx = (crop.left + (i % side + 0.5f) * crop.width / side) * selection.width / photo.width - 0.5f
            val fy = (crop.top + (i / side + 0.5f) * crop.height / side) * selection.height / photo.height - 0.5f
            if (selection.sample(fx, fy) > 0.02f) 1f else 0f
        }
        val image = FloatArray(plane * 3) { (seen[it % plane] shr (16 - 8 * (it / plane)) and 255) / 255f }
        val made = engine.withModel(AiModels.FILL, isCancelled) { env, session, options ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(image), longArrayOf(1, 3, side.toLong(), side.toLong())).use { a ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(mask), longArrayOf(1, 1, side.toLong(), side.toLong())).use { b ->
                    session.run(mapOf("image" to a, "mask" to b), options).use { r ->
                        val o = (r[0] as OnnxTensor).floatBuffer
                        IntArray(plane) { (0xFF shl 24) or (c(o.get(it)) shl 16) or (c(o.get(plane + it)) shl 8) or c(o.get(2 * plane + it)) }
                    }
                }
            }
        }
        // How grainy the photo is around the hole, and the fill inside it.
        val probe = Box(part.left - 24, part.top - 24, part.right + 24, part.bottom + 24).clip(crop)
        val around = ArrayList<Float>(); val inside = ArrayList<Float>()
        for (y in listOf(probe.top, (probe.top + probe.bottom) / 2, probe.bottom - 48).map { it.coerceIn(probe.top, max(probe.top, probe.bottom - 48)) }.distinct()) {
            val b = Box(probe.left, y, probe.right, min(probe.bottom, y + 48))
            val wt = Fill.weights(selection, b, photo.width, photo.height, 0f)
            around += Fill.grain(photo.pixels(b), b.width, b.height) { wt[it] == 0f }
            inside += Fill.grain(Fill.enlarge(made, side, crop, b), b.width, b.height) { wt[it] > 0f }
        }
        val grainAround = around.filter { it > 0f }.minOrNull() ?: 0f
        val grainInside = inside.filter { it > 0f }.minOrNull() ?: 0f
        // In bands of rows; each looks a little further than it writes, so the soft edge has no seams.
        val margin = ceil(feather).toInt() + 1
        for (y in part.top until part.bottom step BAND) {
            val band = Box(part.left, y, part.right, min(part.bottom, y + BAND))
            val wide = Box(max(0, band.left - margin), max(0, y - margin), min(photo.width, band.right + margin), min(photo.height, band.bottom + margin))
            val weights = Fill.weights(selection, wide, photo.width, photo.height, feather)
            val own = FloatArray(band.width * band.height) { weights[(it / band.width + band.top - wide.top) * wide.width + it % band.width + band.left - wide.left] }
            val filled = Fill.enlarge(made, side, crop, band)
            Fill.addGrain(filled, own, grainAround, grainInside, random)
            photo.write(band, Fill.blend(photo.pixels(band), filled, own))
        }
    }

    /** Gives [selection] another colour. Light, shade and texture stay; only the edge is softened. */
    private fun recolour(photo: WorkPhoto, selection: Selection, rgb: Int) {
        val box = fullBox(selection, photo) ?: return
        val tint = Tinting(rgb, photo.work, selection)
        val feather = max(1.5f, EDGE * min(photo.width, photo.height))
        val margin = ceil(feather).toInt() + 1
        for (y in box.top until box.bottom step BAND) {
            val band = Box(box.left, y, box.right, min(box.bottom, y + BAND))
            val wide = Box(band.left, max(0, y - margin), band.right, min(photo.height, band.bottom + margin))
            val weights = Fill.weights(selection, wide, photo.width, photo.height, feather)
            val own = photo.pixels(band)
            photo.write(band, Fill.blend(own, IntArray(own.size) { tint.of(own[it]) }, weights.copyOfRange((band.top - wide.top) * band.width, (band.bottom - wide.top) * band.width)))
        }
    }

    /** Makes [selection] unreadable (faces, number plates): the detail is really gone, not just hidden. */
    private fun hide(photo: WorkPhoto, selection: Selection, strength: Float) {
        for (one in selection.parts(4)) {
            val b = fullBox(one, photo) ?: continue
            val cells = (22 - 15 * strength).roundToInt().coerceAtLeast(6)
            val long = max(b.width, b.height)
            val cw = max(2, cells * b.width / long); val ch = max(2, cells * b.height / long)
            val small = SmallCopy(photo.read(b, cw, ch), cw, ch, b)
            for (y in b.top until b.bottom step BAND) {
                val band = Box(b.left, y, b.right, min(b.bottom, y + BAND))
                photo.write(band, Fill.blend(photo.pixels(band), small.rows(band), Fill.weights(one, band, photo.width, photo.height, 0f)))
            }
        }
    }

    companion object {
        /** Above this a photo is already large enough. */
        const val LARGE = 6_000_000L
        const val MAX_OUT = 24_000_000L
        private const val TILE = 512
        private const val STEP = TILE - 48
        private const val COLOUR_SIDE = 512
        private const val BAND = 256
        /** Width of the soft edge, as a share of the photo's short side. */
        private const val EDGE = 0.004f

        /** Reads the word table once; about 80 KB. */
        val planner: Planner by lazy { Planner(AiEditor::class.java.getResourceAsStream("/ai_edit/words.tsv")!!.bufferedReader().useLines { Words(it) }) }
    }
}

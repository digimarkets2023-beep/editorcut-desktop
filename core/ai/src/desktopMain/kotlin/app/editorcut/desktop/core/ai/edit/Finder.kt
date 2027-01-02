package app.editorcut.desktop.core.ai.edit

import ai.onnxruntime.OnnxTensor
import app.editorcut.desktop.core.ai.AiEngine
import app.editorcut.desktop.core.ai.AiModels
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Finds things in a photo from an English word: OWLv2 (words and pictures, built on CLIP) gives boxes, MobileSAM the exact outline.
 * Same method and limits as in the Android app.
 */
internal class Finder(private val engine: AiEngine) {
    private class Found(val box: Box, val score: Float)

    /** Things matching [query], one selection each, best first. */
    fun find(photo: WorkPhoto, query: String, isCancelled: () -> Boolean, onProgress: (Float) -> Unit): List<Selection> {
        val w = photo.workW; val h = photo.workH
        val writing = PickMask.isWriting(query)
        val found = boxes(photo.work, w, h, query, isCancelled)
        val boxes = PickMask.boxes(found.map { it.box to it.score }, atLeast = if (writing) 0.06f else 0.1f, share = if (writing) 0.2f else 0.45f)
        onProgress(0.6f)
        if (boxes.isEmpty()) return emptyList()
        if (PickMask.isThin(query)) return listOf(Selection.thinLines(photo.work, w, h, boxes)).filterNot { it.isEmpty }
        return PickMask.withoutDoubles(outlines(photo.work, w, h, boxes, isCancelled) { onProgress(0.6f + 0.4f * it) })
    }

    private fun boxes(pixels: IntArray, w: Int, h: Int, query: String, isCancelled: () -> Boolean): List<Found> {
        // The model wants a square: the photo at the top left, grey below or beside it.
        val long = max(w, h)
        val rw = max(1, (w.toLong() * SIDE / long).toInt()); val rh = max(1, (h.toLong() * SIDE / long).toInt())
        val small = Shrink.resize(pixels, w, h, rw, rh)
        val plane = SIDE * SIDE
        val image = FloatArray(plane * 3)
        for (c in 0..2) {
            val grey = (128f / 255f - MEAN[c]) / STD[c]
            val shift = 16 - 8 * c
            for (y in 0 until SIDE) for (x in 0 until SIDE) {
                image[c * plane + y * SIDE + x] = if (x < rw && y < rh) ((small[y * rw + x] shr shift and 255) / 255f - MEAN[c]) / STD[c] else grey
            }
        }
        val ids = words.encode(query, WORDS)
        val shape = longArrayOf(1, WORDS.toLong())
        return engine.withModel(AiModels.FIND, isCancelled) { env, session, options ->
            val inputs = mapOf(
                "input_ids" to OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(WORDS) { ids.getOrElse(it) { 0 }.toLong() }), shape),
                "attention_mask" to OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(WORDS) { if (it < ids.size) 1L else 0L }), shape),
                "pixel_values" to OnnxTensor.createTensor(env, FloatBuffer.wrap(image), longArrayOf(1, 3, SIDE.toLong(), SIDE.toLong()))
            )
            try {
                session.run(inputs, options).use { r ->
                    val logits = (r.get("logits").get() as OnnxTensor).floatBuffer
                    val out = (r.get("pred_boxes").get() as OnnxTensor).floatBuffer
                    List(logits.remaining()) { i ->
                        val cx = out.get(i * 4); val cy = out.get(i * 4 + 1)
                        val bw = out.get(i * 4 + 2) / 2; val bh = out.get(i * 4 + 3) / 2
                        Found(
                            Box(
                                floor((cx - bw) * long).toInt().coerceIn(0, w - 1), floor((cy - bh) * long).toInt().coerceIn(0, h - 1),
                                ceil((cx + bw) * long).toInt().coerceIn(1, w), ceil((cy + bh) * long).toInt().coerceIn(1, h)
                            ), 1f / (1f + exp(-logits.get(i)))
                        )
                    }.filter { it.box.width > 1 && it.box.height > 1 }
                }
            } finally { inputs.values.forEach { it.close() } }
        }
    }

    /** The outline of the thing in each of [boxes]. */
    private fun outlines(pixels: IntArray, w: Int, h: Int, boxes: List<Box>, isCancelled: () -> Boolean, onProgress: (Float) -> Unit): List<Selection> {
        val scale = SAM.toFloat() / max(w, h)
        val rw = (w * scale).roundToInt().coerceIn(1, SAM); val rh = (h * scale).roundToInt().coerceIn(1, SAM)
        val small = Shrink.resize(pixels, w, h, rw, rh)
        val input = FloatArray(rw * rh * 3) { (small[it / 3] shr (16 - 8 * (it % 3)) and 255).toFloat() }
        val seen = engine.withModel(AiModels.OUTLINE_LOOK, isCancelled) { env, session, options ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(rh.toLong(), rw.toLong(), 3)).use { t ->
                session.run(mapOf("input_image" to t), options).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) } }
            }
        }
        onProgress(0.5f)
        return engine.withModel(AiModels.OUTLINE, isCancelled) { env, session, options ->
            fun tensor(v: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(v), shape)
            boxes.mapIndexedNotNull { i, b ->
                val inputs = mapOf(
                    "image_embeddings" to tensor(seen, 1, 256, 64, 64),
                    "point_coords" to tensor(floatArrayOf(b.left * scale, b.top * scale, b.right * scale, b.bottom * scale), 1, 2, 2),
                    "point_labels" to tensor(floatArrayOf(2f, 3f), 1, 2),
                    "mask_input" to tensor(FloatArray(LOW * LOW), 1, 1, LOW.toLong(), LOW.toLong()),
                    "has_mask_input" to tensor(floatArrayOf(0f), 1),
                    // The full-size mask output is not used: ask for a tiny one.
                    "orig_im_size" to tensor(floatArrayOf(8f, 8f), 2)
                )
                val (scores, masks) = try {
                    session.run(inputs, options).use { r ->
                        val s = (r.get("iou_predictions").get() as OnnxTensor).floatBuffer.let { x -> FloatArray(x.remaining()).also(x::get) }
                        val low = (r.get("low_res_masks").get() as OnnxTensor).floatBuffer
                        s to List(s.size) { FloatArray(LOW * LOW).also(low::get) }
                    }
                } finally { inputs.values.forEach { it.close() } }
                onProgress(0.5f + 0.5f * (i + 1) / boxes.size)
                val best = PickMask.order(scores, IntArray(masks.size) { m -> masks[m].count { it > 0f } }, byBox = true).first()
                Selection.fromValues(masks[best], LOW, rw * LOW.toFloat() / SAM, rh * LOW.toFloat() / SAM, w, h, 0f).withoutHoles().takeIf { !it.isEmpty }
            }
        }
    }

    private companion object {
        const val SIDE = 960
        const val WORDS = 16
        const val SAM = 1024
        const val LOW = 256
        val MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
        val STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)
        val words by lazy { Finder::class.java.getResourceAsStream("/ai_edit/clip_merges.txt")!!.bufferedReader().useLines { ClipWords(it) } }
    }
}

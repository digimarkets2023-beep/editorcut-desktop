package app.editorcut.desktop.core.ai.edit

import app.editorcut.desktop.core.ai.AiCancelledException
import app.editorcut.desktop.core.ai.AiEngine
import app.editorcut.desktop.core.ai.AiModels
import app.editorcut.desktop.core.ai.ModelStore
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AiEditorTest {
    private val engine = AiEngine(ModelStore(File(System.getProperty("models.dir") ?: "build/no-models")))
    private val editor = AiEditor(engine)

    private fun picture(w: Int, h: Int, draw: (org.jetbrains.skia.Canvas) -> Unit): Image =
        Surface.makeRasterN32Premul(w, h).use { s -> draw(s.canvas); s.makeImageSnapshot() }

    /** A green field under a blue sky with an orange ball. */
    private fun ball() = picture(640, 480) { c ->
        c.clear(Color.makeRGB(120, 180, 235))
        c.drawRect(Rect.makeXYWH(0f, 300f, 640f, 180f), Paint().apply { color = Color.makeRGB(70, 140, 60) })
        c.drawCircle(320f, 300f, 60f, Paint().apply { color = Color.makeRGB(240, 120, 20); isAntiAlias = true })
    }

    @Test
    fun sameNumbersAsClip() {
        val words = ClipWords(javaClass.getResourceAsStream("/ai_edit/clip_merges.txt")!!.bufferedReader().readLines().asSequence())
        assertContentEquals(intArrayOf(49406, 320, 1125, 539, 320, 2368, 49407), words.encode("a photo of a cat"))
    }

    @Test
    fun photosComeBackExactly() {
        val p = WorkPhoto.of(ball())
        assertContentEquals(p.full, WorkPhoto.of(p.toImage()).full)
        val see = WorkPhoto.of(picture(300, 290) { it.drawCircle(100f, 100f, 50f, Paint().apply { color = Color.RED }) })
        assertTrue(see.hasAlpha)
        assertContentEquals(see.full, WorkPhoto.of(see.toImage()).full)
        assertEquals(-1, see.read(Box(200, 200, 300, 290), 10, 9)[0], "see-through counts as white")
    }

    @Test
    fun sharpenMakesEdgesStrongerAndLeavesFlatPlacesAlone() {
        val before = WorkPhoto.of(ball())
        val after = WorkPhoto.of(assertNotNull(editor.run(Step(EditTool.Sharpen, strength = 3), ball()).image))
        assertEquals(before.full[50 * 640 + 50], after.full[50 * 640 + 50])
        assertTrue(before.full.indices.count { before.full[it] != after.full[it] } in 100..30_000)
    }

    @Test
    fun blurBehindKeepsTheSubject() {
        val p = WorkPhoto.of(ball())
        val before = p.full.copyOf()
        val inside = { i: Int -> val x = i % 640 - 320; val y = i / 640 - 300; if (x * x + y * y < 65 * 65) 255 else 0 }
        PixelLooks.blurBehind(p, inside, 3)
        assertTrue(before.indices.filter { inside(it) == 255 }.all { before[it] == p.full[it] })
        // The line between sky and grass is soft now, and no orange leaked out of the ball.
        val edge = p.full[300 * 640 + 20]
        assertTrue(edge != before[300 * 640 + 20])
        val beside = p.full[300 * 640 + 320 + 75]
        assertTrue((beside shr 16 and 255) < 130, "%08x".format(beside))
    }

    @Test
    fun unblurIsNotBlur() {
        assertEquals(listOf(EditTool.Unblur), AiEditor.planner.plan("unblur").steps.map { it.tool })
        assertEquals(listOf(EditTool.Unblur), AiEditor.planner.plan("Deblur this photo").steps.map { it.tool })
        assertEquals(listOf(EditTool.BlurBackground), AiEditor.planner.plan("blur the background").steps.map { it.tool })
    }

    @Test
    fun cutItOut() = assertEquals(listOf(EditTool.CutOut), AiEditor.planner.plan("Cut it out").steps.map { it.tool })

    @Test
    fun leftRightAndBehind() {
        fun box(x: Int, n: Int) = Selection(100, 100).also { s -> for (y in 10 until 10 + n) for (i in x until x + n) s.on[y * 100 + i] = 1 }
        val all = listOf(box(40, 40), box(5, 10), box(88, 10))
        assertEquals(all[1], editor.pick(all, Where.Left).single())
        assertEquals(all[2], editor.pick(all, Where.Right).single())
        assertEquals(listOf(all[1], all[2]), editor.pick(all, Where.Behind))
        assertEquals(all, editor.pick(all, null))
    }

    @Test
    fun onlyWhatIsMissingIsDownloaded() {
        val none = AiEditor(AiEngine(ModelStore(File("build/no-models"))))
        val plan = AiEditor.planner.plan("remove the car, make the sky blue and sharpen it")
        assertEquals(listOf("owlv2", "mobilesam-encoder", "mobilesam-decoder", "lama"), none.missing(plan.steps, 1_000_000).map { it.id })
        assertEquals(emptyList(), none.missing(listOf(Step(EditTool.Enlarge)), 20_000_000))
        assertTrue(AiModels.all.all { m -> m.urls.all { it.startsWith("https://") } && m.sha256.length == 64 })
        assertEquals(AiModels.all.size, AiModels.all.map { it.fileName }.toSet().size)
    }

    private fun need(vararg ids: String): Boolean = ids.all { engine.store.isReady(AiModels.byId(it)!!) }.also { if (!it) println("Skipped: models not there (${ids.joinToString()})") }

    @Test
    fun theBallIsRemovedAndNothingElseChanges() {
        if (!need("owlv2", "mobilesam-encoder", "mobilesam-decoder", "lama")) return
        val before = WorkPhoto.of(ball())
        val after = WorkPhoto.of(assertNotNull(editor.run(Step(EditTool.Erase, "ball"), ball()).image))
        val middle = after.full[300 * 640 + 320 - 640 * 20]
        assertTrue((middle and 255) > 90, "still orange: %08x".format(middle))
        var away = 0
        for (i in before.full.indices) { val x = i % 640 - 320; val y = i / 640 - 300; if (x * x + y * y > 130 * 130 && before.full[i] != after.full[i]) away++ }
        assertEquals(0, away, "pixels away from the ball changed")
        assertEquals(NothingDone.NotFound, editor.run(Step(EditTool.Erase, "elephant"), ball()).nothing)
    }

    @Test
    fun stopWorksInTheMiddle() {
        if (!need("restormer-rain")) return
        val began = System.nanoTime()
        assertFailsWith<AiCancelledException> { editor.run(Step(EditTool.RemoveRain), ball(), isCancelled = { System.nanoTime() - began > 2_500_000_000 }) }
        assertTrue((System.nanoTime() - began) / 1e9 < 8, "took ${(System.nanoTime() - began) / 1e9} s to stop")
    }

    /** With -Dphotos.dir: real photos, results in build/ai-edit to look at. */
    @Test
    fun realPhotos() {
        val photos = System.getProperty("photos.dir")?.let(::File) ?: return
        val out = File("build/ai-edit").apply { mkdirs() }
        fun go(name: String, photo: String, request: String, small: Int = 1088, prepare: (Image) -> Image = { it }) {
            val only = System.getProperty("photos.only"); if (!only.isNullOrEmpty() && only.split(',').none { name.startsWith(it) }) return
            val big = Image.makeFromEncoded(File(photos, photo).readBytes())
            var now = prepare(picture(small, big.height * small / big.width) { c ->
                c.drawImageRect(big, Rect.makeWH(big.width.toFloat(), big.height.toFloat()), Rect.makeWH(small.toFloat(), (big.height * small / big.width).toFloat()), org.jetbrains.skia.FilterMipmap(org.jetbrains.skia.FilterMode.LINEAR, org.jetbrains.skia.MipmapMode.LINEAR), null, true)
            })
            File(out, "$name-0.jpg").writeBytes(now.encodeToData(EncodedImageFormat.JPEG, 90)!!.bytes)
            val plan = AiEditor.planner.plan(request)
            plan.steps.filter { editor.needsPixels(it.tool) }.forEach { s ->
                val px = now.width.toLong() * now.height
                val guess = editor.seconds(s, px)
                val t = System.nanoTime()
                val r = editor.run(s, now)
                println("AIEDIT $name ${s.tool} ${s.thing ?: ""} ${now.width}x${now.height} guess ${guess.toInt()} s, took ${"%.1f".format((System.nanoTime() - t) / 1e9)} s ${r.nothing ?: ""}")
                r.image?.let { now = it }
            }
            File(out, "$name-1.jpg").writeBytes(now.encodeToData(EncodedImageFormat.JPEG, 90)!!.bytes)
        }
        go("01-car", "3-car-on-street.jpg", "Remove the car and make the sky more blue")
        go("03-red", "3-car-on-street.jpg", "make the car red")
        go("04-person", "1-person-on-beach.jpg", "remove the person")
        go("06-wires", "4-power-lines.jpg", "Remove the power lines and sharpen it")
        go("07-text", "5-text-on-wall.jpg", "remove the text")
        go("08-old", "1-person-on-beach.jpg", "Fix this old photo, add colour and make it bigger", 560) { img ->
            val p = WorkPhoto.of(img); val r = java.util.Random(1)
            p.with(IntArray(p.full.size) { i -> val l = (0.299f * (p.full[i] shr 16 and 255) + 0.587f * (p.full[i] shr 8 and 255) + 0.114f * (p.full[i] and 255) + r.nextGaussian() * 9).toInt().coerceIn(0, 255); (255 shl 24) or (l * 0x10101) }).toImage()
        }
        go("09-blur", "2-tourist-at-monument.jpg", "blur the background")
        go("11-cut", "2-tourist-at-monument.jpg", "cut out and put it on white")
        go("12-unblur", "2-tourist-at-monument.jpg", "unblur", 700) { img -> // a shaky hand: the same picture 9 times, a little to the side
            picture(img.width, img.height) { c -> for (i in 0..8) c.drawImage(img, i - 4f, (i - 4) * 0.4f, org.jetbrains.skia.Paint().apply { alpha = 255 / (i + 1) }) }
        }
        go("13-rain", "2-tourist-at-monument.jpg", "remove the rain", 560)
    }
}

package app.editorcut.desktop.core.ai

import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AiTest {
    private val modelsDir: File? = System.getProperty("models.dir")?.let(::File)?.takeIf { it.isDirectory }

    private fun picture(w: Int, h: Int, draw: (org.jetbrains.skia.Canvas) -> Unit): Image =
        Surface.makeRasterN32Premul(w, h).run { draw(canvas); makeImageSnapshot() }

    /** A store whose "internet" is a map of address to bytes. */
    private fun fakeStore(files: Map<String, ByteArray>, dir: File = Files.createTempDirectory("ec-models").toFile()) =
        ModelStore(dir) { uri -> files[uri.toString()]?.let(::ByteArrayInputStream) ?: throw java.io.IOException("404") }

    private fun model(bytes: ByteArray, vararg urls: String) = AiModels.all.first { !it.bundled }.copy(
        id = "test", fileName = "test.onnx", sha256 = ModelStore.sha256(bytes), size = bytes.size.toLong(), urls = urls.toList()
    )

    @Test
    fun catalogueIsPinnedAndHttps() {
        assertEquals(AiModels.all.size, AiModels.all.map { it.id }.toSet().size)
        for (m in AiModels.all) {
            assertTrue(m.sha256.matches(Regex("[0-9a-f]{64}")), m.id)
            assertTrue(m.size > 0 && m.urls.isNotEmpty() && m.urls.all { it.startsWith("https://") }, m.id)
            assertTrue(m.licence in setOf("Apache-2.0", "BSD-3-Clause", "MIT"), m.id)
        }
        assertEquals(1, AiModels.all.count { it.bundled })
    }

    @Test
    fun downloadsAreCheckedBeforeUse() {
        val good = ByteArray(300_000) { (it * 7).toByte() }
        val m = model(good, "https://a.example/m", "https://b.example/m")
        // First mirror broken, second fine.
        val store = fakeStore(mapOf("https://b.example/m" to good))
        var last = 0f
        store.download(m, progress = { last = it })
        assertTrue(store.isReady(m)); assertEquals(1f, last, 0.001f)
        assertEquals(good.size, store.bytes(m).size)
        // A file changed on disk (same size, same time) is noticed when it is loaded, and deleted.
        val f = File(store.dir, m.fileName)
        val time = f.lastModified()
        f.writeBytes(good.copyOf().also { it[5] = 99 })
        f.setLastModified(time)
        assertFailsWith<AiException> { store.bytes(m) }
        assertFalse(f.exists())
        assertNull(store.verifiedFile(m))
        // Wrong content, too long, cancelled: nothing kept, no leftovers.
        val bad = fakeStore(mapOf("https://a.example/m" to good.copyOf().also { it[0] = 1 }), store.dir)
        assertFailsWith<AiException> { bad.download(m.copy(urls = listOf("https://a.example/m"))) }
        val long = fakeStore(mapOf("https://a.example/m" to good + ByteArray(10)), store.dir)
        assertFailsWith<AiException> { long.download(m.copy(urls = listOf("https://a.example/m"))) }
        assertFailsWith<AiCancelledException> { store.download(m, isCancelled = { true }) }
        assertFalse(store.isReady(m))
        assertTrue(store.dir.listFiles()!!.isEmpty(), store.dir.listFiles()!!.joinToString())
        assertTrue(store.delete(m))
    }

    @Test
    fun onlyHttpsIsAllowed() {
        assertFailsWith<AiException> { ModelStore.httpsGet(URI("http://example.com/model.onnx")) }
        assertFailsWith<AiException> { ModelStore.httpsGet(URI("file:///etc/passwd")) }
    }

    @Test
    fun halfFloats() {
        for (v in listOf(0f, 1f, 0.5f, 0.333f, 0.0001f, 65504f, -2f)) {
            assertEquals(v, Half.toFloat(Half.fromFloat(v)), abs(v) * 0.001f + 1e-4f)
        }
    }

    @Test
    fun builtInModelRemovesABackground() {
        val engine = AiEngine(ModelStore(Files.createTempDirectory("ec-models").toFile()))
        assertTrue(engine.store.isReady(AiModels.U2NETP))
        // A red ball on a plain light background.
        val img = picture(300, 200) { c ->
            c.clear(0xFFE8E8E0.toInt())
            c.drawCircle(150f, 100f, 70f, Paint().apply { color = 0xFFD03020.toInt(); isAntiAlias = true })
        }
        val out = engine.removeBackground(img, AiModels.U2NETP)
        assertEquals(300, out.width); assertEquals(200, out.height)
        val px = Pixels.rgba(out)
        fun alpha(x: Int, y: Int) = px[(y * 300 + x) * 4 + 3].toInt() and 0xFF
        assertTrue(alpha(150, 100) > 200, "ball kept: ${alpha(150, 100)}")
        assertTrue(alpha(5, 5) < 60, "background removed: ${alpha(5, 5)}")
        // Colour of kept pixels unchanged.
        assertTrue(abs((px[(100 * 300 + 150) * 4].toInt() and 0xFF) - 0xD0) <= 3)
        engine.close()
    }

    @Test
    fun upscaleSizesAndLimits() {
        val engine = AiEngine(ModelStore(Files.createTempDirectory("ec-models").toFile()))
        assertEquals(400 to 300, engine.upscaledSize(100, 75, 4))
        assertNull(engine.upscaledSize(8000, 6000, 4))
        assertNull(engine.upscaledSize(20000, 10, 4))
        val fast = AiModels.byId("esrgan-fast")!!
        assertFailsWith<AiException> { engine.upscale(picture(10, 10) {}, fast, 4) } // not downloaded
        assertFailsWith<AiException> { engine.upscale(picture(10, 10) {}, AiModels.byId("esrgan-x2plus")!!, 4) }
    }

    @Test
    fun realModelsWhenAvailable() {
        val dir = modelsDir ?: return
        val engine = AiEngine(ModelStore(dir))
        val img = picture(150, 90) { c ->
            c.clear(0xFF3060A0.toInt())
            c.drawRect(org.jetbrains.skia.Rect(40f, 20f, 110f, 70f), Paint().apply { color = 0xFFF0C040.toInt() })
        }
        for ((id, times) in listOf("esrgan-fast" to 4, "esrgan-fast" to 2, "esrgan-x2plus" to 2, "esrgan-anime" to 4)) {
            val m = AiModels.byId(id)!!
            if (!engine.store.isReady(m)) continue
            var p = 0f
            val out = engine.upscale(img, m, times, progress = { p = it })
            assertEquals(150 * times, out.width, id); assertEquals(90 * times, out.height, id)
            assertEquals(1f, p, 0.001f)
            val px = Pixels.rgba(out)
            fun at(x: Int, y: Int) = (y * out.width + x) * 4
            // Flat areas keep their colour; no seams at tile edges (tile = 128 input pixels).
            val bg = at(5 * times, 80 * times)
            assertTrue(abs((px[bg + 2].toInt() and 0xFF) - 0xA0) < 20, "$id blue ${px[bg + 2].toInt() and 0xFF}")
            val inside = at(75 * times, 45 * times)
            assertTrue(abs((px[inside].toInt() and 0xFF) - 0xF0) < 20, "$id yellow")
            val seamL = at(128 * times - 1, 80 * times); val seamR = at(128 * times, 80 * times)
            for (c in 0..2) assertTrue(abs((px[seamL + c].toInt() and 0xFF) - (px[seamR + c].toInt() and 0xFF)) < 12, "$id seam")
            // Cancel stops it.
            assertFailsWith<AiCancelledException> { engine.upscale(img, m, times, isCancelled = { true }) }
        }
        // Transparency is kept.
        val fast = AiModels.byId("esrgan-fast")!!
        if (engine.store.isReady(fast)) {
            val clear = picture(40, 40) { c -> c.clear(0); c.drawRect(org.jetbrains.skia.Rect(0f, 0f, 20f, 40f), Paint().apply { color = 0xFF00FF00.toInt() }) }
            val px = Pixels.rgba(engine.upscale(clear, fast, 2))
            assertEquals(0, px[(40 * 80 + 70) * 4 + 3].toInt() and 0xFF)
            assertEquals(0xFF, px[(40 * 80 + 10) * 4 + 3].toInt() and 0xFF)
        }
        val modnet = AiModels.byId("modnet")!!
        if (engine.store.isReady(modnet)) {
            val out = engine.removeBackground(picture(400, 300) { c -> c.clear(0xFF808080.toInt()) }, modnet)
            assertNotNull(out); assertEquals(400, out.width)
        }
        engine.close()
    }

    @Test
    fun stopWorksEvenWhenTheConnectionHangs() {
        val good = ByteArray(300_000) { it.toByte() }
        val m = model(good, "https://a.example/m")
        val dir = Files.createTempDirectory("ec-hang").toFile()
        // A connection that sends a little and then nothing, until it is closed.
        val hanging = object : InputStream() {
            var sent = 0
            @Volatile var closed = false
            override fun read(): Int = throw UnsupportedOperationException()
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (sent < 1000) { sent += 1000; return 1000 }
                while (!closed) Thread.sleep(20)
                throw java.io.IOException("closed")
            }
            override fun close() { closed = true }
        }
        val store = ModelStore(dir) { hanging }
        val stop = java.util.concurrent.atomic.AtomicBoolean(false)
        val t0 = System.nanoTime()
        Thread { Thread.sleep(300); stop.set(true) }.start()
        assertFailsWith<AiCancelledException> { store.download(m, isCancelled = { stop.get() }) }
        assertTrue(System.nanoTime() - t0 < 10_000_000_000L, "stopped quickly")
        assertTrue(dir.listFiles()!!.isEmpty())
    }

    @Test
    fun cleanUpKeepsDownloadsInProgress() {
        val dir = Files.createTempDirectory("ec-clean").toFile()
        val fresh = File(dir, ".editorcut-model-1.part").apply { writeText("x") }
        val old = File(dir, ".editorcut-model-2.part").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 2 * 3600_000L) }
        ModelStore(dir).cleanUp()
        assertTrue(fresh.exists()); assertFalse(old.exists())
    }

    @Test
    fun usageReportingIsTurnedOff() {
        val engine = AiEngine(ModelStore(Files.createTempDirectory("ec-tel").toFile()))
        assertNotNull(engine.runtimeVersion) // starts ONNX Runtime
        assertTrue(OrtPrivacy.isDisabled(), "${OrtPrivacy.VARIABLE} is set for ONNX Runtime")
        engine.close()
    }

    @Test
    fun modelsHaveTwoPinnedHttpsAddresses() {
        for (m in AiModels.all) {
            assertEquals(2, m.urls.size, m.id)
            assertTrue(m.urls.all { it.startsWith("https://") && !it.contains("/resolve/main/") }, m.id)
        }
    }
}

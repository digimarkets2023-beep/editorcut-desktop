package app.editorcut.desktop.core.photo

import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BatchConverterTest {

    private fun photo(w: Int, h: Int, f: PhotoFormat) =
        PhotoIo.encode(TestImages.image(w, h) { _, _ -> 0xFF2266AA.toInt() }, SaveOptions(f))

    private fun withDir(block: (File) -> Unit) {
        val d = Files.createTempDirectory("ec-batch").toFile()
        try { block(d) } finally { d.deleteRecursively() }
    }

    @Test
    fun convertsResizesAndNeverOverwrites() = withDir { dir ->
        val input = dir.resolve("in").apply { mkdirs() }
        input.resolve("a.png").writeBytes(photo(400, 200, PhotoFormat.Png))
        input.resolve("b.jpg").writeBytes(photo(100, 300, PhotoFormat.Jpeg))
        input.resolve("sub").mkdirs(); input.resolve("sub/c.webp").writeBytes(photo(50, 50, PhotoFormat.Webp))
        input.resolve("notes.txt").writeText("not a photo")
        input.resolve("broken.jpg").writeText("broken")
        val out = input.resolve("converted").apply { mkdirs() }
        out.resolve("a.jpg").writeText("keep me")
        out.resolve("old.png").writeBytes(photo(10, 10, PhotoFormat.Png)) // inside input: must be skipped

        val flat = BatchConverter.listPhotos(input, recursive = false, exclude = out)
        assertEquals(listOf("a.png", "b.jpg", "broken.jpg"), flat.map { it.name })
        val all = BatchConverter.listPhotos(input, recursive = true, exclude = out)
        assertEquals(listOf("a.png", "b.jpg", "broken.jpg", "c.webp"), all.map { it.name })

        val progress = mutableListOf<Int>()
        val results = runBlocking {
            BatchConverter().convert(all, out, BatchOptions(SaveOptions(PhotoFormat.Jpeg), maxLongSide = 200)) { d, _, _ -> progress += d }
        }
        assertEquals(listOf(1, 2, 3, 4), progress)
        val done = results.filterIsInstance<BatchResult.Done>().associate { it.input.name to it.output.name }
        assertEquals(mapOf("a.png" to "a (1).jpg", "b.jpg" to "b.jpg", "c.webp" to "c.jpg"), done)
        assertEquals("keep me", out.resolve("a.jpg").readText(), "existing file untouched")
        val failed = results.filterIsInstance<BatchResult.Failed>().single()
        assertEquals("broken.jpg", failed.input.name)
        val a = PhotoIo.read(out.resolve("a (1).jpg"))
        assertEquals(200, a.width); assertEquals(100, a.height)
        val c = PhotoIo.read(out.resolve("c.jpg"))
        assertEquals(50, c.width, "small photos are not enlarged")
        assertTrue(input.resolve("a.png").readBytes().contentEquals(photo(400, 200, PhotoFormat.Png)), "input unchanged")
    }

    @Test
    fun cancelStops() = withDir { dir ->
        val files = (1..20).map { i -> dir.resolve("p$i.png").apply { writeBytes(photo(300, 300, PhotoFormat.Png)) } }
        val out = dir.resolve("out")
        var seen = 0
        runBlocking {
            coroutineScope {
                val job: Job = launch {
                    BatchConverter().convert(files, out, BatchOptions(SaveOptions(PhotoFormat.Webp))) { d, _, _ ->
                        seen = d
                        if (d == 3) this@launch.cancel()
                    }
                }
                job.join()
            }
        }
        assertEquals(3, seen)
        assertTrue(out.list()!!.size <= 4, "stopped soon after cancel: ${out.list()!!.size}")
    }

    @Test
    fun scanSkipsHiddenFoldersLinksAndLoops() = withDir { dir ->
        val root = dir.resolve("root").apply { mkdirs() }
        root.resolve("a.png").writeBytes(photo(10, 10, PhotoFormat.Png))
        root.resolve(".cache").mkdirs(); root.resolve(".cache/hidden.png").writeBytes(photo(10, 10, PhotoFormat.Png))
        val outside = dir.resolve("outside").apply { mkdirs() }
        outside.resolve("secret.png").writeBytes(photo(10, 10, PhotoFormat.Png))
        // Links need extra rights on Windows; test them when the OS allows.
        val linked = runCatching {
            Files.createSymbolicLink(root.resolve("loop").toPath(), root.toPath())
            Files.createSymbolicLink(root.resolve("out").toPath(), outside.toPath())
        }.isSuccess
        val names = BatchConverter.listPhotos(root, recursive = true).map { it.name }
        assertEquals(listOf("a.png"), names, "links=$linked")
        var calls = 0
        assertEquals(0, BatchConverter.listPhotos(root, recursive = true, isActive = { calls++ < 0 }).size, "stops when cancelled")
    }

    @Test
    fun names() {
        assertEquals(listOf("x.png", "x (1).png", "x (2).png"), BatchConverter.candidateNames("x", "png").take(3).toList())
    }
}

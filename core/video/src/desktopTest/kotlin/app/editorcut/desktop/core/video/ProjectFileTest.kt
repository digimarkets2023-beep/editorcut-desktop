package app.editorcut.desktop.core.video

import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Project files, including damaged ones and ones made to do harm. No FFmpeg needed. */
class ProjectFileTest {
    private val dir: File = Files.createTempDirectory("ec-proj").toFile().canonicalFile

    @AfterTest
    fun cleanup() { dir.deleteRecursively() }

    private fun media(name: String, size: Int = 5000) = File(dir, name).apply { parentFile.mkdirs(); writeBytes(ByteArray(size) { (it * 31 + size).toByte() }) }
    private fun clip(id: Long, f: File) = Clip(id, f.path, ClipKind.Video, 4_000_000, 500_000, 3_000_000, 640, 360, true, 30.0, volume = 0.5f)
    private fun sample(a: File, b: File, m: File) = VideoProject(
        clips = listOf(clip(1, a), clip(2, b).copy(transition = Transition(TransitionKind.Wipe, 400_000)), clip(5, a)),
        aspect = Aspect.Tall, nextId = 6,
        texts = listOf(VideoText(3, "Hello \u0939\u093f \"quoted\"", 100_000, 900_000, fadeUs = 200_000)),
        music = listOf(MusicItem(4, m.path, 8_000_000, 0, 0, 5_000_000, 0.7f, 100_000, 300_000))
    )
    private fun sample() = sample(media("in/a b.mp4"), media("in/b.mp4", 6000), media("in/song.mp3", 7000))
    private fun leftovers() = dir.walk().filter { it.name.endsWith(".tmp") || it.name.contains(".part") }.toList()

    private fun zip(name: String, vararg entries: Pair<String, ByteArray>) = File(dir, name).apply {
        ZipOutputStream(outputStream()).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
    }
    private fun esc(s: String) = s.replace("\\", "\\\\")
    private fun doc(path: String, ref: String = "", format: Int = 1) =
        """{"format":$format,"future":true,"project":{"clips":[{"id":1,"path":"${esc(path)}","kind":"Video","sourceDurationUs":4000000,"inUs":0,"outUs":2000000,"width":640,"height":360,"hasAudio":true}],"nextId":2},"media":[$ref]}""".encodeToByteArray()

    @Test
    fun saveAndOpenKeepsEverything() = runBlocking {
        val p = sample()
        val f = File(dir, "trip.ecproj")
        ProjectFiles.save(p, f)
        val o = ProjectFiles.open(f, null)
        assertEquals(p, o.project)
        assertEquals(emptyList(), o.missing)
        assertNull(o.unpackedTo)
        // Saving over it works, and no work files stay behind.
        ProjectFiles.save(p.copy(aspect = Aspect.Square), f)
        assertEquals(Aspect.Square, ProjectFiles.open(f, null).project.aspect)
        assertEquals(emptyList(), leftovers())
    }

    @Test
    fun movedTogetherIsFoundAndMissingIsReported() = runBlocking {
        val home = File(dir, "home").apply { mkdirs() }
        val a = media("home/clips/a.mp4"); val b = media("home/clips/b.mp4"); val m = media("home/song.mp3")
        ProjectFiles.save(sample(a, b, m), File(home, "x.ecproj"))
        val moved = File(dir, "moved")
        assertTrue(home.renameTo(moved))
        val o = ProjectFiles.open(File(moved, "x.ecproj"), null)
        assertEquals(emptyList(), o.missing)
        assertEquals(File(moved, "clips/a.mp4"), File(o.project.clips[0].path))
        File(moved, "clips/b.mp4").delete()
        val gone = ProjectFiles.open(File(moved, "x.ecproj"), null)
        assertEquals(listOf("b.mp4"), gone.missing.map(ProjectFiles::fileName))
        assertEquals(3, gone.project.clips.size, "the clip is kept so it can be found again")
    }

    @Test
    fun packedCopyOpensWithoutTheOriginals() = runBlocking {
        val p = sample()
        val bytes = File(p.clips[0].path).readBytes()
        val out = File(dir, "away/pack.ecproj").apply { parentFile.mkdirs() }
        var last = 0f
        ProjectFiles.pack(p, out) { assertTrue(it >= last); last = it }
        assertEquals(1f, last)
        ZipFile(out).use { z ->
            assertEquals(4, z.size(), "project.json and three files (one is used twice)")
            assertFalse(dir.name in z.getInputStream(z.getEntry("project.json")).readAllBytes().decodeToString(), "folders are not written into it")
        }
        File(dir, "in").deleteRecursively()
        val o = ProjectFiles.open(out, null)
        assertEquals(emptyList(), o.missing)
        assertEquals(File(dir, "away/pack media"), o.unpackedTo)
        assertContentEquals(bytes, File(o.project.clips[0].path).readBytes())
        assertEquals(o.project.clips[0].path, o.project.clips[2].path)
        assertEquals(p.texts, o.project.texts)
        // Again: the same files are used, not copied again. A changed file is not overwritten.
        val again = ProjectFiles.open(out, null)
        assertEquals(o.project, again.project)
        assertEquals(3, o.unpackedTo!!.listFiles()!!.size)
        File(o.project.clips[0].path).writeText("changed by the user")
        val third = ProjectFiles.open(out, null)
        assertContentEquals(bytes, File(third.project.clips[0].path).readBytes())
        assertEquals("changed by the user", File(o.project.clips[0].path).readText())
        assertEquals(emptyList(), leftovers())
    }

    @Test
    fun harmfulPathsAreNeverUsed() = runBlocking {
        val victim = media("in/victim.mp4").readBytes()
        // Climbing out of the media folder, absolute names, and a program posing as media.
        for (bad in listOf("media/../../evil.mp4", "media/..\\..\\evil.mp4", "media/C:\\evil.mp4", "media/evil.exe", "media/CON.mp4", "media/evil.mp4:stream")) {
            val f = zip("bad.ecproj", "project.json" to doc("m", """{"path":"m","packed":"${esc(bad)}"}"""), bad to ByteArray(100) { 1 })
            val o = ProjectFiles.open(f, null)
            val got = File(o.project.clips.single().path).canonicalFile
            assertEquals(File(dir, "bad media"), got.parentFile, bad)
            assertTrue(got.name.startsWith("1-") && got.extension in setOf("mp4", "media"), got.name)
            File(dir, "bad media").deleteRecursively()
        }
        assertContentEquals(victim, File(dir, "in/victim.mp4").readBytes())
        // A name outside media/ and one that is not there are refused.
        for (bad in listOf("project.json", "../x.mp4", "media/none.mp4")) {
            val f = zip("bad2.ecproj", "project.json" to doc("m", """{"path":"m","packed":"$bad"}"""))
            assertFailsWith<ProjectException>(bad) { ProjectFiles.open(f, null) }
        }
        // Network and device paths are replaced by a harmless place next to the project.
        for (bad in listOf("\\\\server\\share\\x.mp4", "//server/share/x.mp4", "\\\\?\\C:\\x.mp4", "\\\\.\\pipe\\x", "x.mp4")) {
            val f = zip("net.ecproj", "project.json" to doc(bad, """{"path":"${esc(bad)}","relative":"${esc(bad)}"}"""))
            val o = ProjectFiles.open(f, null)
            assertTrue(o.project.clips.all { File(it.path).parentFile == dir }, "$bad -> ${o.project.clips}")
            assertEquals(1, o.missing.size)
        }
    }

    @Test
    fun damagedFilesGiveAClearMessage() = runBlocking {
        val files = listOf(
            File(dir, "text.ecproj").apply { writeText("hello") },
            File(dir, "empty.ecproj").apply { writeText("") },
            zip("other.ecproj", "readme.txt" to ByteArray(3)),
            zip("json.ecproj", "project.json" to "{\"project\":".encodeToByteArray()),
            zip("deep.ecproj", "project.json" to ("{\"future\":" + "[".repeat(200_000)).encodeToByteArray()),
            zip("huge.ecproj", "project.json" to ByteArray(17 * 1024 * 1024) { ' '.code.toByte() }),
            zip("bomb.ecproj", "project.json" to doc("m", """{"path":"m","packed":"media/a.mp4"}"""), "media/a.mp4" to ByteArray(20 * 1024 * 1024)),
            File(dir, "none.ecproj")
        )
        for (f in files) {
            val e = assertFailsWith<ProjectException>(f.name) { ProjectFiles.open(f, null) }
            assertTrue(f.name in e.message!! && dir.path !in e.message!!, e.message)
        }
        val newer = zip("newer.ecproj", "project.json" to doc("x", format = 99))
        assertTrue("newer version" in assertFailsWith<ProjectException> { ProjectFiles.open(newer, null) }.message!!)
        // Cut off in the middle.
        val p = sample()
        val good = File(dir, "good.ecproj")
        ProjectFiles.pack(p, good)
        val cut = File(dir, "cut.ecproj").apply { writeBytes(good.readBytes().copyOf((good.length() / 2).toInt())) }
        assertFailsWith<ProjectException> { ProjectFiles.open(cut, null) }
        // Packing with a missing file leaves the old copy alone.
        val before = good.readBytes()
        File(p.clips[1].path).delete()
        assertFailsWith<ProjectException> { ProjectFiles.pack(p, good) }
        assertContentEquals(before, good.readBytes())
        assertEquals(emptyList(), leftovers())
    }

    @Test
    fun recentListAndRecovery() = runBlocking {
        val data = File(dir, "data")
        val s = ProjectStore(data)
        assertEquals(emptyList(), s.recent())
        val p = sample()
        for (i in 1..25) s.addRecent(File(dir, "p$i.ecproj"), p)
        s.addRecent(File(dir, "p20.ecproj"), p)
        val r = ProjectStore(data).recent()
        assertEquals(20, r.size)
        assertEquals("p20", r[0].name)
        assertEquals(p.durationUs, r[0].durationUs)
        assertFalse(s.removeRecent(r[0].path).any { it.name == "p20" })
        File(data, "recent-projects.json").writeText("[{\"path\":\"\\\\\\\\server\\\\x.ecproj\"},{\"path\":\"${esc(File(dir, "ok.ecproj").path)}\"}]")
        assertEquals(listOf("ok"), s.recent().map { it.name }, "network places are not kept")
        File(data, "recent-projects.json").writeText("broken")
        assertEquals(emptyList(), s.recent())

        // A copy in use by a running app is not offered; after a crash it is.
        val home = File(dir, "home.ecproj")
        assertTrue(s.keep(p, home))
        assertEquals(emptyList(), ProjectStore(data).lost())
        File(data, "recovery").listFiles()!!.single { it.extension == "ecproj" }.copyTo(File(data, "recovery/crashed.ecproj"))
        val next = ProjectStore(data)
        val lost = next.lost().single()
        val o = ProjectFiles.open(lost, null)
        assertEquals(p, o.project)
        assertEquals(home, o.original)
        next.deleteLost(lost)
        assertEquals(emptyList(), next.lost())
        s.close()
        assertEquals(0, File(data, "recovery").listFiles()!!.size, "a normal end leaves nothing")
        // Without a data folder nothing is kept, and nothing fails.
        assertFalse(ProjectStore(null).keep(p, null))
    }

    @Test
    fun packedMediaIsCheckedAndUnpackedOnce() = runBlocking {
        val p = sample()
        val good = File(dir, "in2/good.ecproj").apply { parentFile.mkdirs() }
        ProjectFiles.pack(p, good)
        // One wrong byte in the middle of a video: refused, and nothing is left behind.
        val bytes = good.readBytes()
        val inside = File(p.clips[1].path).readBytes().copyOfRange(1000, 1040)
        val at = (0..bytes.size - 40).first { i -> inside.indices.all { bytes[i + it] == inside[it] } }
        bytes[at] = (bytes[at] + 1).toByte()
        val bad = File(dir, "in2/bad.ecproj").apply { writeBytes(bytes) }
        assertTrue("damaged" in assertFailsWith<ProjectException> { ProjectFiles.open(bad, null) }.message!!)
        assertFalse(File(dir, "in2/bad media").exists())
        // Many names for one entry give one file, not a full disk.
        val refs = (1..50).joinToString(",") { """{"path":"m$it","packed":"media/a.mp4"}""" }
        val clips = (1..50).joinToString(",") { """{"id":$it,"path":"m$it","kind":"Video","sourceDurationUs":4000000,"inUs":0,"outUs":2000000,"width":64,"height":36,"hasAudio":true}""" }
        val many = zip("many.ecproj", "project.json" to """{"project":{"clips":[$clips]},"media":[$refs]}""".encodeToByteArray(), "media/a.mp4" to ByteArray(9000) { 3 })
        val o = ProjectFiles.open(many, null)
        assertEquals(50, o.project.clips.size)
        assertEquals(1, o.unpackedTo!!.listFiles()!!.size)
    }

    @Test
    fun twoFilesWithOneNameAreNotMixedUp() = runBlocking {
        val a = media("d/day1/clip.mp4"); val b = media("d/day2/clip.mp4"); val m = media("d/s.mp3")
        val f = File(dir, "d/x.ecproj")
        ProjectFiles.save(sample(a, b, m), f)
        a.delete(); b.delete(); media("d/clip.mp4")
        assertEquals(2, ProjectFiles.open(f, null).missing.size, "the file beside the project could be either")
    }
}

package app.editorcut.desktop.core.video

import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.probe.MediaProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The audio editor's engine with the bundled FFmpeg. Skipped when FFmpeg is not built. */
class SoundTest {
    private val install = FfmpegLocator.locate()
    private val dir = Files.createTempDirectory("ec-sound-test").toFile()

    @AfterTest
    fun cleanup() { dir.deleteRecursively() }

    private fun ffmpeg(vararg args: String) {
        val p = ProcessBuilder(listOf(install!!.ffmpeg.path, "-hide_banner", "-v", "error", "-y") + args).redirectErrorStream(true).start()
        val out = p.inputStream.readAllBytes().decodeToString()
        check(p.waitFor() == 0) { "ffmpeg failed: $out" }
    }

    private fun rms(f: File, a: Double, b: Double): Double {
        val p = ProcessBuilder(install!!.ffmpeg.path, "-v", "error", "-ss", "$a", "-t", "${b - a}", "-i", f.path,
            "-vn", "-ac", "1", "-ar", "8000", "-f", "s16le", "pipe:1").start()
        val bytes = p.inputStream.readAllBytes()
        p.waitFor()
        var sum = 0.0
        for (i in 0 until bytes.size / 2) {
            val s = ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768.0
            sum += s * s
        }
        return if (bytes.size < 2) 0.0 else sqrt(sum / (bytes.size / 2))
    }

    /** A loud tone (peak 0.5, about 0.35 RMS; FFmpeg's sine is 1/8 loud) with a title tag, at 44.1 kHz. */
    private fun tone(name: String = "song.wav", seconds: Int = 3): File = File(dir, name).also {
        ffmpeg("-filter_complex", "sine=f=440:d=$seconds:r=44100,volume=4", "-metadata", "title=My song", it.path)
    }

    private fun edit(f: File): SoundEdit {
        val info = runBlocking { MediaProbe(install!!).probe(f) }
        return SoundEdit(f.path, secondsToUs(info.durationSeconds ?: 0.0), channels = info.audio.first().channels)
    }

    @Test
    fun everyFormatIsWrittenWithTrimFadesAndLevel() {
        if (install == null) return
        val src = tone()
        val e = edit(src).copy(inUs = 500_000, outUs = 2_500_000, volume = 0.5f, fadeInUs = 400_000, fadeOutUs = 400_000)
        val tools = SoundTools(install)
        for (format in SoundFormat.entries) {
            val out = File(dir, "out.${format.extension}")
            runBlocking { tools.export(e, SoundSettings(format, kbps = 192), out) {} }
            val info = runBlocking { MediaProbe(install).probe(out) }
            val a = info.audio.single()
            val expectedCodec = when (format) { SoundFormat.Mp3 -> "mp3"; SoundFormat.M4a -> "aac"; SoundFormat.Wav -> "pcm_s16le"; else -> format.codec.removePrefix("lib") }
            assertEquals(expectedCodec, a.codec, "$format")
            assertTrue(abs(info.durationSeconds!! - 2.0) < 0.08, "$format length ${info.durationSeconds}")
            assertEquals(if (format == SoundFormat.Opus) 48_000 else 44_100, a.sampleRate, "$format rate")
            // Half the level in the middle; quiet at both ends (fades).
            val mid = rms(out, 0.8, 1.2)
            assertTrue(mid in 0.14..0.21, "$format middle $mid")
            assertTrue(rms(out, 0.0, 0.05) < mid / 4, "$format fade in")
            assertTrue(rms(out, 1.94, 1.99) < mid / 4, "$format fade out")
            assertTrue(dir.listFiles()!!.none { it.name.contains(".part-") })
        }
    }

    @Test
    fun tagsAreKeptOrRemoved() {
        if (install == null) return
        val src = tone()
        val tools = SoundTools(install)
        fun tag(f: File, key: String = "title"): String {
            val p = ProcessBuilder(install.ffprobe.path, "-v", "error", "-show_entries", "format_tags=$key", "-of", "csv=p=0", f.path).start()
            return p.inputStream.readAllBytes().decodeToString().trim().also { p.waitFor() }
        }
        fun title(f: File) = tag(f)
        // A phone recording's place and device must never be copied.
        val phone = File(dir, "phone.m4a").also {
            ffmpeg("-filter_complex", "sine=f=440:d=1", "-metadata", "title=Walk", "-metadata", "location=+48.8584+002.2945/",
                "-metadata", "artist=Sam", "-c:a", "aac", it.path)
        }
        assertEquals("+48.8584+002.2945/", tag(phone, "location"), "the test file has a place")
        val shared = File(dir, "shared.mp3")
        runBlocking { tools.export(edit(phone), SoundSettings(SoundFormat.Mp3), shared) {} }
        assertEquals("Walk", tag(shared)); assertEquals("Sam", tag(shared, "artist"))
        assertEquals("", tag(shared, "location"))
        val kept = File(dir, "kept.mp3")
        runBlocking { tools.export(edit(src), SoundSettings(SoundFormat.Mp3, keepTags = true), kept) {} }
        assertEquals("My song", title(kept))
        val bare = File(dir, "bare.mp3")
        runBlocking { tools.export(edit(src), SoundSettings(SoundFormat.Mp3, keepTags = false), bare) {} }
        assertEquals("", title(bare))
    }

    @Test
    fun loudnessIsEvenedOut() {
        if (install == null) return
        val quiet = File(dir, "quiet.flac").also { ffmpeg("-filter_complex", "sine=f=440:d=4:r=48000,volume=0.16", it.path) }
        val out = File(dir, "loud.wav")
        runBlocking { SoundTools(install).export(edit(quiet).copy(normalize = true), SoundSettings(SoundFormat.Wav), out) {} }
        val info = runBlocking { MediaProbe(install).probe(out) }
        assertEquals(48_000, info.audio.single().sampleRate)
        assertTrue(rms(out, 1.0, 3.0) > rms(quiet, 1.0, 3.0) * 5, "louder")
    }

    @Test
    fun waveformShowsWhereTheSoundIs() {
        if (install == null) return
        // 1 s of silence, then 1 s of tone.
        val f = File(dir, "half.wav").also {
            ffmpeg("-filter_complex", "anullsrc=r=44100:cl=mono,atrim=0:1[s];sine=f=300:d=1:r=44100,volume=6.4[t];[s][t]concat=n=2:v=0:a=1", it.path)
        }
        val peaks = runBlocking { SoundTools(install).waveform(f.path, 2_000_000, 100) }
        assertEquals(100, peaks.size)
        assertTrue(peaks.take(45).all { it < 0.02f }, "silent half")
        assertTrue(peaks.drop(55).all { it in 0.6f..0.9f }, "loud half: ${peaks.drop(55).min()}..${peaks.drop(55).max()}")
    }

    @Test
    fun stoppingLeavesNothingAndSameFileIsRefused() {
        if (install == null) return
        val long = tone("long.flac", 600)
        val tools = SoundTools(install)
        val out = File(dir, "stopped.ogg")
        runBlocking {
            val job = async { tools.export(edit(long), SoundSettings(SoundFormat.Ogg), out) {} }
            delay(800)
            val t0 = System.nanoTime()
            job.cancel()
            assertFailsWith<CancellationException> { job.await() }
            assertTrue((System.nanoTime() - t0) / 1_000_000 < 3000)
        }
        Thread.sleep(300)
        assertTrue(!out.exists())
        assertTrue(dir.listFiles()!!.none { it.name.contains(".part-") })
        val e = assertFailsWith<ExportException> { runBlocking { tools.export(edit(long), SoundSettings(SoundFormat.Flac), long) {} } }
        assertTrue(e.message!!.contains("different name"))
    }

    @Test
    fun previewPlaysTheKeptPartWithItsLevel() {
        if (install == null) return
        val src = tone()
        val e = edit(src).copy(inUs = 1_000_000, outUs = 2_000_000, volume = 0.5f).sanitized()
        val bytes = ByteArrayOutputStream()
        val ended = java.util.concurrent.CountDownLatch(1)
        val out = object : AudioOutput {
            var frames = 0L
            override fun write(buf: ByteArray, len: Int) { bytes.write(buf, 0, len); frames += len / 4 }
            override fun framesPlayed() = frames
            override fun drain() {}
            override fun close() {}
        }
        val player = SoundPlayer(SoundTools(install), e, 0, onEnd = { ended.countDown() }, openAudio = { out })
        player.start()
        assertTrue(ended.await(10, java.util.concurrent.TimeUnit.SECONDS))
        val b = bytes.toByteArray()
        assertTrue(abs(b.size / 4 - 48_000) < 600, "one second: ${b.size / 4}")
        var sum = 0.0
        for (i in 0 until b.size / 4) {
            val l = ((b[4 * i].toInt() and 0xFF) or (b[4 * i + 1].toInt() shl 8)).toShort() / 32768.0
            sum += l * l
        }
        val level = sqrt(sum / (b.size / 4))
        assertTrue(level in 0.14..0.21, "half level: $level")
        assertEquals(e.durationUs, player.clockUs())
    }

    @Test
    fun untrimmedFilesAreNotCutAtTheEstimatedLength() {
        if (install == null) return
        val tools = SoundTools(install)
        // The probed length can be an estimate: an untrimmed edit must not pass -ss/-t at all.
        val whole = SoundEdit("C:/a.mp3", 5_000_000)
        val cmd = tools.exportCommand(whole, SoundSettings(), 44_100, File("C:/b.mp3"))
        assertTrue("-ss" !in cmd && "-t" !in cmd, cmd.toString())
        val cut = tools.exportCommand(whole.copy(inUs = 1_000_000, outUs = 4_000_000), SoundSettings(), 44_100, File("C:/b.mp3"))
        assertTrue("-ss" in cmd.plus(cut) && "-t" in cut)
        // A real file whose probe says less than it holds keeps everything.
        val src = tone("full.wav", 3)
        val out = File(dir, "full.flac")
        runBlocking { tools.export(SoundEdit(src.path, 2_000_000, channels = 1), SoundSettings(SoundFormat.Flac), out) {} }
        val d = runBlocking { MediaProbe(install).probe(out) }.durationSeconds!!
        assertTrue(abs(d - 3.0) < 0.05, "kept all: $d")
    }

    @Test
    fun playlistsAreRefused() {
        if (install == null) return
        tone("a.wav", 1)
        val list = File(dir, "list.m3u8").apply { writeText("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\na.wav\n#EXT-X-ENDLIST\n") }
        val e = assertFailsWith<ExportException> {
            runBlocking { SoundTools(install).export(SoundEdit(list.path, 1_000_000), SoundSettings(SoundFormat.Wav), File(dir, "x.wav")) {} }
        }
        assertTrue(e.message!!.contains("cannot be used") || e.message!!.contains("Cannot read"), e.message)
    }

    @Test
    fun badValuesAreMadeSafe() {
        val e = SoundEdit("x.mp3", 5_000_000, inUs = -9, outUs = 99_000_000, volume = Float.NaN, fadeInUs = 9_000_000, fadeOutUs = -1).sanitized()
        assertEquals(0, e.inUs); assertEquals(5_000_000, e.outUs); assertEquals(1f, e.volume)
        assertEquals(2_500_000, e.fadeInUs); assertEquals(0, e.fadeOutUs)
        val s = SoundSettings(kbps = 7, sampleRate = 3).sanitized()
        assertEquals(192, s.kbps); assertEquals(null, s.sampleRate)
        assertEquals(48_000, SoundSettings(SoundFormat.Opus).rateFor(44_100))
        assertEquals(44_100, SoundSettings(SoundFormat.Mp3).rateFor(44_100))
        assertEquals(48_000, SoundSettings(SoundFormat.Mp3).rateFor(96_000))
        assertEquals(null, SoundSettings(SoundFormat.Flac).rateFor(0))
        assertEquals(listOf("title" to "A b", "artist" to "x".repeat(500)),
            SoundTools.keptTags(mapOf("title" to " A\u0007 b ", "artist" to "x".repeat(900), "location" to "+1+2", "make" to "Phone")))
    }
}

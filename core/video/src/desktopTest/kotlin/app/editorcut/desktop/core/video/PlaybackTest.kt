package app.editorcut.desktop.core.video

import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.probe.MediaProbe
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Decodes and plays real files made by the bundled FFmpeg. Skipped when FFmpeg is not built. */
class PlaybackTest {
    private val install = FfmpegLocator.locate()
    private val dir = Files.createTempDirectory("ec-video").toFile()

    private fun make(name: String, seconds: Int, size: String = "320x240", rate: Int = 30, sound: Boolean = true): File {
        val f = File(dir, name)
        val graph = "testsrc2=d=$seconds:s=$size:r=$rate[v]" + if (sound) ";sine=f=440:d=$seconds[a]" else ""
        val cmd = listOf(install!!.ffmpeg.path, "-hide_banner", "-v", "error", "-y", "-filter_complex", graph, "-map", "[v]") +
            (if (sound) listOf("-map", "[a]", "-c:a", "aac") else emptyList()) + listOf("-c:v", "mpeg4", "-q:v", "5", f.path)
        val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
        p.inputStream.readAllBytes()
        check(p.waitFor() == 0) { "could not make test video" }
        return f
    }

    private fun clipOf(f: File): Clip = runBlocking {
        val info = MediaProbe(install!!).probe(f)
        val v = info.video.first()
        val d = secondsToUs(info.durationSeconds ?: 0.0)
        Clip(0, f.path, ClipKind.Video, d, 0, d, v.displayWidth, v.displayHeight, info.hasAudio, v.fps)
    }

    @Test
    fun framesStripsAndSound() {
        if (install == null) return
        val c = clipOf(make("a.mp4", 2))
        val dec = ClipDecoder(install)
        val f = runBlocking { dec.frame(c, 1_000_000, 160, 160) }
        assertNotNull(f)
        assertEquals(160 to 120, f.width to f.height)
        assertTrue(f.bytes.any { it != 0.toByte() })
        // The very end still gives a picture.
        assertNotNull(runBlocking { dec.frame(c, c.durationUs, 160, 120) })
        assertEquals(5, runBlocking { dec.strip(c, 5, 40) }.size)
        // About 1 s of sound from 1 s in.
        val pipe = FfmpegPipe(dec.audioCommand(c, 1_000_000))
        val bytes = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (true) { val n = pipe.read(buf, 0, buf.size); if (n < 0) break; bytes.write(buf, 0, n) }
        pipe.close()
        val seconds = bytes.size() / (ClipDecoder.SAMPLE_RATE * 4.0)
        assertTrue(seconds in 0.9..1.1, "sound length $seconds")
    }

    @Test
    fun aStrangeNameIsAFileNotAnOption() {
        if (install == null) return
        val f = make("-y.mp4", 1)
        val c = clipOf(f)
        assertNotNull(runBlocking { ClipDecoder(install).frame(c, 0, 64, 48) })
    }

    @Test
    fun playsClipsInOrderAndInTime() {
        if (install == null) return
        val a = clipOf(make("a.mp4", 1))
        val b = clipOf(make("b.mp4", 1, size = "240x320", sound = false))
        var p = Timeline.add(VideoProject(), listOf(a, b))
        p = Timeline.trim(p, 1, 200_000, 900_000) // 0.7 s
        val frames = mutableListOf<RgbaFrame>()
        val done = CountDownLatch(1)
        val t0 = System.nanoTime()
        val ended = AtomicLong()
        val player = TimelinePlayer(
            ClipDecoder(install), p, 0, 200, 200,
            onFrame = { synchronized(frames) { frames += it } },
            onEnd = { ended.set(System.nanoTime() - t0); done.countDown() },
            openAudio = { null } // no sound card in tests: the computer's clock is used
        )
        player.start()
        assertTrue(done.await(15, TimeUnit.SECONDS), "playback ended")
        player.stop()
        val seconds = ended.get() / 1e9
        assertTrue(seconds in 1.6..3.5, "1.7 s of video took $seconds s")
        val shapes = synchronized(frames) { frames.map { it.width to it.height }.distinct() }
        assertEquals(listOf(200 to 150, 150 to 200), shapes, "first wide, then tall")
        val times = synchronized(frames) { frames.map { it.timeUs } }
        assertEquals(times.sorted(), times, "pictures in time order")
        assertTrue(times.size >= 30, "${times.size} pictures shown")
    }

    @Test
    fun stopIsQuickAndCleansUp() {
        if (install == null) return
        val a = clipOf(make("long.mp4", 6))
        val p = Timeline.add(VideoProject(), listOf(a))
        val player = TimelinePlayer(ClipDecoder(install), p, 2_000_000, 320, 240, onFrame = {}, onEnd = {}, openAudio = { null })
        player.start()
        Thread.sleep(400)
        val t = System.nanoTime()
        player.stop()
        assertTrue((System.nanoTime() - t) / 1e9 < 2.5, "stopped quickly")
        assertTrue(player.clockUs() >= 2_000_000)
    }

    @Test
    fun soundCardClockMoves() {
        if (install == null) return
        val a = clipOf(make("snd.mp4", 3))
        val p = Timeline.add(VideoProject(), listOf(a))
        var frames = 0
        val player = TimelinePlayer(ClipDecoder(install), p, 0, 320, 240, onFrame = { frames++ }, onEnd = {}, onError = { throw AssertionError(it) })
        player.start()
        val until = System.currentTimeMillis() + 10_000
        while (player.clockUs() < 500_000 && System.currentTimeMillis() < until) Thread.sleep(20)
        val reached = player.clockUs()
        player.stop()
        // With a sound card the clock follows the sound; without one (servers) the computer's clock.
        assertTrue(reached >= 500_000, "clock moved")
        assertTrue(frames >= 10, "$frames pictures")
    }

    /** Keeps the sound instead of playing it; the clock is how much was written. */
    private class Capture : AudioOutput {
        val bytes = java.io.ByteArrayOutputStream()
        override fun write(buf: ByteArray, len: Int) { synchronized(bytes) { bytes.write(buf, 0, len) }; Thread.sleep(1) }
        override fun framesPlayed(): Long = synchronized(bytes) { bytes.size() / 4L }
        override fun drain() {}
        override fun close() {}
    }

    @Test
    fun transitionsAndMusicInThePreview() {
        if (install == null) return
        val a = clipOf(make("tone.mp4", 2))
        val b = clipOf(make("quiet.mp4", 2, size = "160x240", sound = false))
        val music = File(dir, "m.m4a")
        ProcessBuilder(install.ffmpeg.path, "-v", "error", "-y", "-filter_complex", "sine=f=220:d=5", "-c:a", "aac", music.path).start().waitFor()
        var p = Timeline.add(VideoProject(aspect = Aspect.Wide), listOf(a, b))
        p = Timeline.setTransition(p, p.clips[1].id, Transition(TransitionKind.Circle, 600_000))
        assertEquals(3_400_000L, p.durationUs)
        p = Timeline.addMusic(p, listOf(MusicItem(0, music.path, 5 * US_PER_SECOND, volume = 0.5f)), 2_400_000)
        val capture = Capture()
        val frames = java.util.concurrent.CopyOnWriteArrayList<RgbaFrame>()
        val done = CountDownLatch(1)
        val player = TimelinePlayer(ClipDecoder(install), p, 0, 320, 180, onFrame = { frames += it }, onEnd = { done.countDown() },
            onError = { throw AssertionError(it) }, openAudio = { capture })
        player.start()
        assertTrue(done.await(30, TimeUnit.SECONDS), "played to the end")
        player.stop()
        // Exactly 3.4 s of sound.
        val pcm = capture.bytes.toByteArray()
        assertEquals(3_400_000L * 48_000 / US_PER_SECOND * 4, pcm.size.toLong())
        fun rms(fromS: Double, toS: Double): Double {
            var sum = 0.0; var n = 0
            for (i in (fromS * 48_000).toInt() until (toS * 48_000).toInt()) {
                val s = ((pcm[i * 4].toInt() and 0xFF) or (pcm[i * 4 + 1].toInt() shl 8)).toShort() / 32768.0
                sum += s * s; n++
            }
            return kotlin.math.sqrt(sum / n)
        }
        assertTrue(rms(0.2, 1.2) > 0.05, "the first clip's tone")
        assertTrue(rms(1.45, 1.55) in 0.005..rms(0.2, 1.2), "fading out in the transition")
        assertTrue(rms(2.0, 2.3) < 0.01, "the silent clip before the music")
        assertTrue(rms(2.6, 3.3) in 0.03..0.06, "the music at half volume: ${rms(2.6, 3.3)}")
        // The transition gives full-box pictures; the second clip alone is fitted (tall, so narrower).
        assertTrue(frames.any { it.width == 320 && it.height == 180 && it.timeUs in 1_400_000 until 2_000_000 }, "transition pictures")
        assertTrue(frames.any { it.width < 320 && it.timeUs >= 2_000_000 }, "second clip pictures")
    }
}

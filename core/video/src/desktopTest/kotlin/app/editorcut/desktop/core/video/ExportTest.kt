package app.editorcut.desktop.core.video

import app.editorcut.desktop.core.media.ffmpeg.FfmpegLocator
import app.editorcut.desktop.core.media.probe.MediaProbe
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import kotlin.math.sqrt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Exports real projects with the bundled FFmpeg and checks the result. Skipped when FFmpeg is not built. */
class ExportTest {
    private val install = FfmpegLocator.locate()
    private val dir = Files.createTempDirectory("ec-export-test").toFile()

    @AfterTest
    fun cleanup() { dir.deleteRecursively() }

    private fun ffmpeg(vararg args: String) {
        val p = ProcessBuilder(listOf(install!!.ffmpeg.path, "-hide_banner", "-v", "error", "-y") + args).redirectErrorStream(true).start()
        val out = p.inputStream.readAllBytes().decodeToString()
        check(p.waitFor() == 0) { "ffmpeg failed: $out" }
    }

    private fun clipOf(f: File, photo: Boolean = false): Clip = runBlocking {
        val info = MediaProbe(install!!).probe(f)
        val v = info.video.first()
        if (photo) return@runBlocking Clip(0, f.path, ClipKind.Photo, Timeline.MAX_PHOTO_US, 0, 2 * US_PER_SECOND, v.displayWidth, v.displayHeight, false)
        val d = secondsToUs(info.durationSeconds ?: 0.0)
        Clip(0, f.path, ClipKind.Video, d, 0, d, v.displayWidth, v.displayHeight, info.hasAudio, v.fps)
    }

    /** Raw pictures of [f] at [t] seconds, [w] x [h] RGB. */
    private fun frameAt(f: File, t: Double, w: Int, h: Int): ByteArray {
        val p = ProcessBuilder(install!!.ffmpeg.path, "-v", "error", "-ss", "%.3f".format(java.util.Locale.ROOT, t), "-i", f.path,
            "-frames:v", "1", "-vf", "scale=$w:$h", "-pix_fmt", "rgb24", "-f", "rawvideo", "pipe:1").start()
        val bytes = p.inputStream.readAllBytes()
        p.waitFor()
        return bytes
    }

    /** Loudness (0..1) of [f]'s sound between [a] and [b] seconds. */
    private fun rms(f: File, a: Double, b: Double): Double {
        val p = ProcessBuilder(install!!.ffmpeg.path, "-v", "error", "-ss", "$a", "-t", "${b - a}", "-i", f.path,
            "-vn", "-ac", "1", "-ar", "8000", "-f", "s16le", "pipe:1").start()
        val bytes = p.inputStream.readAllBytes()
        p.waitFor()
        var sum = 0.0
        var n = 0
        for (i in 0 until bytes.size / 2) {
            val s = ((bytes[2 * i].toInt() and 0xFF) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768.0
            sum += s * s; n++
        }
        return if (n == 0) 0.0 else sqrt(sum / n)
    }

    private fun project(): VideoProject {
        // A normal video with sound, under an awkward name.
        val a = File(dir, "it's a, [test];%d.mp4")
        ffmpeg("-filter_complex", "testsrc2=d=3:s=640x360:r=30[v];sine=f=440:d=3[a]", "-map", "[v]", "-map", "[a]", "-c:v", "mpeg4", "-q:v", "4", "-c:a", "aac", a.path)
        // A phone video stored sideways (turned 90° by its metadata): upright it is tall.
        val phoneRaw = File(dir, "phone-raw.mp4")
        ffmpeg("-filter_complex", "testsrc2=d=2:s=640x360:r=30", "-c:v", "mpeg4", "-q:v", "4", phoneRaw.path)
        val phone = File(dir, "phone.mp4")
        ffmpeg("-display_rotation", "90", "-i", phoneRaw.path, "-c", "copy", phone.path)
        // A photo with see-through corners (as after "remove background").
        val photo = File(dir, "cut out.png")
        ffmpeg("-filter_complex", "color=c=0x2050C0:s=400x300:d=1,format=rgba,geq=r='r(X,Y)':g='g(X,Y)':b='b(X,Y)':a='if(lt(X,50),0,255)'", "-frames:v", "1", photo.path)
        // A silent video, for the music test.
        val silent = File(dir, "silent.mp4")
        ffmpeg("-filter_complex", "color=c=0x101010:s=640x360:r=30:d=2", "-c:v", "mpeg4", silent.path)
        val music = File(dir, "music.m4a")
        ffmpeg("-filter_complex", "sine=f=220:d=20", "-c:a", "aac", music.path)

        var p = Timeline.add(VideoProject(aspect = Aspect.Wide), listOf(clipOf(a), clipOf(phone), clipOf(photo, photo = true), clipOf(silent)))
        // A fade into the phone video and a wipe into the photo.
        p = Timeline.setTransition(p, p.clips[1].id, Transition(TransitionKind.Fade, 500_000))
        p = Timeline.setTransition(p, p.clips[2].id, Transition(TransitionKind.Wipe, 400_000))
        // Big white text over the photo, fading.
        val (withText, textId) = Timeline.addText(p, p.startOf(2) + 600_000, "XXXXXXXX")
        p = Timeline.updateText(withText, textId) { it.copy(durationUs = 800_000, y = 0.5f, scale = 2f, shadow = false, fadeUs = 100_000) }
        // Music under the silent clip, fading in.
        val m = runBlocking { MediaProbe(install!!).probe(music) }
        p = Timeline.addMusic(p, listOf(MusicItem(0, music.path, secondsToUs(m.durationSeconds!!), outUs = 3 * US_PER_SECOND, fadeInUs = 300_000)), p.startOf(3))
        return p
    }

    @Test
    fun exportsEverything() {
        if (install == null) return
        val p = project()
        // 3 + 2 + 2 + 2 seconds, minus the 0.5 s and 0.4 s transitions.
        assertEquals(8_100_000L, p.durationUs)
        val settings = ExportSettings(resolution = ExportResolution.P720, fps = 30)
        val (w, h) = settings.frameSize(p)
        assertEquals(1280 to 720, w to h)
        val exporter = VideoExporter(install)
        val encoder = runBlocking { exporter.findEncoder(settings, w, h) }
        if (encoder == null) { println("No H.264 encoder on this computer: export test skipped"); return }
        val out = File(dir, "out.mp4")
        var last = 0f
        runBlocking { exporter.export(p, settings, encoder, out) { last = it } }
        assertEquals(1f, last)
        assertTrue(dir.listFiles()!!.none { it.name.contains(".part-") }, "no part file left")

        val info = runBlocking { MediaProbe(install).probe(out) }
        assertEquals("h264", info.video.first().codec)
        assertEquals("aac", info.audio.first().codec)
        assertEquals(1280 to 720, info.video.first().width to info.video.first().height)
        assertTrue(kotlin.math.abs(info.durationSeconds!! - 8.1) < 0.1, "length ${info.durationSeconds}")
        // Exactly 243 pictures (8.1 s at 30 a second).
        val count = ProcessBuilder(install.ffprobe.path, "-v", "error", "-count_frames", "-select_streams", "v:0",
            "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", out.path).start().let { it.inputStream.readAllBytes().decodeToString().trim().also { _ -> it.waitFor() } }
        assertEquals("243", count)

        // The phone video (from 2.5 s to 4.1 s alone) is upright: tall in the middle, black at the sides.
        val phoneFrame = frameAt(out, 3.5, 160, 90)
        fun px(f: ByteArray, x: Int, y: Int, w: Int = 160) = (y * w + x) * 3
        val side = px(phoneFrame, 10, 45)
        val middle = px(phoneFrame, 80, 45)
        assertTrue(phoneFrame[side].toInt() and 0xFF < 30 && phoneFrame[side + 1].toInt() and 0xFF < 30, "black at the side")
        assertTrue((phoneFrame[middle].toInt() and 0xFF) + (phoneFrame[middle + 1].toInt() and 0xFF) + (phoneFrame[middle + 2].toInt() and 0xFF) > 60, "picture in the middle")

        // Text: white letters over the blue photo only while it shows (photo alone 4.5 s .. 6.1 s; text 4.7 .. 5.5 s).
        fun whites(f: ByteArray) = (0 until f.size / 3).count { i -> (0..2).all { c -> f[i * 3 + c].toInt() and 0xFF > 220 } }
        assertTrue(whites(frameAt(out, 5.1, 160, 90)) > 50, "text shows")
        assertEquals(0, whites(frameAt(out, 4.6, 160, 90)), "no text before")
        // The photo's see-through edge is black.
        val photoFrame = frameAt(out, 4.6, 160, 90)
        val edge = px(photoFrame, 23, 45) // the photo spans x = 20..140; its left 12% is see-through
        assertTrue((0..2).all { photoFrame[edge + it].toInt() and 0xFF < 40 }, "see-through became black")

        // Sound: the first clip's tone, then music under the silent clip (6.1 s .. 8.1 s).
        assertTrue(rms(out, 0.5, 1.5) > 0.05, "clip sound")
        assertTrue(rms(out, 6.6, 7.6) > 0.05, "music under the silent clip")
        assertTrue(rms(out, 4.3, 5.3) < 0.01, "a photo is silent")
    }

    /** Runs only with -Popenh264.test.lib=<path to Cisco's library> (it is never downloaded by tests). */
    @Test
    fun exportsWithOpenH264() {
        if (install == null) return
        val path = System.getProperty("editorcut.test.openh264") ?: return
        val release = app.editorcut.desktop.core.media.openh264.OpenH264Release.forPlatform(app.editorcut.desktop.core.media.Platform.detect())!!
        val lib = OpenH264Library(File(path), release)
        val p = project()
        val settings = ExportSettings(resolution = ExportResolution.P720, fps = 25)
        val exporter = VideoExporter(install, openH264 = { lib })
        val out = File(dir, "cisco.mp4")
        runBlocking { exporter.export(p, settings, VideoEncoders.openH264, out) {} }
        val info = runBlocking { MediaProbe(install).probe(out) }
        assertEquals("h264", info.video.first().codec)
        assertEquals("aac", info.audio.first().codec)
        assertEquals(1280 to 720, info.video.first().width to info.video.first().height)
        assertTrue(kotlin.math.abs(info.durationSeconds!! - 8.1) < 0.1, "length ${info.durationSeconds}")
        val count = ProcessBuilder(install.ffprobe.path, "-v", "error", "-count_frames", "-select_streams", "v:0",
            "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", out.path).start().let { it.inputStream.readAllBytes().decodeToString().trim().also { _ -> it.waitFor() } }
        assertEquals("${ExportGraph.frames(8_100_000, 25)}", count) // every picture came out (203)
        assertTrue(whitesAt(out, 5.1) > 50, "text shows")
        assertTrue(rms(out, 6.6, 7.6) > 0.03, "music")
        // OpenH264 is one of the encoders the exporter can find (after the computer's own ones).
        assertTrue(runBlocking { exporter.findEncoder(settings, 1280, 720) } != null)
    }

    private fun whitesAt(f: File, t: Double): Int {
        val frame = frameAt(f, t, 160, 90)
        return (0 until frame.size / 3).count { i -> (0..2).all { c -> frame[i * 3 + c].toInt() and 0xFF > 220 } }
    }

    @Test
    fun stoppingLeavesNothing() {
        if (install == null) return
        // Long enough (about a minute at 4K) that it can only end quickly if FFmpeg is really stopped.
        val base = project()
        val p = base.copy(clips = base.clips.map { c -> if (c.kind == ClipKind.Photo) c.copy(outUs = 60_000_000) else c })
        val settings = ExportSettings(format = ExportFormat.WebM, resolution = ExportResolution.P2160)
        val (w, h) = settings.frameSize(p)
        val exporter = VideoExporter(install)
        val encoder = assertNotNull(runBlocking { exporter.findEncoder(settings, w, h) }, "VP9 is always there")
        val out = File(dir, "stopped.webm")
        runBlocking {
            val job = async { exporter.export(p, settings, encoder, out) {} }
            delay(1500)
            val started = System.nanoTime()
            job.cancel()
            assertFailsWith<CancellationException> { job.await() }
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue(ms < 3000, "stopped after $ms ms")
        }
        Thread.sleep(300)
        assertTrue(!out.exists(), "no output")
        assertTrue(dir.listFiles()!!.none { it.name.contains(".part-") }, "no part file left")
    }

    @Test
    fun missingFilesAreNamed() {
        if (install == null) return
        val p = Timeline.add(VideoProject(), listOf(Clip(0, File(dir, "gone.mp4").path, ClipKind.Video, 5_000_000, 0, 5_000_000, 640, 360, true)))
        val e = assertFailsWith<ExportException> {
            runBlocking { VideoExporter(install).export(p, ExportSettings(), VideoEncoders.vp9, File(dir, "x.mp4")) {} }
        }
        assertTrue(e.message!!.contains("gone.mp4"))
    }

    @Test
    fun refusesUnsafeFilesAndTargets() {
        if (install == null) return
        val clip = File(dir, "src.mp4")
        ffmpeg("-filter_complex", "testsrc2=d=1:s=320x240:r=25", "-c:v", "mpeg4", clip.path)
        val p = Timeline.add(VideoProject(), listOf(clipOf(clip)))
        // Saving over a file the video uses.
        val same = assertFailsWith<ExportException> {
            runBlocking { VideoExporter(install).export(p, ExportSettings(format = ExportFormat.WebM), VideoEncoders.vp9, File(dir, "./src.mp4")) {} }
        }
        assertTrue(same.message!!.contains("different name"), same.message)
        // A playlist dressed up as a video, pointing at another file.
        val playlist = File(dir, "list.m3u8").apply {
            writeText("#EXTM3U\n#EXT-X-TARGETDURATION:1\n#EXTINF:1,\nsrc.mp4\n#EXT-X-ENDLIST\n")
        }
        val fake = p.copy(clips = p.clips.map { it.copy(path = playlist.path) })
        val e = assertFailsWith<ExportException> {
            runBlocking { VideoExporter(install).export(fake, ExportSettings(format = ExportFormat.WebM), VideoEncoders.vp9, File(dir, "out.webm")) {} }
        }
        assertTrue(e.message!!.contains("This file cannot be used: list.m3u8"), e.message)
        assertTrue(!File(dir, "out.webm").exists())
    }

    @Test
    fun errorTextsHideFolders() {
        for (line in listOf(
            "Error opening output file:C:\\Users\\Sam\\My Videos\\a.mp4.",
            "/home/sam/My Videos/a.mp4: Invalid data found",
            "[in @ 0x1] '\\\\server\\share\\x.mp4': No such file",
            "Could not open 'C:\\Users\\Sam\\a b.mp4'"
        )) {
            val m = VideoExporter.explain(line)
            assertTrue("Sam" !in m && "sam" !in m && "server" !in m, m)
        }
    }

    @Test
    fun panoramasGetAShapeEncodersAccept() {
        val wide = Clip(1, "C:/p.jpg", ClipKind.Photo, Timeline.MAX_PHOTO_US, 0, 2_000_000, 16000, 500, false)
        val p = Timeline.add(VideoProject(), listOf(wide))
        val (w, h) = ExportSettings(resolution = ExportResolution.P1080).frameSize(p)
        assertTrue(w <= 4 * h + 2 && w <= 8192, "$w x $h")
    }

    @Test
    fun graphEscapesNamesAndKeepsFramesExact() {
        val c = Clip(1, "C:/v/a'b,[c];d:e.mp4", ClipKind.Video, 10_000_000, 1_000_000, 3_333_333, 1920, 1080, true)
        var p = Timeline.add(VideoProject(), listOf(c, c, c))
        p = Timeline.setTransition(p, p.clips[2].id, Transition(TransitionKind.Slide, 700_000))
        val g = ExportGraph.build(p, 1280, 720, 24, emptyMap(), emptyList())
        // Option level: \ ' : get a backslash; graph level: \ ' [ ] , ; get one more.
        assertTrue(g.contains("""a\\\'b\,\[c\]\;d\\:e.mp4"""), g)
        // 3 × 2.333333 s − 0.7 s = 6.3 s = 151.2 frames → 151.
        assertTrue(g.contains("trim=end_frame=151,"), g)
        assertTrue(g.contains("xfade=transition=slideleft:duration=0.708333"), g) // 17 frames
        assertFailsWith<IllegalArgumentException> { Graph.escape("bad\nname.mp4") }
    }
}

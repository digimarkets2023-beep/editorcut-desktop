package app.editorcut.desktop.core.media

import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.media.probe.MediaProbeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MediaProbeParseTest {

    private val phoneVideo = """
    {
      "streams": [
        { "index": 0, "codec_name": "hevc", "codec_type": "video", "width": 1920, "height": 1080,
          "r_frame_rate": "30/1", "avg_frame_rate": "30000/1001", "duration": "12.345",
          "side_data_list": [ { "side_data_type": "Display Matrix", "rotation": -90 } ] },
        { "index": 1, "codec_name": "aac", "codec_type": "audio", "sample_rate": "48000",
          "channels": 2, "duration": "12.300" },
        { "index": 2, "codec_type": "data", "codec_name": "none" }
      ],
      "format": { "format_name": "mov,mp4,m4a,3gp,3g2,mj2", "duration": "12.345000", "size": "9876543" },
      "extra": { "ignored": true }
    }
    """.trimIndent()

    @Test
    fun readsPhoneVideo() {
        val info = MediaProbe.parse(phoneVideo)
        assertEquals(12.345, info.durationSeconds)
        assertEquals(9_876_543L, info.sizeBytes)
        val v = info.video.single()
        assertEquals("hevc", v.codec)
        assertEquals(29.97, v.fps!!, 0.01)
        assertEquals(90, v.rotationDegrees)
        assertEquals(1080, v.displayWidth)
        assertEquals(1920, v.displayHeight)
        val a = info.audio.single()
        assertEquals(48_000, a.sampleRate)
        assertEquals(2, a.channels)
    }

    @Test
    fun oldRotateTagAndStills() {
        val info = MediaProbe.parse(
            """{"streams":[{"index":0,"codec_type":"video","codec_name":"mjpeg","width":10,"height":20,
               "avg_frame_rate":"0/0","r_frame_rate":"0/0","tags":{"rotate":"270"}}],"format":{}}"""
        )
        val v = info.video.single()
        assertNull(v.fps)
        assertEquals(270, v.rotationDegrees)
        assertNull(info.durationSeconds)
        assertTrue(info.audio.isEmpty())
    }

    @Test
    fun rejectsGarbage() {
        assertFailsWith<MediaProbeException> { MediaProbe.parse("not json") }
    }

    @Test
    fun parsesRates() {
        assertEquals(25.0, MediaProbe.parseRate("25/1"))
        assertEquals(24.0, MediaProbe.parseRate("24"))
        assertNull(MediaProbe.parseRate("0/0"))
        assertNull(MediaProbe.parseRate("x/y"))
        assertNull(MediaProbe.parseRate(null))
    }

    @Test
    fun platformDetection() {
        assertEquals(Platform.WindowsX64, Platform.detect("Windows 11", "amd64"))
        assertEquals(Platform.LinuxX64, Platform.detect("Linux", "amd64"))
        assertEquals(Platform.MacosArm64, Platform.detect("Mac OS X", "aarch64"))
        assertNull(Platform.detect("Mac OS X", "x86_64"))
        assertNull(Platform.detect("Linux", "aarch64"))
    }
}

package app.editorcut.desktop.core.media

import app.editorcut.desktop.core.media.openh264.OpenH264Encoder
import app.editorcut.desktop.core.media.openh264.OpenH264Release
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Runs only with -Popenh264.test.lib=<path to Cisco's library> (it is never downloaded by tests). */
class OpenH264EncoderTest {
    @Test
    fun everyPictureComesOutAsH264() {
        val path = System.getProperty("editorcut.test.openh264") ?: return
        val enc = OpenH264Encoder.open(File(path), OpenH264Release.forPlatform(Platform.detect())!!, 320, 240, 30, 1_000_000, 30)
        val out = ByteArrayOutputStream()
        enc.use {
            repeat(60) { k ->
                val yuv = ByteArray(320 * 240 * 3 / 2) { i -> ((i + k * 7) % 251).toByte() }
                assertTrue(enc.encode(yuv, k * 33L, out), "picture $k")
            }
        }
        assertEquals(60, enc.frames)
        val bytes = out.toByteArray()
        // Annex B: starts with a start code and a sequence parameter set (NAL type 7).
        assertEquals(listOf<Byte>(0, 0, 0, 1), bytes.take(4))
        assertEquals(7, bytes[4].toInt() and 0x1F)
    }
}

package app.editorcut.desktop.core.media.openh264

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.io.Closeable
import java.io.File
import java.io.OutputStream

/**
 * Cisco's OpenH264 encoder, called through its C interface (codec_api.h): pictures in (YUV 4:2:0),
 * H.264 out (Annex B, with start codes). Only used with a library that passed [OpenH264Native]'s check.
 * Not thread-safe: one thread at a time.
 */
class OpenH264Encoder private constructor(
    private val encoder: Pointer,
    private val destroy: Function,
    val width: Int,
    val height: Int
) : Closeable {
    private val vtable: Pointer = encoder.getPointer(0)
    private fun method(slot: Int): Function = Function.getFunction(vtable.getPointer(slot.toLong() * Native.POINTER_SIZE))

    private val ySize = width * height
    private val cSize = (width / 2) * (height / 2)
    // Room after the planes: its fast code may read a little past the last row.
    private val picture = Memory((ySize + 2 * cSize + 4L * width + 4096)).apply { clear() }
    private val source = Memory(SOURCE_SIZE).apply { clear() }
    private val output = Memory(FRAME_INFO_SIZE).apply { clear() }
    private var closed = false

    /** Pictures that came out (skipped ones are not counted). */
    var frames = 0L
        private set

    init {
        // SSourcePicture: colour format, 4 strides, 4 plane pointers, width, height, time stamp.
        source.setInt(0, VIDEO_FORMAT_I420)
        source.setInt(4, width); source.setInt(8, width / 2); source.setInt(12, width / 2)
        source.setPointer(PDATA_OFFSET, picture)
        source.setPointer(PDATA_OFFSET + 8, picture.share(ySize.toLong()))
        source.setPointer(PDATA_OFFSET + 16, picture.share((ySize + cSize).toLong()))
        source.setInt(PDATA_OFFSET + 32, width)
        source.setInt(PDATA_OFFSET + 36, height)
    }

    /**
     * Encodes one picture: [yuv] holds the Y plane then U then V (FFmpeg's "yuv420p"). Writes the
     * result to [out]. Returns false if the encoder dropped it (it should not: skipping is off).
     */
    fun encode(yuv: ByteArray, timestampMs: Long, out: OutputStream): Boolean {
        check(!closed)
        require(yuv.size >= ySize + 2 * cSize)
        picture.write(0, yuv, 0, ySize + 2 * cSize)
        source.setLong(PDATA_OFFSET + 40, timestampMs)
        output.clear()
        val rc = method(ENCODE_FRAME).invokeInt(arrayOf(encoder, source, output))
        if (rc != 0) throw OpenH264Exception("OpenH264 could not encode a picture (code $rc).")
        val type = output.getInt(FRAME_TYPE_OFFSET)
        if (type == FRAME_TYPE_SKIP || type == FRAME_TYPE_INVALID) return false
        val layers = output.getInt(0).coerceIn(0, MAX_LAYERS)
        for (i in 0 until layers) {
            val base = LAYERS_OFFSET + i * LAYER_SIZE
            val nals = output.getInt(base + 16).coerceIn(0, 4096)
            val lengths = output.getPointer(base + 24) ?: continue
            val buf = output.getPointer(base + 32) ?: continue
            var total = 0L
            for (k in 0 until nals) total += lengths.getInt(k * 4L).coerceAtLeast(0)
            if (total <= 0 || total > Int.MAX_VALUE) continue
            out.write(buf.getByteArray(0, total.toInt()))
        }
        frames++
        return true
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { method(UNINITIALIZE).invokeInt(arrayOf(encoder)) }
        runCatching { destroy.invokeVoid(arrayOf(encoder)) }
    }

    companion object {
        // codec_api.h ISVCEncoderVtbl order.
        private const val INITIALIZE = 0
        private const val UNINITIALIZE = 3
        private const val ENCODE_FRAME = 4
        private const val SET_OPTION = 7
        // codec_app_def.h values.
        private const val VIDEO_FORMAT_I420 = 23
        private const val CAMERA_VIDEO_REAL_TIME = 0 // the only camera usage its simple Initialize accepts
        private const val RC_BITRATE_MODE = 1
        private const val ENCODER_OPTION_IDR_INTERVAL = 1
        private const val ENCODER_OPTION_RC_FRAME_SKIP = 9
        private const val FRAME_TYPE_INVALID = 0
        private const val FRAME_TYPE_SKIP = 4
        private const val MAX_LAYERS = 128

        // Struct layouts for 64-bit computers (8-byte pointers, natural alignment).
        private const val PDATA_OFFSET = 24L          // after int + int[4], aligned to 8
        private const val SOURCE_SIZE = 72L
        private const val LAYERS_OFFSET = 8L          // SFrameBSInfo: int iLayerNum, then the layers (aligned to 8)
        // SLayerBSInfo in 2.x: 3 ids, frame type, layer type, sub-sequence id, NAL count, NAL lengths
        // pointer, bitstream pointer, then float rPsnr[3] (checked against the real library: 56 bytes).
        private const val LAYER_SIZE = 56L
        private const val FRAME_TYPE_OFFSET = LAYERS_OFFSET + MAX_LAYERS * LAYER_SIZE
        // eFrameType, iFrameSizeInBytes, uiTimeStamp, and room to spare.
        private const val FRAME_INFO_SIZE = FRAME_TYPE_OFFSET + 16 + 256

        /** Opens an encoder for [width] x [height] pictures from a checked copy of the library. */
        fun open(library: File, release: OpenH264Release, width: Int, height: Int, fps: Int, bitrate: Long, keyFrameEvery: Int): OpenH264Encoder {
            require(Native.POINTER_SIZE == 8) { "OpenH264 is only used on 64-bit computers." }
            require(width in 16..4096 && height in 16..4096 && width % 2 == 0 && height % 2 == 0) { "Unsupported size" }
            val lib = NativeLibrary.getInstance(OpenH264Native.checkedCopy(library, release))
            val pp = PointerByReference()
            val rc = lib.getFunction("WelsCreateSVCEncoder").invokeInt(arrayOf(pp))
            val enc = pp.value
            if (rc != 0 || enc == null) throw OpenH264Exception("OpenH264 did not start (code $rc).")
            val e = OpenH264Encoder(enc, lib.getFunction("WelsDestroySVCEncoder"), width, height)
            try {
                // SEncParamBase: usage, width, height, bit rate, rate control, frame rate.
                Memory(24).use { p ->
                    p.setInt(0, CAMERA_VIDEO_REAL_TIME)
                    p.setInt(4, width); p.setInt(8, height)
                    p.setInt(12, bitrate.coerceIn(100_000, Int.MAX_VALUE.toLong()).toInt())
                    p.setInt(16, RC_BITRATE_MODE)
                    p.setFloat(20, fps.toFloat())
                    val init = e.method(INITIALIZE).invokeInt(arrayOf(enc, p))
                    if (init != 0) throw OpenH264Exception("OpenH264 could not start at $width x $height (code $init).")
                }
                // Every picture must come out, so sound and pictures stay together.
                Memory(4).use { b -> b.setInt(0, 0); e.method(SET_OPTION).invokeInt(arrayOf(enc, ENCODER_OPTION_RC_FRAME_SKIP, b)) }
                Memory(4).use { k -> k.setInt(0, keyFrameEvery); e.method(SET_OPTION).invokeInt(arrayOf(enc, ENCODER_OPTION_IDR_INTERVAL, k)) }
            } catch (t: Throwable) {
                e.close()
                throw t
            }
            return e
        }
    }
}

private typealias Native = com.sun.jna.Native

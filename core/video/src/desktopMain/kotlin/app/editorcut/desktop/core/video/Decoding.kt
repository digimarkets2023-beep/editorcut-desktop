package app.editorcut.desktop.core.video

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.roundToInt

/** One decoded picture: RGBA bytes, not premultiplied, [width] x [height]. */
class RgbaFrame(val width: Int, val height: Int, val bytes: ByteArray, val timeUs: Long = 0)

/**
 * A running FFmpeg whose output is read as a stream. Arguments are a list (never a shell), input is
 * closed, error text is drained and capped, and [close] kills the program and anything it started.
 */
class FfmpegPipe(command: List<String>) : Closeable {
    private val process: Process = ProcessBuilder(command)
        .redirectInput(ProcessBuilder.Redirect.from(File(if (isWindows) "NUL" else "/dev/null")))
        .start()
    private val output: InputStream = process.inputStream
    private val errors = StringBuilder()
    @Volatile private var closed = false

    init {
        live.add(this)
        Thread({
            runCatching {
                process.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { synchronized(errors) { if (errors.length < 4000) errors.appendLine(it) } }
                }
            }
        }, "ffmpeg-stderr").apply { isDaemon = true }.start()
    }

    val errorText: String get() = synchronized(errors) { errors.toString().trim() }

    /** Fills [buf] completely; false at the end of the output (or after [close]). */
    fun readFully(buf: ByteArray, len: Int = buf.size): Boolean {
        var off = 0
        while (off < len) {
            val n = try { output.read(buf, off, len - off) } catch (e: java.io.IOException) { if (closed) -1 else throw e }
            if (n < 0) return false
            off += n
        }
        return true
    }

    /** Reads until [len] bytes or the end; returns how many were read (0 at the end). */
    fun readUpTo(buf: ByteArray, off: Int, len: Int): Int {
        var got = 0
        while (got < len) {
            val n = read(buf, off + got, len - got)
            if (n < 0) break
            got += n
        }
        return got
    }

    /** Reads up to [len] bytes; -1 at the end. */
    fun read(buf: ByteArray, off: Int, len: Int): Int =
        try { output.read(buf, off, len) } catch (e: java.io.IOException) { if (closed) -1 else throw e }

    /** Waits for FFmpeg to finish; its exit code (0 = all went well). */
    fun waitFor(): Int = process.waitFor()

    override fun close() {
        if (closed) return
        closed = true
        process.descendants().forEach { it.destroyForcibly() }
        process.destroyForcibly()
        runCatching { output.close() }
        live.remove(this)
    }

    companion object {
        private val isWindows = System.getProperty("os.name").lowercase().startsWith("windows")

        // FFmpeg is a separate program: it would keep running after the app quits unless stopped.
        private val live: MutableSet<FfmpegPipe> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        init {
            Runtime.getRuntime().addShutdownHook(Thread({ live.toList().forEach { runCatching { it.close() } } }, "ffmpeg-stop"))
        }

        /**
         * Runs [command] and gives its output to [block] (on an IO thread). Cancelling the caller
         * kills FFmpeg at once, which also ends a read that is waiting for output.
         */
        suspend fun <T> running(command: List<String>, block: suspend CoroutineScope.(FfmpegPipe) -> T): T = coroutineScope {
            val pipe = FfmpegPipe(command)
            val killer = launch(Dispatchers.Default, start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { pipe.close() }
            }
            try {
                withContext(Dispatchers.IO) { block(pipe) }
            } finally {
                killer.cancel()
                pipe.close()
            }
        }
    }
}

/** Builds the FFmpeg commands used to decode clips for the preview. */
class ClipDecoder(private val ffmpeg: FfmpegInstall) {

    private fun base() = mutableListOf(ffmpeg.ffmpeg.path, "-hide_banner", "-nostdin", "-v", "error")

    // "file:" makes sure a name like "-x.mp4" is read as a file, never as an option.
    private fun input(c: Clip) = "file:" + File(c.path).absolutePath

    // A photo named like "img%03d.png" would otherwise be read as a numbered series of pictures.
    private fun MutableList<String>.photoInput(c: Clip) {
        if (c.kind == ClipKind.Photo && '%' in File(c.path).name) addAll(listOf("-f", "image2", "-pattern_type", "none"))
    }

    /** Pictures of [c] from [offsetUs] into the clip to its end, [fps] per second, [w] x [h]. */
    fun videoCommand(c: Clip, offsetUs: Long, w: Int, h: Int, fps: Double): List<String> = base().apply {
        val start = c.inUs + offsetUs.coerceIn(0, c.durationUs)
        addAll(listOf("-ss", seconds(start), "-t", seconds(c.outUs - start), "-i", input(c)))
        addAll(listOf("-map", "0:v:0", "-an", "-sn", "-dn"))
        addAll(listOf("-vf", "fps=${num(fps)},scale=$w:$h:flags=bilinear", "-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"))
    }

    /** One picture: of a photo, or of a video [offsetUs] into the clip. */
    fun frameCommand(c: Clip, offsetUs: Long, w: Int, h: Int): List<String> = base().apply {
        if (c.kind == ClipKind.Video) {
            // A little before the very end, so there is always a frame to show.
            val t = (c.inUs + offsetUs).coerceIn(0, max(0L, c.outUs - 40_000L))
            addAll(listOf("-ss", seconds(t)))
        }
        photoInput(c)
        addAll(listOf("-i", input(c), "-map", "0:v:0", "-frames:v", "1", "-an", "-sn", "-dn"))
        addAll(listOf("-vf", "scale=$w:$h:flags=bicubic", "-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"))
    }


    /**
     * The transition into clip [b] from clip [a] as pictures [boxW] x [boxH] (both clips fitted
     * inside, black around), [fps] per second, from its very start. Same effect as the export.
     */
    fun blendCommand(a: Clip, b: Clip, durationUs: Long, kind: TransitionKind, boxW: Int, boxH: Int, fps: Double): List<String> = base().apply {
        val d = seconds(durationUs)
        fun input(c: Clip, startUs: Long) {
            if (c.kind == ClipKind.Photo) {
                addAll(listOf("-loop", "1", "-framerate", num(fps), "-t", d))
                photoInput(c)
            } else addAll(listOf("-ss", seconds(startUs), "-t", d))
            addAll(listOf("-i", input(c)))
        }
        input(a, max(a.inUs, a.outUs - durationUs))
        input(b, b.inUs)
        val chain = Graph.fitChain(boxW, boxH, fps)
        addAll(listOf("-filter_complex",
            "[0:v:0]$chain,${Graph.exactLength(durationUs)}[a];[1:v:0]$chain,${Graph.exactLength(durationUs)}[b];" +
                "[a][b]xfade=transition=${kind.xfade}:duration=$d:offset=0,format=rgba"))
        addAll(listOf("-an", "-sn", "-dn", "-f", "rawvideo", "pipe:1"))
    }

    /** Sound of music piece [m] from [offsetUs] into it, like [audioCommand]. */
    fun musicCommand(m: MusicItem, offsetUs: Long): List<String> = base().apply {
        val start = m.inUs + offsetUs.coerceIn(0, m.durationUs)
        addAll(listOf("-ss", seconds(start), "-t", seconds(m.outUs - start), "-i", "file:" + File(m.path).absolutePath))
        addAll(listOf("-map", "0:a:0", "-vn", "-sn", "-dn", "-ac", "2", "-ar", "$SAMPLE_RATE", "-f", "s16le", "pipe:1"))
    }

    /** Sound of [c] from [offsetUs] into the clip: 48 kHz stereo 16-bit little-endian. */
    fun audioCommand(c: Clip, offsetUs: Long): List<String> = base().apply {
        val start = c.inUs + offsetUs.coerceIn(0, c.durationUs)
        addAll(listOf("-ss", seconds(start), "-t", seconds(c.outUs - start), "-i", input(c)))
        addAll(listOf("-map", "0:a:0", "-vn", "-sn", "-dn", "-ac", "2", "-ar", "$SAMPLE_RATE", "-f", "s16le", "pipe:1"))
    }

    /** One picture of [c], fitted into [boxW] x [boxH]; null if it cannot be decoded. */
    suspend fun frame(c: Clip, offsetUs: Long, boxW: Int, boxH: Int): RgbaFrame? {
        val (w, h) = fit(c.width, c.height, boxW, boxH)
        return withPipe(frameCommand(c, offsetUs, w, h)) { pipe ->
            val buf = ByteArray(w * h * 4)
            if (pipe.readFully(buf)) RgbaFrame(w, h, buf, offsetUs) else null
        }
    }

    /** The picture [atUs] into the transition into [b] from [a] (paused preview). */
    suspend fun blendFrame(a: Clip, b: Clip, durationUs: Long, kind: TransitionKind, boxW: Int, boxH: Int, atUs: Long, fps: Double = 30.0): RgbaFrame? =
        withPipe(blendCommand(a, b, durationUs, kind, boxW, boxH, fps)) { pipe ->
            val wantIndex = (atUs.coerceIn(0, durationUs) * fps / US_PER_SECOND).toLong()
            var last: ByteArray? = null
            var k = 0L
            while (k <= wantIndex) {
                val buf = ByteArray(boxW * boxH * 4)
                if (!pipe.readFully(buf)) break
                last = buf
                k++
            }
            last?.let { RgbaFrame(boxW, boxH, it, atUs) }
        }

    /**
     * Up to [count] pictures [h] pixels high spread over [c] (a photo gives one). Each is found by a
     * quick jump to its place, so long videos are not decoded from start to end.
     */
    suspend fun strip(c: Clip, count: Int, h: Int): List<RgbaFrame> {
        val (w, hh) = fit(c.width, c.height, h * 4, h)
        if (c.kind == ClipKind.Photo) return listOfNotNull(frame(c, 0, w, hh))
        return (0 until count).mapNotNull { k -> frame(c, c.durationUs * (2 * k + 1) / (2 * count), w, hh) }
    }

    // Cancelling (the user moved on) kills FFmpeg at once, which also ends a blocked read.
    private suspend fun <T> withPipe(command: List<String>, read: (FfmpegPipe) -> T): T =
        FfmpegPipe.running(command) { read(it) }

    companion object {
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 2
        const val BYTES_PER_FRAME = 4

        fun seconds(us: Long): String = String.format(Locale.ROOT, "%.6f", us / US_PER_SECOND.toDouble())
        fun num(v: Double): String = String.format(Locale.ROOT, "%.6f", v)

        /** Largest even size with the shape [w] x [h] that fits in [boxW] x [boxH]. */
        fun fit(w: Int, h: Int, boxW: Int, boxH: Int): Pair<Int, Int> {
            if (w <= 0 || h <= 0) return even(boxW) to even(boxH)
            val s = minOf(boxW.toDouble() / w, boxH.toDouble() / h)
            return even((w * s).roundToInt()) to even((h * s).roundToInt())
        }

        private fun even(v: Int) = max(2, v / 2 * 2)
    }
}

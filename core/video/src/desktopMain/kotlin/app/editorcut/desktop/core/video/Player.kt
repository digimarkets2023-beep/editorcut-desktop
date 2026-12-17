package app.editorcut.desktop.core.video

import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.SourceDataLine
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Where the sound goes. [framesPlayed] is the clock the pictures follow. */
interface AudioOutput {
    fun write(buf: ByteArray, len: Int)
    fun framesPlayed(): Long
    fun drain()
    fun close()
}

/** The computer's speakers via Java Sound; null when there is no sound device. */
class JavaSoundOutput private constructor(private val line: SourceDataLine) : AudioOutput {
    override fun write(buf: ByteArray, len: Int) { line.write(buf, 0, len) }
    override fun framesPlayed(): Long = line.longFramePosition
    override fun drain() = line.drain()
    override fun close() { runCatching { line.stop(); line.flush(); line.close() } }

    companion object {
        fun open(): JavaSoundOutput? = runCatching {
            val format = AudioFormat(ClipDecoder.SAMPLE_RATE.toFloat(), 16, ClipDecoder.CHANNELS, true, false)
            val line = AudioSystem.getSourceDataLine(format)
            // About a quarter of a second of buffer: quick to start and stop, enough to avoid gaps.
            line.open(format, ClipDecoder.SAMPLE_RATE / 4 * ClipDecoder.BYTES_PER_FRAME)
            line.start()
            JavaSoundOutput(line)
        }.getOrNull()
    }
}

/**
 * Plays the timeline from a point: pictures and sound come from FFmpeg, the sound card's position is
 * the clock and pictures wait for it (late ones are skipped), so they stay together. Without a sound
 * device the computer's clock is used. One player plays once; make a new one to play again.
 */
class TimelinePlayer(
    private val decoder: ClipDecoder,
    private val project: VideoProject,
    private val fromUs: Long,
    /** The preview box; pictures are fitted inside it. */
    private val boxW: Int,
    private val boxH: Int,
    private val onFrame: (RgbaFrame) -> Unit,
    private val onEnd: () -> Unit,
    private val onError: (String) -> Unit = {},
    private val openAudio: () -> AudioOutput? = { JavaSoundOutput.open() },
    private val maxFps: Double = 30.0
) {
    private val stopped = AtomicBoolean(false)
    private val lock = Any()
    // Set in start() (off the screen thread: opening the sound card can take a moment).
    @Volatile private var audio: AudioOutput? = null
    @Volatile private var startNanos = 0L
    @Volatile private var started = false
    /** The sound has all been played: the clock is at the end. */
    @Volatile private var audioDone = false
    private val pipes = java.util.Collections.synchronizedSet(HashSet<FfmpegPipe>())
    private val endUs = project.durationUs
    @Volatile private var videoThread: Thread? = null
    @Volatile private var audioThread: Thread? = null

    /** Current timeline time ([fromUs] until playback has really started). */
    fun clockUs(): Long {
        if (!started) return fromUs
        if (audioDone) return endUs
        val a = audio
        val played = if (a != null) a.framesPlayed() * US_PER_SECOND / ClipDecoder.SAMPLE_RATE
        else (System.nanoTime() - startNanos) / 1000
        return min(endUs, fromUs + played)
    }

    /** Opens the sound card and starts playing. Call off the screen thread. */
    fun start() {
        synchronized(lock) {
            if (stopped.get() || started) return
            if (fromUs >= endUs) { started = true; onEnd(); return }
            val out = if (project.clips.any { it.audible }) openAudio() else null
            if (stopped.get()) { out?.close(); return }
            audio = out
            startNanos = System.nanoTime()
            started = true
            out?.let { o -> audioThread = Thread({ runSafely { playAudio(o) } }, "preview-audio").apply { isDaemon = true; start() } }
            videoThread = Thread({ runSafely { playVideo() } }, "preview-video").apply { isDaemon = true; start() }
        }
    }

    /** Stops at once without waiting (safe on the screen thread): FFmpeg is killed, the sound closed. */
    fun signalStop() {
        if (!stopped.compareAndSet(false, true)) return
        synchronized(pipes) { pipes.toList() }.forEach { it.close() }
        synchronized(lock) { audio?.close() }
    }

    /** Stops and waits (briefly) for the playing threads to end. Not on the screen thread. */
    fun stop() {
        signalStop()
        listOf(videoThread, audioThread).forEach { t -> if (t != null && t !== Thread.currentThread()) t.join(2000) }
    }

    private fun runSafely(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            if (!stopped.get()) onError("Playback stopped: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** The parts to play: clip index, where to start inside it, where it lands on the timeline. */
    private fun segments(): List<Triple<Int, Long, Long>> {
        val (first, offset) = project.at(fromUs) ?: return emptyList()
        return (first until project.clips.size).map { i ->
            Triple(i, if (i == first) offset else 0L, if (i == first) fromUs else project.startOf(i))
        }
    }

    private fun open(command: List<String>): FfmpegPipe {
        val p = FfmpegPipe(command)
        pipes.add(p)
        if (stopped.get()) p.close()
        return p
    }

    private fun closePipe(p: FfmpegPipe?) { if (p != null) { p.close(); pipes.remove(p) } }

    // ---------------------------------------------------------------- sound

    private fun playAudio(out: AudioOutput) {
        val buf = ByteArray(8192)
        val segs = segments()
        // The next clip's FFmpeg is started early so there is no gap at the cut.
        var next: FfmpegPipe? = segs.firstOrNull()?.let { (i, off, _) -> project.clips[i].takeIf { it.audible }?.let { open(decoder.audioCommand(it, off)) } }
        try {
            for ((k, seg) in segs.withIndex()) {
                if (stopped.get()) return
                val (i, off, _) = seg
                val c = project.clips[i]
                val pipe = next
                next = segs.getOrNull(k + 1)?.let { (j, o, _) -> project.clips[j].takeIf { it.audible }?.let { open(decoder.audioCommand(it, o)) } }
                var remaining = ((c.durationUs - off) * ClipDecoder.SAMPLE_RATE / US_PER_SECOND) * ClipDecoder.BYTES_PER_FRAME
                val gain = c.volume
                var ended = pipe == null
                try {
                    while (remaining > 0 && !stopped.get()) {
                        val want = min(buf.size.toLong(), remaining).toInt()
                        var filled = 0
                        if (!ended) {
                            // Read whole sound frames (4 bytes): a part-frame left over would shift every later
                            // sample and turn the sound into loud noise.
                            while (filled < want) {
                                val n = pipe!!.read(buf, filled, want - filled)
                                if (n < 0) { ended = true; break }
                                filled += n
                                if (filled % ClipDecoder.BYTES_PER_FRAME == 0) break
                            }
                            filled = filled / ClipDecoder.BYTES_PER_FRAME * ClipDecoder.BYTES_PER_FRAME
                        }
                        if (filled == 0) {
                            if (!ended) continue
                            java.util.Arrays.fill(buf, 0, want, 0) // silence: no sound, muted, or the file ended early
                            filled = want
                        } else if (gain != 1f) applyGain(buf, filled, gain)
                        out.write(buf, filled)
                        remaining -= filled
                    }
                } finally {
                    closePipe(pipe)
                }
            }
        } finally {
            closePipe(next)
        }
        if (!stopped.get()) {
            out.drain()
            audioDone = true
        }
    }

    private fun applyGain(buf: ByteArray, n: Int, gain: Float) {
        var i = 0
        while (i + 1 < n) {
            val s = ((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort().toInt()
            val v = (s * gain).roundToInt().coerceIn(-32768, 32767)
            buf[i] = v.toByte(); buf[i + 1] = (v shr 8).toByte()
            i += 2
        }
    }

    // ---------------------------------------------------------------- pictures

    private fun playVideo() {
        val segs = segments()
        fun prepare(k: Int): Pair<FfmpegPipe, Triple<Int, Int, Double>>? {
            val (i, off, _) = segs.getOrNull(k) ?: return null
            val c = project.clips[i]
            val (w, h) = ClipDecoder.fit(c.width, c.height, boxW, boxH)
            return if (c.kind == ClipKind.Photo) open(decoder.frameCommand(c, 0, w, h)) to Triple(w, h, 0.0)
            else {
                val fps = min(c.fps ?: maxFps, maxFps).coerceAtLeast(1.0)
                open(decoder.videoCommand(c, off, w, h, fps)) to Triple(w, h, fps)
            }
        }
        var next = prepare(0)
        try { for (k in segs.indices) {
            if (stopped.get()) return
            val (i, off, at) = segs[k]
            val c = project.clips[i]
            val (pipe, shape) = next ?: return
            next = prepare(k + 1)
            val (w, h, fps) = shape
            val segEnd = at + (c.durationUs - off)
            try {
                if (fps == 0.0) {
                    val buf = ByteArray(w * h * 4)
                    if (pipe.readFully(buf)) { waitFor(at); if (!stopped.get()) onFrame(RgbaFrame(w, h, buf, at)) }
                } else {
                    var n = 0L
                    val step = US_PER_SECOND / fps
                    while (!stopped.get()) {
                        val t = at + (n * step).roundToLong()
                        if (t >= segEnd) break
                        val buf = ByteArray(w * h * 4)
                        if (!pipe.readFully(buf)) break
                        n++
                        // A picture that is already late is skipped (unless it is the first of a clip).
                        if (n > 1 && clockUs() > t + 2 * step) continue
                        waitFor(t)
                        if (!stopped.get()) onFrame(RgbaFrame(w, h, buf, t))
                    }
                }
            } finally {
                closePipe(pipe)
            }
            waitFor(segEnd)
        } } finally {
            next?.let { closePipe(it.first) }
        }
        if (!stopped.get()) {
            waitFor(endUs)
            if (!stopped.get()) onEnd()
        }
    }

    /** Sleeps until the clock reaches [t] (or the player stops). */
    private fun waitFor(t: Long) {
        var guard = 0
        var last = clockUs()
        while (!stopped.get()) {
            val now = clockUs()
            if (now >= t - 2_000) return
            // If the sound stalls for good (device gone), do not wait for ever.
            if (now == last) { if (++guard > 400) return } else { guard = 0; last = now }
            Thread.sleep(((t - now) / 1000).coerceIn(1, 10))
        }
    }
}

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
            val sources = soundSources()
            val out = if (sources.isNotEmpty()) openAudio() else null
            if (stopped.get()) { out?.close(); return }
            audio = out
            startNanos = System.nanoTime()
            started = true
            out?.let { o -> audioThread = Thread({ runSafely { playAudio(o, sources) } }, "preview-audio").apply { isDaemon = true; start() } }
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

    private fun open(command: List<String>): FfmpegPipe {
        val p = FfmpegPipe(command)
        pipes.add(p)
        if (stopped.get()) p.close()
        return p
    }

    private fun closePipe(p: FfmpegPipe?) { if (p != null) { p.close(); pipes.remove(p) } }

    // ---------------------------------------------------------------- sound

    /** One sound in the mix: plays on the timeline from [startUs] to [endUs] with a changing loudness. */
    private class SoundSource(val startUs: Long, val endUs: Long, val command: () -> List<String>, val gain: (Long) -> Float) {
        var pipe: FfmpegPipe? = null
        var ended = false
        var done = false
    }

    /** Every clip and music piece that sounds after [fromUs]. */
    private fun soundSources(): List<SoundSource> {
        val list = ArrayList<SoundSource>()
        for ((i, c) in project.clips.withIndex()) {
            if (!c.audible) continue
            val s = project.startOf(i)
            val e = project.endOf(i)
            if (e <= fromUs) continue
            val tin = project.transitionUs(i)
            val tout = project.transitionUs(i + 1)
            val off = (fromUs - s).coerceAtLeast(0)
            list += SoundSource(s + off, e, { decoder.audioCommand(c, off) }) { t ->
                // Cross-fade in and out of transitions (straight lines, like the export).
                var g = c.volume
                if (tin > 0 && t < s + tin) g *= (t - s).toFloat() / tin
                if (tout > 0 && t > e - tout) g *= (e - t).toFloat() / tout
                g
            }
        }
        for (m in project.music) {
            val e = min(m.endUs, endUs)
            if (e <= fromUs || m.startUs >= e || m.volume <= 0f) continue
            val off = (fromUs - m.startUs).coerceAtLeast(0)
            list += SoundSource(m.startUs + off, e, { decoder.musicCommand(m, off) }) { t -> m.gainAt(t - m.startUs) }
        }
        return list
    }

    /** Mixes the sources and plays them; the sound card's position is the clock. */
    private fun playAudio(out: AudioOutput, sources: List<SoundSource>) {
        val rate = ClipDecoder.SAMPLE_RATE.toLong()
        fun frameAt(t: Long) = ((t - fromUs).coerceAtLeast(0) * rate + US_PER_SECOND - 1) / US_PER_SECOND
        val total = frameAt(endUs)
        val chunk = 2048
        val mix = FloatArray(chunk * 2)
        val buf = ByteArray(chunk * ClipDecoder.BYTES_PER_FRAME)
        val outBytes = ByteArray(chunk * ClipDecoder.BYTES_PER_FRAME)
        val ahead = rate / 2 // sources are started half a second early so there is no gap
        try {
            var f0 = 0L
            while (f0 < total && !stopped.get()) {
                val n = min(chunk.toLong(), total - f0).toInt()
                java.util.Arrays.fill(mix, 0, n * 2, 0f)
                for (src in sources) {
                    if (src.done) continue
                    val sf = frameAt(src.startUs)
                    val ef = frameAt(src.endUs)
                    if (f0 >= ef) { closePipe(src.pipe); src.pipe = null; src.done = true; continue }
                    if (src.pipe == null && !src.ended && f0 + n + ahead >= sf) src.pipe = open(src.command())
                    val a = maxOf(f0, sf)
                    val b = minOf(f0 + n, ef)
                    if (a >= b) continue
                    val frames = (b - a).toInt()
                    val bytes = frames * ClipDecoder.BYTES_PER_FRAME
                    // Whole sound frames only; what a source cannot give (it ended early) is silence.
                    var got = if (!src.ended) src.pipe?.readUpTo(buf, 0, bytes) ?: 0 else 0
                    if (got < bytes) { src.ended = true; java.util.Arrays.fill(buf, got, bytes, 0); got = bytes }
                    val base = (a - f0).toInt()
                    for (k in 0 until frames) {
                        val t = fromUs + (a + k) * US_PER_SECOND / rate
                        val g = src.gain(t)
                        if (g == 0f) continue
                        val o = k * 4
                        val l = ((buf[o].toInt() and 0xFF) or (buf[o + 1].toInt() shl 8)).toShort()
                        val r = ((buf[o + 2].toInt() and 0xFF) or (buf[o + 3].toInt() shl 8)).toShort()
                        mix[(base + k) * 2] += l * g
                        mix[(base + k) * 2 + 1] += r * g
                    }
                }
                for (k in 0 until n * 2) {
                    val v = mix[k].roundToInt().coerceIn(-32768, 32767)
                    outBytes[k * 2] = v.toByte(); outBytes[k * 2 + 1] = (v shr 8).toByte()
                }
                out.write(outBytes, n * ClipDecoder.BYTES_PER_FRAME)
                f0 += n
            }
        } finally {
            sources.forEach { closePipe(it.pipe); it.pipe = null }
        }
        if (!stopped.get()) {
            out.drain()
            audioDone = true
        }
    }

    // ---------------------------------------------------------------- pictures

    /** A stretch of the timeline: one clip alone, or the transition into clip [index]. */
    private class Segment(val index: Int, val blend: Boolean, val startUs: Long, val endUs: Long, val offsetUs: Long)

    private fun segments(): List<Segment> {
        val first = project.at(fromUs)?.first ?: return emptyList()
        val list = ArrayList<Segment>()
        for (i in first until project.clips.size) {
            val s = project.startOf(i)
            val tin = project.transitionUs(i)
            val soloStart = s + tin
            val soloEnd = project.endOf(i) - project.transitionUs(i + 1)
            if (tin > 0 && soloStart > fromUs) {
                val a = maxOf(s, fromUs)
                list += Segment(i, true, a, soloStart, a - s)
            }
            if (soloEnd > soloStart && soloEnd > fromUs) {
                val a = maxOf(soloStart, fromUs)
                list += Segment(i, false, a, soloEnd, a - s)
            }
        }
        return list
    }

    private class Prepared(val pipe: FfmpegPipe, val w: Int, val h: Int, val fps: Double, val firstUs: Long)

    private fun prepare(seg: Segment?): Prepared? {
        seg ?: return null
        val c = project.clips[seg.index]
        if (seg.blend) {
            val a = project.clips[seg.index - 1]
            val fps = min(maxOf(a.fps ?: maxFps, c.fps ?: maxFps), maxFps).coerceAtLeast(1.0)
            val d = project.transitionUs(seg.index)
            val kind = c.transition?.kind ?: TransitionKind.Fade
            // The transition is made from its start; pictures before [seg.startUs] are skipped.
            return Prepared(open(decoder.blendCommand(a, c, d, kind, boxW, boxH, fps)), boxW, boxH, fps, seg.startUs - seg.offsetUs)
        }
        val (w, h) = ClipDecoder.fit(c.width, c.height, boxW, boxH)
        return if (c.kind == ClipKind.Photo) Prepared(open(decoder.frameCommand(c, 0, w, h)), w, h, 0.0, seg.startUs)
        else {
            val fps = min(c.fps ?: maxFps, maxFps).coerceAtLeast(1.0)
            Prepared(open(decoder.videoCommand(c, seg.offsetUs, w, h, fps)), w, h, fps, seg.startUs)
        }
    }

    private fun playVideo() {
        val segs = segments()
        var next = prepare(segs.firstOrNull())
        try {
            for (k in segs.indices) {
                if (stopped.get()) return
                val seg = segs[k]
                val cur = next ?: return
                next = prepare(segs.getOrNull(k + 1))
                try {
                    if (cur.fps == 0.0) {
                        val buf = ByteArray(cur.w * cur.h * 4)
                        if (cur.pipe.readFully(buf)) { waitFor(seg.startUs); if (!stopped.get()) onFrame(RgbaFrame(cur.w, cur.h, buf, seg.startUs)) }
                    } else {
                        var n = 0L
                        var shown = 0
                        val step = US_PER_SECOND / cur.fps
                        while (!stopped.get()) {
                            val t = cur.firstUs + (n * step).roundToLong()
                            if (t >= seg.endUs) break
                            val buf = ByteArray(cur.w * cur.h * 4)
                            if (!cur.pipe.readFully(buf)) break
                            n++
                            if (t + step <= seg.startUs) continue // before the playhead (a transition starts at its start)
                            // A picture that is already late is skipped (unless it is the first of a segment).
                            if (shown > 0 && clockUs() > t + 2 * step) continue
                            waitFor(t)
                            if (!stopped.get()) { onFrame(RgbaFrame(cur.w, cur.h, buf, maxOf(t, seg.startUs))); shown++ }
                        }
                    }
                } finally {
                    closePipe(cur.pipe)
                }
                waitFor(seg.endUs)
            }
        } finally {
            next?.let { closePipe(it.pipe) }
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

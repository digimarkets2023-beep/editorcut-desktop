package app.editorcut.desktop.core.video

import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.media.process.ProcessRunner
import app.editorcut.desktop.core.video.ClipDecoder.Companion.num
import app.editorcut.desktop.core.video.ClipDecoder.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Sound file types the app writes. All encoders are in the bundled LGPL FFmpeg. */
enum class SoundFormat(
    val label: String,
    val extension: String,
    val codec: String,
    val muxer: String,
    val lossless: Boolean,
    /** Sample rates the encoder accepts (empty = any). */
    val rates: List<Int> = emptyList()
) {
    Mp3("MP3", "mp3", "libmp3lame", "mp3", false, listOf(32_000, 44_100, 48_000)),
    M4a("M4A (AAC)", "m4a", "aac", "ipod", false),
    Wav("WAV", "wav", "pcm_s16le", "wav", true),
    Flac("FLAC", "flac", "flac", "flac", true),
    Ogg("OGG (Vorbis)", "ogg", "vorbis", "ogg", false),
    Opus("Opus", "opus", "libopus", "opus", false, listOf(48_000));

    companion object {
        fun forExtension(ext: String): SoundFormat? = entries.firstOrNull { it.extension == ext.lowercase() }
    }
}

/** How the sound is written. [sampleRate] null keeps the file's own rate (where the format allows). */
data class SoundSettings(
    val format: SoundFormat = SoundFormat.Mp3,
    val kbps: Int = 192,
    val sampleRate: Int? = null,
    /** Copy title, artist and other tags from the original. */
    val keepTags: Boolean = true
) {
    fun sanitized(): SoundSettings = copy(
        kbps = kbps.takeIf { it in KBPS } ?: 192,
        sampleRate = sampleRate?.takeIf { it in RATES }
    )

    /** The rate actually written for a source of [sourceRate] (0 = unknown). */
    fun rateFor(sourceRate: Int): Int? {
        val wanted = sampleRate ?: sourceRate.takeIf { it > 0 }
        val allowed = format.rates
        return when {
            allowed.isEmpty() -> wanted ?: if (format == SoundFormat.Wav || format == SoundFormat.Flac) null else 48_000
            wanted == null -> allowed.last()
            else -> allowed.firstOrNull { it >= wanted } ?: allowed.last()
        }
    }

    /** Rough size of [durationUs] of sound, in bytes (lossless: 16-bit stereo, FLAC about 60 %). */
    fun estimatedBytes(durationUs: Long, sourceRate: Int): Long {
        val seconds = durationUs / 1_000_000.0
        return when (format) {
            SoundFormat.Wav -> (seconds * (rateFor(sourceRate) ?: 48_000) * 4).toLong()
            SoundFormat.Flac -> (seconds * (rateFor(sourceRate) ?: 48_000) * 4 * 0.6).toLong()
            else -> (seconds * kbps * 1000 / 8).toLong()
        }
    }

    companion object {
        val KBPS = listOf(96, 128, 192, 256, 320)
        val RATES = listOf(44_100, 48_000)
    }
}

/** What is done to one sound file: the part kept, its level and fades. Times in microseconds. */
data class SoundEdit(
    val path: String,
    val sourceDurationUs: Long,
    val inUs: Long = 0,
    val outUs: Long = sourceDurationUs,
    /** 0..2 (200 %). */
    val volume: Float = 1f,
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0,
    /** Even out loudness to the level streaming services use (EBU R128, -16 LUFS). */
    val normalize: Boolean = false,
    /** Channels in the file (from its probe); 1 = mono. */
    val channels: Int = 2
) {
    val durationUs: Long get() = outUs - inUs

    /** A safe copy: times inside the file, at least [MIN_US] long, fades no longer than half of it. */
    fun sanitized(): SoundEdit {
        val total = sourceDurationUs.coerceIn(MIN_US, Timeline.MAX_TIME_US)
        val i = inUs.coerceIn(0, total - MIN_US)
        val o = outUs.coerceIn(i + MIN_US, total)
        val half = (o - i) / 2
        return copy(
            sourceDurationUs = total, inUs = i, outUs = o,
            volume = if (volume.isFinite()) volume.coerceIn(0f, 2f) else 1f,
            fadeInUs = fadeInUs.coerceIn(0, half), fadeOutUs = fadeOutUs.coerceIn(0, half),
            channels = channels.coerceIn(1, 64)
        )
    }

    /** Level at [t] microseconds into the kept part (volume times fades), for the preview. */
    fun gainAt(t: Long): Float {
        var g = volume
        if (fadeInUs > 0 && t < fadeInUs) g *= (t.coerceAtLeast(0).toFloat() / fadeInUs)
        val left = durationUs - t
        if (fadeOutUs > 0 && left < fadeOutUs) g *= (left.coerceAtLeast(0).toFloat() / fadeOutUs)
        return g
    }

    /** FFmpeg filters for the level and fades (times from the start of the kept part). */
    fun filters(): String {
        val f = mutableListOf<String>()
        if (normalize) f += "loudnorm=I=-16:TP=-1.5:LRA=11"
        if (volume != 1f) f += "volume=${num(volume.toDouble())}"
        if (fadeInUs > 0) f += "afade=t=in:st=0:d=${seconds(fadeInUs)}"
        if (fadeOutUs > 0) f += "afade=t=out:st=${seconds(durationUs - fadeOutUs)}:d=${seconds(fadeOutUs)}"
        return if (f.isEmpty()) "anull" else f.joinToString(",")
    }

    companion object {
        const val MIN_US = 100_000L
    }
}

/** Reads, previews and writes sound files with the bundled FFmpeg. */
class SoundTools(private val ffmpeg: FfmpegInstall, private val runner: ProcessRunner = ProcessRunner()) {

    private fun base() = mutableListOf(ffmpeg.ffmpeg.path, "-hide_banner", "-nostdin", "-v", "error")

    /**
     * The loudest point in each of [buckets] equal parts of the file (0..1), for drawing the
     * sound's shape. Read at a low rate in one pass, so long files are quick and use little memory.
     */
    suspend fun waveform(path: String, durationUs: Long, buckets: Int): FloatArray {
        val n = buckets.coerceIn(1, 20_000)
        val rate = WAVE_RATE
        val total = max(1L, (durationUs.coerceIn(0, Timeline.MAX_TIME_US).toDouble() * rate / 1_000_000).toLong())
        val perBucket = max(1L, (total + n - 1) / n)
        val peaks = FloatArray(n)
        val cmd = base().apply {
            // Stops at the known length, so a broken file cannot keep FFmpeg busy for ever.
            addAll(app.editorcut.desktop.core.media.ffmpeg.MediaInput.args(File(path)) + listOf("-t", seconds(durationUs.coerceIn(SoundEdit.MIN_US, Timeline.MAX_TIME_US) + 1_000_000),
                "-map", "0:a:0", "-vn", "-sn", "-dn",
                "-ac", "1", "-ar", "$rate", "-f", "s16le", "pipe:1"))
        }
        FfmpegPipe.running(cmd) { pipe ->
            val buf = ByteArray(64 * 1024)
            var sample = 0L
            var carry = -1
            while (true) {
                val got = pipe.read(buf, 0, buf.size)
                if (got < 0) break
                ensureActive()
                var k = 0
                while (k < got) {
                    val v: Int
                    if (carry >= 0) { v = (buf[k].toInt() shl 8) or carry; carry = -1; k += 1 }
                    else if (k + 1 < got) { v = (buf[k + 1].toInt() shl 8) or (buf[k].toInt() and 0xFF); k += 2 }
                    else { carry = buf[k].toInt() and 0xFF; k += 1; continue }
                    val b = min(n - 1L, sample / perBucket).toInt()
                    val a = abs(v.toShort().toInt()) / 32768f
                    if (a > peaks[b]) peaks[b] = a
                    sample++
                }
            }
        }
        return peaks
    }

    /** Sound of [e] from [offsetUs] into the kept part: 48 kHz stereo 16-bit, without level changes. */
    fun playCommand(e: SoundEdit, offsetUs: Long): List<String> = base().apply {
        val start = e.inUs + offsetUs.coerceIn(0, e.durationUs)
        addAll(listOf("-ss", seconds(start), "-t", seconds(e.outUs - start)) + app.editorcut.desktop.core.media.ffmpeg.MediaInput.args(File(e.path)))
        addAll(listOf("-map", "0:a:0", "-vn", "-sn", "-dn"))
        if (e.channels == 1) addAll(listOf("-af", MONO_TO_STEREO))
        addAll(listOf("-ac", "2", "-ar", "${ClipDecoder.SAMPLE_RATE}", "-f", "s16le", "pipe:1"))
    }

    /** The FFmpeg command that writes [e] to [target] with [s]. */
    fun exportCommand(e: SoundEdit, s: SoundSettings, sourceRate: Int, target: File, tags: Map<String, String> = emptyMap()): List<String> = base().apply {
        addAll(listOf("-nostats", "-progress", "pipe:1"))
        // The probed length can be an estimate (some MP3s): an untrimmed end is not cut there.
        if (e.inUs > 0) addAll(listOf("-ss", seconds(e.inUs)))
        if (e.outUs < e.sourceDurationUs) addAll(listOf("-t", seconds(e.durationUs)))
        addAll(app.editorcut.desktop.core.media.ffmpeg.MediaInput.args(File(e.path)))
        // FFmpeg's Vorbis is stereo only; a mono file is copied to both sides at full level.
        val chain = if (s.format == SoundFormat.Ogg && e.channels == 1) "$MONO_TO_STEREO,${e.filters()}" else e.filters()
        addAll(listOf("-map", "0:a:0", "-vn", "-sn", "-dn", "-af", chain))
        addAll(listOf("-c:a", s.format.codec))
        if (s.format == SoundFormat.Ogg) {
            // FFmpeg's own Vorbis encoder: stereo only, quality-based (bit rate is ignored).
            addAll(listOf("-strict", "experimental", "-ac", "2", "-q:a", "${(s.kbps / 32).coerceIn(3, 10)}"))
        } else if (!s.format.lossless) addAll(listOf("-b:a", "${s.kbps}k"))
        if (s.format == SoundFormat.Mp3) addAll(listOf("-id3v2_version", "3"))
        // loudnorm works at a high rate inside; always say what comes out.
        val rate = s.rateFor(sourceRate) ?: if (e.normalize) sourceRate.takeIf { it > 0 } ?: 48_000 else null
        rate?.let { addAll(listOf("-ar", "$it")) }
        // Only descriptive tags are copied: never place, device or date-taken tags from phone videos.
        addAll(listOf("-map_metadata", "-1", "-map_chapters", "-1"))
        if (s.keepTags) keptTags(tags).forEach { (k, v) -> addAll(listOf("-metadata", "$k=$v")) }
        addAll(listOf("-metadata", "encoder=EditorCut Desktop", "-f", s.format.muxer, "-y", "file:" + target.absolutePath))
    }

    /**
     * Writes [edit] to [out]. The result appears only when complete; stopping leaves nothing.
     * With [replace] false an existing [out] is never replaced ([java.nio.file.FileAlreadyExistsException]).
     */
    suspend fun export(edit: SoundEdit, settings: SoundSettings, out: File, replace: Boolean = true, onProgress: (Float) -> Unit) {
        var e = edit.sanitized()
        val s = settings.sanitized()
        if (!Timeline.isSafeLocalPath(e.path)) throw ExportException("This file cannot be used: ${File(e.path).name}")
        val src = File(e.path)
        if (!src.isFile) throw ExportException("The file is missing: ${src.name}")
        val same = withContext(Dispatchers.IO) { runCatching { src.canonicalFile == out.canonicalFile }.getOrDefault(false) }
        if (same) throw ExportException("Choose a different name: that is the file being edited.")
        val info = try { MediaProbe(ffmpeg, runner).probe(src) } catch (x: Exception) {
            throw ExportException(if ((x as? app.editorcut.desktop.core.media.probe.MediaProbeException)?.notMedia == true) "This file cannot be used: ${src.name}" else "Cannot read ${src.name}")
        }
        if (VideoExporter.isListFormat(info)) throw ExportException("This file cannot be used: ${src.name}")
        val sound = info.audio.firstOrNull() ?: throw ExportException("${src.name} has no sound.")
        if (sound.channels > 0 && sound.channels != e.channels) e = e.copy(channels = sound.channels)
        val part = partFileFor(out, s.format.extension)
        try {
            coroutineContext.ensureActive()
            runWithProgress(exportCommand(e, s, sound.sampleRate, part, info.tags), e.durationUs, "sound file", onProgress)
            moveIntoPlace(part, out, "The sound file could not be made.", replace)
            onProgress(1f)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { deletePart(part) }
        }
    }

    companion object {
        /** Tags that describe the recording; everything else (place, device, dates taken) is left out. */
        val KEPT_TAGS = listOf("title", "artist", "album", "album_artist", "track", "disc", "date", "genre", "comment", "composer", "copyright", "publisher", "language", "lyrics")

        /** The tags copied to a saved file: allowed keys, no control characters, limited length. */
        fun keptTags(tags: Map<String, String>): List<Pair<String, String>> = KEPT_TAGS.mapNotNull { k ->
            val v = tags[k]?.filter { it >= ' ' || it == '\n' }?.trim()?.take(500)
            if (v.isNullOrEmpty()) null else k to v
        }

        /** Copies a mono channel to both sides (FFmpeg's own conversion makes it 3 dB quieter). */
        const val MONO_TO_STEREO = "pan=stereo|c0=c0|c1=c0"

        /** Samples per second read for the waveform (enough for drawing, cheap for hours of sound). */
        const val WAVE_RATE = 2_000
    }
}

/**
 * Plays the kept part of a sound file from [fromUs] (time inside the kept part) with its level
 * and fades. The sound card's position is the clock. Loudness evening-out is heard only in the
 * saved file.
 */
class SoundPlayer(
    private val tools: SoundTools,
    private val edit: SoundEdit,
    private val fromUs: Long,
    private val onEnd: () -> Unit,
    private val onError: (String) -> Unit = {},
    private val openAudio: () -> AudioOutput? = { JavaSoundOutput.open() }
) {
    private val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
    private val lock = Any()
    @Volatile private var audio: AudioOutput? = null
    @Volatile private var pipe: FfmpegPipe? = null
    @Volatile private var started = false
    @Volatile private var done = false
    @Volatile private var thread: Thread? = null

    /** Position inside the kept part. */
    fun clockUs(): Long {
        if (!started) return fromUs
        if (done) return edit.durationUs
        val played = (audio?.framesPlayed() ?: 0L) * US_PER_SECOND / ClipDecoder.SAMPLE_RATE
        return min(edit.durationUs, fromUs + played)
    }

    /** Opens the sound card and starts. Call off the screen thread. */
    fun start() {
        synchronized(lock) {
            if (stopped.get() || started) return
            if (fromUs >= edit.durationUs) { started = true; done = true; onEnd(); return }
            val out = openAudio()
            if (out == null) { onError("No sound device was found."); return }
            if (stopped.get()) { out.close(); return }
            audio = out
            started = true
            thread = Thread({
                try {
                    play(out)
                } catch (e: Throwable) {
                    if (!stopped.get()) onError("Playback stopped: the sound could not be read.")
                }
            }, "sound-preview").apply { isDaemon = true; start() }
        }
    }

    /** Stops at once without waiting (safe on the screen thread). */
    fun signalStop() {
        if (!stopped.compareAndSet(false, true)) return
        pipe?.close()
        synchronized(lock) { audio?.close() }
    }

    /** Stops and waits briefly for the playing thread. Not on the screen thread. */
    fun stop() {
        signalStop()
        thread?.let { if (it !== Thread.currentThread()) it.join(2000) }
    }

    private fun play(out: AudioOutput) {
        val p = FfmpegPipe(tools.playCommand(edit, fromUs))
        pipe = p
        if (stopped.get()) p.close()
        val rate = ClipDecoder.SAMPLE_RATE.toLong()
        val chunk = 2048
        val buf = ByteArray(chunk * ClipDecoder.BYTES_PER_FRAME)
        var frame = 0L
        try {
            while (!stopped.get()) {
                val got = p.readUpTo(buf, 0, buf.size) / ClipDecoder.BYTES_PER_FRAME * ClipDecoder.BYTES_PER_FRAME
                if (got <= 0) break
                for (k in 0 until got / 4) {
                    val g = edit.gainAt(fromUs + (frame + k) * US_PER_SECOND / rate)
                    if (g == 1f) continue
                    val o = k * 4
                    for (c in 0..1) {
                        val i = o + c * 2
                        val v = ((buf[i].toInt() and 0xFF) or (buf[i + 1].toInt() shl 8)).toShort()
                        val s = (v * g).roundToInt().coerceIn(-32768, 32767)
                        buf[i] = s.toByte(); buf[i + 1] = (s shr 8).toByte()
                    }
                }
                out.write(buf, got)
                frame += got / 4
            }
        } finally {
            p.close()
        }
        if (!stopped.get()) {
            out.drain()
            done = true
            onEnd()
        }
    }
}

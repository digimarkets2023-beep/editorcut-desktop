package app.editorcut.desktop.core.video

import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import app.editorcut.desktop.core.media.probe.MediaProbe
import app.editorcut.desktop.core.media.process.ProcessRunner
import app.editorcut.desktop.core.photo.Layers
import app.editorcut.desktop.core.video.ClipDecoder.Companion.num
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.seconds

enum class ExportFormat(val label: String, val extension: String) {
    Mp4("MP4 (H.264)", "mp4"),
    WebM("WebM (VP9)", "webm")
}

/** Picture size by its shorter side; [mbps] is the usual bit rate at 30 pictures a second. */
enum class ExportResolution(val label: String, val shortSide: Int, val mbps: Double) {
    P480("480p", 480, 2.5),
    P720("720p", 720, 5.0),
    P1080("1080p", 1080, 10.0),
    P1440("1440p", 1440, 16.0),
    P2160("4K", 2160, 40.0)
}

enum class ExportQuality(val label: String, val factor: Double) {
    Standard("Standard", 1.0),
    High("High", 1.6)
}

data class ExportSettings(
    val format: ExportFormat = ExportFormat.Mp4,
    val resolution: ExportResolution = ExportResolution.P1080,
    val fps: Int = 30,
    val quality: ExportQuality = ExportQuality.Standard
) {
    /** Width and height (even numbers) for [p]'s shape. */
    fun frameSize(p: VideoProject): Pair<Int, Int> {
        val (sw, sh) = p.shape()
        val short = resolution.shortSide
        // Nearest even number (480p wide is 854, as usual).
        val long = max(short, (short.toDouble() * max(sw, sh) / min(sw, sh) / 2).roundToInt() * 2)
        return if (sw >= sh) long to short else short to long
    }

    /** Bits per second for the picture. */
    fun videoBitrate(): Long = (resolution.mbps * quality.factor * (if (fps > 30) 1.5 else 1.0) * 1_000_000).roundToLong()

    fun sanitized(): ExportSettings = copy(fps = fps.takeIf { it in FPS } ?: 30)

    companion object {
        /** Frame rates offered. Each divides 48 000, so sound and pictures line up exactly. */
        val FPS = listOf(24, 25, 30, 50, 60)
    }
}

/** A way to make the picture stream: an FFmpeg encoder and its options. */
class VideoEncoder(val name: String, val label: String, private val options: (ExportSettings) -> List<String>) {
    fun args(s: ExportSettings): List<String> = listOf("-c:v", name) + options(s) + listOf("-g", "${s.fps * 2}")
    override fun toString() = label
}

object VideoEncoders {
    private fun br(s: ExportSettings) = s.videoBitrate()

    val nvenc = VideoEncoder("h264_nvenc", "NVIDIA graphics card") { s ->
        listOf("-preset", "p5", "-rc", "vbr", "-b:v", "${br(s)}", "-maxrate", "${br(s) * 3 / 2}", "-bufsize", "${br(s) * 2}", "-profile:v", "high")
    }
    val mediaFoundation = VideoEncoder("h264_mf", "Windows") { s -> listOf("-b:v", "${br(s)}") }
    val videoToolbox = VideoEncoder("h264_videotoolbox", "macOS") { s ->
        listOf("-b:v", "${br(s)}", "-profile:v", "high", "-allow_sw", "1")
    }
    /** Cisco's OpenH264, run by the app itself (not by FFmpeg) when the user has installed it. */
    val openH264 = VideoEncoder("openh264", "OpenH264 (Cisco)") { emptyList() }

    val vp9 = VideoEncoder("libvpx-vp9", "VP9") { s ->
        listOf("-b:v", "${br(s) * 6 / 10}", "-crf", "31", "-deadline", "good", "-cpu-used", "4", "-row-mt", "1")
    }

    /** In the order they are tried: graphics card first, then the system's own. */
    fun candidates(format: ExportFormat, osName: String = System.getProperty("os.name").orEmpty()): List<VideoEncoder> {
        if (format == ExportFormat.WebM) return listOf(vp9)
        val os = osName.lowercase(Locale.ROOT)
        return when {
            os.startsWith("windows") -> listOf(nvenc, mediaFoundation)
            os.startsWith("mac") -> listOf(videoToolbox)
            else -> listOf(nvenc)
        }
    }
}

/** What export needs to know about a source file beyond the project: its start time and turn. */
data class SourceInfo(val startUs: Long = 0, val rotation: Int = 0)

/** A text drawn into its own picture file, placed at [x], [y] on the video. */
data class TextOverlay(val path: String, val x: Int, val y: Int, val startUs: Long, val endUs: Long, val fadeUs: Long)

/**
 * Turns a project into one FFmpeg filter graph (kept in a file, so any number of clips fits).
 * Files are opened inside the graph with `movie`/`amovie`. Every cut is put on a whole picture, and
 * sound lengths follow the pictures exactly, so sound and pictures never drift apart.
 */
object ExportGraph {
    fun build(p: VideoProject, w: Int, h: Int, fps: Int, sources: Map<String, SourceInfo>, texts: List<TextOverlay>): String {
        require(p.clips.isNotEmpty()) { "No clips" }
        val f = fps.toLong()
        fun frame(us: Long): Long = (us * f + US_PER_SECOND / 2) / US_PER_SECOND
        fun sec(frames: Long): String = num(frames.toDouble() / f)
        fun secUs(us: Long): String = ClipDecoder.seconds(us)
        val g = StringBuilder()
        fun line(s: String) { g.append(s).append(";\n") }
        val fit = Graph.fitChain(w, h, fps.toDouble())
        val total = frame(p.durationUs)

        // Pictures and sound of each clip, exactly n frames long.
        val n = LongArray(p.clips.size)
        val overlap = LongArray(p.clips.size)
        for ((i, c) in p.clips.withIndex()) {
            val sf = frame(p.startOf(i))
            n[i] = max(1L, frame(p.endOf(i)) - sf)
            if (i > 0 && p.transitionUs(i) > 0) {
                val most = min(n[i - 1], n[i]) - 1
                overlap[i] = if (most >= 1) (frame(p.endOf(i - 1)) - sf).coerceIn(1L, most) else 0L
            }
            val info = sources[c.path] ?: SourceInfo()
            val path = Graph.escape(File(c.path).absolutePath)
            val turn = rotationFilter(info.rotation)
            if (c.kind == ClipKind.Photo) {
                // One picture repeated; see-through parts become black.
                line("movie=filename=$path:format_name=image2pipe$turn,format=rgba,premultiply=inplace=1," +
                    "loop=loop=-1:size=1,setpts=N/($fps*TB),$fit,trim=end_frame=${n[i]},setpts=PTS-STARTPTS[v$i]")
            } else {
                val start = c.inUs + info.startUs
                val seek = secUs(max(0L, c.inUs + min(info.startUs, 0L)))
                line("movie=filename=$path:seek_point=$seek:streams=${Graph.escape("v:0")}," +
                    "trim=start=${secUs(start)}:duration=${sec(n[i] + 1)},setpts=PTS-STARTPTS$turn,$fit," +
                    "tpad=stop_mode=clone:stop_duration=${sec(n[i])},trim=end_frame=${n[i]},setpts=PTS-STARTPTS[v$i]")
            }
            val len = sec(n[i])
            val fmt = "aresample=48000,aformat=sample_fmts=fltp:channel_layouts=stereo"
            if (c.audible) {
                val start = c.inUs + info.startUs
                val seek = secUs(max(0L, c.inUs + min(info.startUs, 0L)))
                line("amovie=filename=$path:seek_point=$seek:streams=${Graph.escape("a:0")}," +
                    "atrim=start=${secUs(start)}:duration=$len,asetpts=PTS-STARTPTS,$fmt,volume=${num(c.volume.toDouble())}," +
                    "apad=whole_dur=$len,atrim=duration=$len[a$i]")
            } else {
                line("anullsrc=r=48000:cl=stereo,atrim=duration=$len,$fmt[a$i]")
            }
        }

        // Clips without a transition between them are joined; transitions blend one part into the next.
        val runs = ArrayList<IntRange>()
        var runStart = 0
        for (i in 1..p.clips.size) if (i == p.clips.size || overlap[i] > 0) { runs += runStart until i; runStart = i }
        fun run(r: Int): Long {
            val range = runs[r]
            if (range.count() == 1) {
                line("[v${range.first}]fps=$fps[rv$r]")
                line("[a${range.first}]anull[ra$r]")
            } else {
                line(range.joinToString("") { "[v$it][a$it]" } + "concat=n=${range.count()}:v=1:a=1[rc$r][ra$r]")
                line("[rc$r]fps=$fps[rv$r]")
            }
            return range.sumOf { n[it] }
        }
        var length = run(0)
        var v = "rv0"
        var a = "ra0"
        for (r in 1 until runs.size) {
            val runLength = run(r)
            val first = runs[r].first
            val d = overlap[first]
            val kind = p.clips[first].transition?.kind ?: TransitionKind.Fade
            line("[$v][rv$r]xfade=transition=${kind.xfade}:duration=${sec(d)}:offset=${sec(length - d)}[xv$r]")
            line("[$a][ra$r]acrossfade=d=${sec(d)}:c1=tri:c2=tri[xa$r]")
            v = "xv$r"; a = "xa$r"
            length += runLength - d
        }

        // Texts on top, each fading in and out if asked.
        for ((k, t) in texts.withIndex()) {
            val sf = frame(t.startUs).coerceIn(0, total)
            val ef = frame(t.endUs).coerceIn(0, total)
            if (ef <= sf) continue
            val frames = ef - sf
            val fade = min(frame(t.fadeUs), frames / 2)
            val fades = if (fade > 0) ",fade=t=in:st=0:d=${sec(fade)}:alpha=1,fade=t=out:st=${sec(frames - fade)}:d=${sec(fade)}:alpha=1" else ""
            line("movie=filename=${Graph.escape(File(t.path).absolutePath)}:format_name=image2pipe,format=rgba," +
                "loop=loop=-1:size=1,setpts=N/($fps*TB),trim=end_frame=$frames$fades,setpts=PTS+$sf/($fps*TB)[t$k]")
            line("[$v][t$k]overlay=x=${t.x}:y=${t.y}:eof_action=pass:repeatlast=0[o$k]")
            v = "o$k"
        }

        // Music under the clips' own sound.
        val music = ArrayList<String>()
        for ((k, m) in p.music.withIndex()) {
            val sf = frame(m.startUs)
            val ef = min(frame(m.endUs), total)
            if (ef <= sf || m.volume <= 0f) continue
            val info = sources[m.path] ?: SourceInfo()
            val len = sec(ef - sf)
            val start = m.inUs + info.startUs
            val seek = secUs(max(0L, m.inUs + min(info.startUs, 0L)))
            val fades = buildString {
                if (m.fadeInUs > 0) append(",afade=t=in:st=0:d=${secUs(m.fadeInUs)}")
                if (m.fadeOutUs > 0) append(",afade=t=out:st=${secUs(m.durationUs - m.fadeOutUs)}:d=${secUs(m.fadeOutUs)}")
            }
            line("amovie=filename=${Graph.escape(File(m.path).absolutePath)}:seek_point=$seek:streams=${Graph.escape("a:0")}," +
                "atrim=start=${secUs(start)}:duration=$len,asetpts=PTS-STARTPTS,aresample=48000," +
                "aformat=sample_fmts=fltp:channel_layouts=stereo,volume=${num(m.volume.toDouble())}$fades," +
                "adelay=delays=${sf * 48_000 / f}S:all=1[m$k]")
            music += "m$k"
        }
        if (music.isNotEmpty()) {
            line("[$a]" + music.joinToString("") { "[$it]" } + "amix=inputs=${music.size + 1}:duration=first:dropout_transition=0:normalize=0[mixed]")
            a = "mixed"
        }
        line("[$v]trim=end_frame=$total,setpts=PTS-STARTPTS,format=yuv420p[vout]")
        g.append("[$a]apad=whole_dur=${sec(total)},atrim=duration=${sec(total)}[aout]\n")
        return g.toString()
    }

    /** How many pictures a video of [us] has at [fps] (as the graph makes it). */
    fun frames(us: Long, fps: Int): Long = (us * fps + US_PER_SECOND / 2) / US_PER_SECOND

    /** Turns a picture upright, as FFmpeg does for files it opens directly. */
    private fun rotationFilter(rotation: Int): String = when (((-rotation % 360) + 360) % 360) {
        in 45..134 -> ",transpose=clock"
        in 135..224 -> ",hflip,vflip"
        in 225..314 -> ",transpose=cclock"
        else -> ""
    }
}

/** Draws a text into a picture just big enough for it, with the same code as the photo editor. */
object TextRaster {
    class Piece(val png: ByteArray, val x: Int, val y: Int, val width: Int, val height: Int)

    fun render(t: VideoText, frameW: Int, frameH: Int): Piece? {
        val layer = t.layer()
        if (layer.text.isBlank()) return null
        val (tw, th) = Layers.size(layer, frameW.toFloat(), frameH.toFloat())
        // Room for the outline and shadow around the letters.
        val pad = 0.15f * min(tw, th).coerceAtLeast(1f) + 0.03f * min(frameW, frameH)
        val cx = layer.x * frameW
        val cy = layer.y * frameH
        val x0 = floor(cx - tw / 2 - pad).toInt().coerceIn(0, frameW)
        val y0 = floor(cy - th / 2 - pad).toInt().coerceIn(0, frameH)
        val x1 = ceil(cx + tw / 2 + pad).toInt().coerceIn(0, frameW)
        val y1 = ceil(cy + th / 2 + pad).toInt().coerceIn(0, frameH)
        // Even sizes and places keep the colour samples of the video lined up.
        val x = x0 / 2 * 2
        val y = y0 / 2 * 2
        val w = ((x1 - x + 1) / 2 * 2).coerceAtMost(frameW - x)
        val h = ((y1 - y + 1) / 2 * 2).coerceAtMost(frameH - y)
        if (w < 2 || h < 2) return null
        Surface.makeRasterN32Premul(w, h).use { s ->
            s.canvas.clear(0)
            s.canvas.translate(-x.toFloat(), -y.toFloat())
            Layers.draw(s.canvas, listOf(layer), frameW.toFloat(), frameH.toFloat())
            val png = s.makeImageSnapshot().use { it.encodeToData(EncodedImageFormat.PNG)?.bytes } ?: return null
            return Piece(png, x, y, w, h)
        }
    }
}

class ExportException(message: String) : IOException(message)

/** An installed, verified OpenH264 library. */
class OpenH264Library(val file: File, val release: app.editorcut.desktop.core.media.openh264.OpenH264Release)

/** Makes the finished video file. */
class VideoExporter(
    private val ffmpeg: FfmpegInstall,
    private val runner: ProcessRunner = ProcessRunner(),
    /** The user's OpenH264 download, if any: used when the computer has no H.264 encoder of its own. */
    private val openH264: () -> OpenH264Library? = { null }
) {

    /** The first encoder that works on this computer for this size, or null. Each is tried briefly. */
    suspend fun findEncoder(settings: ExportSettings, w: Int, h: Int): VideoEncoder? {
        for (e in VideoEncoders.candidates(settings.format) + listOfNotNull(VideoEncoders.openH264.takeIf { settings.format == ExportFormat.Mp4 })) {
            if (e === VideoEncoders.openH264) {
                val lib = openH264() ?: continue
                val ok = withContext(Dispatchers.IO) {
                    runCatching { app.editorcut.desktop.core.media.openh264.OpenH264Encoder.open(lib.file, lib.release, w, h, settings.fps, settings.videoBitrate(), settings.fps * 2).close() }.isSuccess
                }
                if (ok) return e else continue
            }
            val key = Triple(e.name, w, h)
            val ok = synchronized(tested) { tested[key] } ?: run {
                val r = runner.run(
                    listOf(ffmpeg.ffmpeg.path, "-hide_banner", "-nostdin", "-v", "error",
                        "-filter_complex", "color=c=black:s=${w}x$h:r=${settings.fps}:d=0.3,format=yuv420p") +
                        e.args(settings) + listOf("-f", "null", "-"),
                    timeout = 60.seconds
                )
                r.ok.also { synchronized(tested) { tested[key] = it } }
            }
            if (ok) return e
        }
        return null
    }

    /**
     * Writes [project] to [out]. The file appears only when it is complete; a failed or stopped export
     * leaves nothing behind. [onProgress] gets 0..1.
     */
    suspend fun export(project: VideoProject, settings: ExportSettings, encoder: VideoEncoder, out: File, onProgress: (Float) -> Unit) {
        val s = settings.sanitized()
        val p = Timeline.sanitized(project)
        if (p.clips.isEmpty()) throw ExportException("Add at least one clip first.")
        val (w, h) = s.frameSize(p)
        val paths = (p.clips.map { it.path } + p.music.map { it.path }).distinct()
        val target = withContext(Dispatchers.IO) { runCatching { out.canonicalFile }.getOrDefault(out.absoluteFile) }
        for (path in paths) {
            if (!Timeline.isSafeLocalPath(path)) throw ExportException("This file cannot be used: ${File(path).name}")
            if (!File(path).isFile) throw ExportException("A file is missing: ${File(path).name}")
            if (withContext(Dispatchers.IO) { runCatching { File(path).canonicalFile }.getOrNull() } == target)
                throw ExportException("Choose a different name: ${out.name} is used in the video.")
        }
        val dir = withContext(Dispatchers.IO) { Files.createTempDirectory("editorcut-export").toFile() }
        val part = partFileFor(out, s.format.extension)
        try {
            // What each file needs: where it starts and which way up it is.
            val probe = MediaProbe(ffmpeg, runner)
            val sources = HashMap<String, SourceInfo>()
            for (path in paths) {
                coroutineContext.ensureActive()
                val info = try { probe.probe(File(path)) } catch (e: Exception) {
                    val notMedia = (e as? app.editorcut.desktop.core.media.probe.MediaProbeException)?.notMedia == true
                    throw ExportException(if (notMedia) "This file cannot be used: ${File(path).name}" else "Cannot read ${File(path).name}")
                }
                // Playlists and lists of other files are never media of their own: they could pull
                // other files on this computer into the video.
                if (isListFormat(info)) throw ExportException("This file cannot be used: ${File(path).name}")
                sources[path] = SourceInfo(
                    startUs = secondsToSignedUs(info.startSeconds ?: 0.0),
                    rotation = info.video.firstOrNull()?.rotationDegrees ?: 0
                )
            }
            val texts = withContext(Dispatchers.Default) {
                p.texts.mapIndexedNotNull { k, t ->
                    val piece = TextRaster.render(t, w, h) ?: return@mapIndexedNotNull null
                    val file = File(dir, "text$k.png").apply { writeBytes(piece.png) }
                    TextOverlay(file.path, piece.x, piece.y, t.startUs, t.endUs, t.fadeUs)
                }
            }
            val graph = File(dir, "graph.txt").apply { writeText(ExportGraph.build(p, w, h, s.fps, sources, texts)) }
            if (encoder === VideoEncoders.openH264) {
                val lib = openH264() ?: throw ExportException("OpenH264 is no longer installed.")
                withOpenH264(lib, graph, dir, part, s, w, h, ExportGraph.frames(p.durationUs, s.fps), onProgress)
            } else {
            val audio = if (s.format == ExportFormat.WebM) listOf("-c:a", "libopus", "-b:a", "160k")
            else listOf("-c:a", "aac", "-b:a", "192k")
            val container = if (s.format == ExportFormat.Mp4) listOf("-movflags", "+faststart") else emptyList()
            val command = listOf(ffmpeg.ffmpeg.path, "-hide_banner", "-nostdin", "-v", "error", "-nostats", "-progress", "pipe:1",
                "-/filter_complex", graph.absolutePath, "-map", "[vout]", "-map", "[aout]") +
                encoder.args(s) +
                listOf("-r", "${s.fps}", "-colorspace", "bt709", "-color_primaries", "bt709", "-color_trc", "bt709", "-color_range", "tv") +
                audio + listOf("-ar", "48000") + container +
                listOf("-metadata", "encoder=EditorCut Desktop", "-y", "file:" + part.absolutePath)
            runWithProgress(command, p.durationUs, "video", onProgress)
            }
            moveIntoPlace(part, out, "The video could not be made.")
            onProgress(1f)
        } finally {
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                deletePart(part)
                dir.deleteRecursively()
            }
        }
    }

    /**
     * OpenH264 path: FFmpeg makes the raw pictures (to the app) and the sound (to a file), the app
     * encodes the pictures with OpenH264, then FFmpeg puts both into the file without re-encoding.
     */
    private suspend fun withOpenH264(
        lib: OpenH264Library, graph: File, dir: File, part: File, s: ExportSettings, w: Int, h: Int, total: Long, onProgress: (Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val audio = File(dir, "sound.m4a")
        val video = File(dir, "pictures.h264")
        val make = listOf(ffmpeg.ffmpeg.path, "-hide_banner", "-nostdin", "-v", "error", "-nostats",
            "-/filter_complex", graph.absolutePath,
            "-map", "[vout]", "-pix_fmt", "yuv420p", "-f", "rawvideo", "pipe:1",
            "-map", "[aout]", "-c:a", "aac", "-b:a", "192k", "-ar", "48000", "-y", "file:" + audio.absolutePath)
        FfmpegPipe.running(make) { pipe ->
            app.editorcut.desktop.core.media.openh264.OpenH264Encoder.open(lib.file, lib.release, w, h, s.fps, s.videoBitrate(), s.fps * 2).use { enc ->
                java.io.BufferedOutputStream(java.io.FileOutputStream(video), 1 shl 20).use { out ->
                    val frame = ByteArray(w * h * 3 / 2)
                    var n = 0L
                    while (pipe.readFully(frame)) {
                        ensureActive()
                        if (!enc.encode(frame, n * 1000 / s.fps, out)) throw ExportException("OpenH264 skipped a picture.")
                        n++
                        if (n % 15 == 0L && total > 0) onProgress((0.97f * n / total).coerceAtMost(0.97f))
                    }
                }
            }
            val code = pipe.waitFor()
            ensureActive()
            if (code != 0) throw ExportException(explain(pipe.errorText))
        }
        // Into the MP4 as they are (no second encoding).
        val mux = runner.run(listOf(ffmpeg.ffmpeg.path, "-hide_banner", "-nostdin", "-v", "error",
            // "-r" before the input: ignore the stream's own timing (it counts in half pictures) and
            // give every picture exactly 1/fps.
            "-r", "${s.fps}", "-f", "h264", "-i", "file:" + video.absolutePath, "-i", "file:" + audio.absolutePath,
            "-map", "0:v:0", "-map", "1:a:0", "-c", "copy", "-movflags", "+faststart",
            "-metadata", "encoder=EditorCut Desktop (${app.editorcut.desktop.core.media.openh264.OpenH264Release.NOTICE})", "-y", "file:" + part.absolutePath), timeout = kotlin.time.Duration.parse("30m"))
        if (!mux.ok) throw ExportException(explain(mux.stderr))
    }


    companion object {
        private val tested = HashMap<Triple<String, Int, Int>, Boolean>()

        private fun secondsToSignedUs(s: Double): Long =
            if (s.isFinite()) (s * US_PER_SECOND).roundToLong().coerceIn(-3600 * US_PER_SECOND, 3600 * US_PER_SECOND) else 0L

        /** A short reason for the user (FFmpeg's own words for the details, without file paths). */
        /** FFmpeg readers that open other files named inside the file. */
        val LIST_FORMATS = setOf("hls", "applehttp", "concat", "dash", "ffmetadata", "sdp", "rtsp", "rtp", "tee")

        /** True for playlists and lists of other files ([LIST_FORMATS]). */
        fun isListFormat(info: app.editorcut.desktop.core.media.probe.MediaInfo): Boolean =
            info.container.split(',').any { it.trim() in LIST_FORMATS }

        /** Deletes export leftovers (from a crash or a killed app) older than a day. */
        fun cleanLeftovers() {
            val tmp = File(System.getProperty("java.io.tmpdir") ?: return)
            val old = System.currentTimeMillis() - 24L * 3600_000
            tmp.listFiles { f -> (f.name.startsWith("editorcut-export") || f.name.startsWith("ec-openh264-")) && f.lastModified() < old }
                ?.forEach { runCatching { if (it.isDirectory) it.deleteRecursively() else it.delete() } }
        }

        fun explain(errors: String, what: String = "video"): String {
            val last = errors.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.lastOrNull().orEmpty()
            val clean = last
                .replace(Regex("""'[^']*'|"[^"]*"|file:.*$"""), "…")                  // quoted names, file: to the end
                .replace(Regex("""\\\\\S*|[A-Za-z]:[\\/]\S*|/\S*/\S*"""), "…") // UNC, drive and POSIX paths
                .take(200)
            return when {
                errors.contains("No space left", ignoreCase = true) -> "The disk is full."
                errors.contains("Permission denied", ignoreCase = true) -> "The $what could not be saved there (no permission)."
                clean.isEmpty() -> "The $what could not be made."
                else -> "The $what could not be made ($clean)."
            }
        }
    }
}

/** Runs an FFmpeg command that has `-progress pipe:1`, reporting 0..1 of [totalUs]; stops FFmpeg when cancelled. */
internal suspend fun runWithProgress(command: List<String>, totalUs: Long, what: String = "video", onProgress: (Float) -> Unit) = FfmpegPipe.running(command) { pipe ->
        val reader = java.io.BufferedReader(java.io.InputStreamReader(object : java.io.InputStream() {
            override fun read(): Int { val b = ByteArray(1); return if (pipe.read(b, 0, 1) <= 0) -1 else b[0].toInt() and 0xFF }
            override fun read(b: ByteArray, off: Int, len: Int): Int = pipe.read(b, off, len)
        }, Charsets.UTF_8))
        while (true) {
            val l = reader.readLine() ?: break
            ensureActive()
            if (l.length > 200) continue
            if (l.startsWith("out_time_us=")) {
                val us = l.substringAfter('=').toLongOrNull() ?: continue
                if (totalUs > 0) onProgress((us.toFloat() / totalUs).coerceIn(0f, 0.999f))
            }
        }
        val code = pipe.waitFor()
        ensureActive()
        if (code != 0) throw ExportException(VideoExporter.explain(pipe.errorText, what))
}

/** A hidden file next to [out] that the result is written to first (so a stop never leaves half a file). */
internal fun partFileFor(out: File, extension: String): File =
    File(out.absoluteFile.parentFile, ".${out.nameWithoutExtension.take(150)}.part-${System.nanoTime()}.$extension")

/** Moves the finished [part] over [out] (atomically where the disk allows). */
internal suspend fun moveIntoPlace(part: File, out: File, failMessage: String, replace: Boolean = true) = withContext(Dispatchers.IO) {
    if (!part.isFile || part.length() == 0L) throw ExportException(failMessage)
    if (!replace) {
        Files.move(part.toPath(), out.toPath()) // fails if a file of that name appeared meanwhile
        return@withContext
    }
    try {
        Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } catch (e: AtomicMoveNotSupportedException) {
        Files.move(part.toPath(), out.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }
}

/** Deletes a left-over part file; a stopped FFmpeg may hold it for a moment on Windows. */
internal fun deletePart(part: File) {
    repeat(20) { if (part.exists() && !part.delete()) Thread.sleep(100) }
}

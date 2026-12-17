package app.editorcut.desktop.core.video

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToLong

/** Times are whole microseconds (1 second = 1_000_000). */
const val US_PER_SECOND = 1_000_000L

/** Shape of the finished video. [Auto] follows the first clip. */
@Serializable
enum class Aspect(val label: String, val w: Int, val h: Int) {
    Auto("Auto", 0, 0),
    Wide("16:9", 16, 9),
    Tall("9:16", 9, 16),
    Square("1:1", 1, 1),
    Portrait("4:5", 4, 5)
}

@Serializable
enum class ClipKind { Video, Photo }

/**
 * One piece of the main track: a stretch ([inUs]..[outUs]) of a video file, or a photo shown for
 * [durationUs]. Width and height are as the clip is meant to be seen (phone rotation applied).
 */
@Serializable
data class Clip(
    val id: Long,
    val path: String,
    val kind: ClipKind,
    /** Length of the whole source file (for photos: the longest a photo may be shown). */
    val sourceDurationUs: Long,
    val inUs: Long,
    val outUs: Long,
    val width: Int,
    val height: Int,
    val hasAudio: Boolean,
    val fps: Double? = null,
    val volume: Float = 1f,
    val muted: Boolean = false
) {
    val durationUs: Long get() = outUs - inUs
    val name: String get() = path.substringAfterLast('/').substringAfterLast('\\')
    /** True if this clip adds sound to the video. */
    val audible: Boolean get() = kind == ClipKind.Video && hasAudio && !muted && volume > 0f
}

/** The video being edited: one main track of clips played one after another. */
@Serializable
data class VideoProject(
    val clips: List<Clip> = emptyList(),
    val aspect: Aspect = Aspect.Auto,
    val nextId: Long = 1
) {
    val durationUs: Long get() = clips.sumOf { it.durationUs }

    fun clip(id: Long?): Clip? = if (id == null) null else clips.firstOrNull { it.id == id }

    fun indexOf(id: Long): Int = clips.indexOfFirst { it.id == id }

    /** Where clip [index] starts on the timeline. */
    fun startOf(index: Int): Long {
        var t = 0L
        for (i in 0 until index.coerceIn(0, clips.size)) t += clips[i].durationUs
        return t
    }

    /** The clip playing at timeline time [t] and how far into that clip; the last clip for t = end. */
    fun at(t: Long): Pair<Int, Long>? {
        if (clips.isEmpty()) return null
        var start = 0L
        for ((i, c) in clips.withIndex()) {
            if (t < start + c.durationUs) return i to (max(0L, t - start))
            start += c.durationUs
        }
        val last = clips.lastIndex
        return last to clips[last].durationUs
    }

    /** Size of the finished picture for an [Aspect] (Auto: the first clip, else 16:9). Even numbers. */
    fun frameSize(longSide: Int = 1920): Pair<Int, Int> {
        val (w, h) = when {
            aspect != Aspect.Auto -> aspect.w to aspect.h
            clips.isNotEmpty() && clips[0].width > 0 && clips[0].height > 0 -> clips[0].width to clips[0].height
            else -> 16 to 9
        }
        return if (w >= h) even(longSide) to even((longSide.toLong() * h / w).toInt())
        else even((longSide.toLong() * w / h).toInt()) to even(longSide)
    }

    private fun even(v: Int) = max(2, v / 2 * 2)
}

/** Editing rules. Every function returns a new project and never makes an invalid one. */
object Timeline {
    /** Shortest clip that can be made by trimming or splitting. */
    const val MIN_CLIP_US = 100_000L
    /** How long a photo is shown when it is added. */
    const val PHOTO_US = 3 * US_PER_SECOND
    /** The longest a photo can be shown. */
    const val MAX_PHOTO_US = 10 * 60 * US_PER_SECOND
    /** Most clips on the track. */
    const val MAX_CLIPS = 500

    /** Adds clips (ids are given here) at [index] (default: the end). */
    fun add(p: VideoProject, newClips: List<Clip>, index: Int = p.clips.size): VideoProject {
        val room = MAX_CLIPS - p.clips.size
        if (room <= 0) return p
        var next = p.nextId
        val added = newClips.take(room).map { it.copy(id = next++) }.map(::sanitized).filter { it.durationUs >= MIN_CLIP_US }
        val at = index.coerceIn(0, p.clips.size)
        return p.copy(clips = p.clips.take(at) + added + p.clips.drop(at), nextId = next)
    }

    /** Sets where clip [id] starts and ends inside its file. */
    fun trim(p: VideoProject, id: Long, inUs: Long, outUs: Long): VideoProject = update(p, id) { c ->
        val limit = if (c.kind == ClipKind.Photo) MAX_PHOTO_US else c.sourceDurationUs
        val i = inUs.coerceIn(0L, max(0L, limit - MIN_CLIP_US))
        val o = outUs.coerceIn(i + MIN_CLIP_US, limit)
        c.copy(inUs = i, outUs = o)
    }

    /** Sets how long a photo is shown. */
    fun setPhotoDuration(p: VideoProject, id: Long, us: Long): VideoProject = update(p, id) { c ->
        if (c.kind != ClipKind.Photo) c else c.copy(inUs = 0, outUs = us.coerceIn(MIN_CLIP_US, MAX_PHOTO_US))
    }

    /** Cuts the clip under timeline time [t] in two. Unchanged if [t] is too close to a cut. */
    fun split(p: VideoProject, t: Long): VideoProject {
        val (i, offset) = p.at(t) ?: return p
        val c = p.clips[i]
        if (offset < MIN_CLIP_US || c.durationUs - offset < MIN_CLIP_US) return p
        val cut = c.inUs + offset
        val first = c.copy(outUs = cut)
        val second = c.copy(id = p.nextId, inUs = if (c.kind == ClipKind.Photo) 0 else cut, outUs = if (c.kind == ClipKind.Photo) c.durationUs - offset else c.outUs)
        val clips = p.clips.toMutableList()
        clips[i] = first
        clips.add(i + 1, second)
        return p.copy(clips = clips, nextId = p.nextId + 1)
    }

    fun remove(p: VideoProject, id: Long): VideoProject = p.copy(clips = p.clips.filterNot { it.id == id })

    /** Moves clip [id] so it ends up at position [to]. */
    fun move(p: VideoProject, id: Long, to: Int): VideoProject {
        val from = p.indexOf(id)
        if (from < 0) return p
        val list = p.clips.toMutableList()
        val c = list.removeAt(from)
        list.add(to.coerceIn(0, list.size), c)
        return p.copy(clips = list)
    }

    /** Copy of clip [id] placed right after it. */
    fun duplicate(p: VideoProject, id: Long): VideoProject {
        val i = p.indexOf(id)
        if (i < 0 || p.clips.size >= MAX_CLIPS) return p
        val list = p.clips.toMutableList()
        list.add(i + 1, p.clips[i].copy(id = p.nextId))
        return p.copy(clips = list, nextId = p.nextId + 1)
    }

    fun setVolume(p: VideoProject, id: Long, volume: Float): VideoProject =
        update(p, id) { it.copy(volume = if (volume.isFinite()) volume.coerceIn(0f, 2f) else 1f) }

    fun setMuted(p: VideoProject, id: Long, muted: Boolean): VideoProject = update(p, id) { it.copy(muted = muted) }

    fun setAspect(p: VideoProject, aspect: Aspect): VideoProject = p.copy(aspect = aspect)

    /** Snaps [t] to the nearest clip edge within [within] (for the playhead and split). */
    fun snap(p: VideoProject, t: Long, within: Long): Long {
        var best = t
        var bestD = within + 1
        var edge = 0L
        for (c in p.clips + null) {
            val d = kotlin.math.abs(edge - t)
            if (d <= within && d < bestD) { best = edge; bestD = d }
            if (c != null) edge += c.durationUs
        }
        return best
    }

    /** Highest clip id; ids past it are given again from 1 (they never come near it in use). */
    private const val MAX_ID = Long.MAX_VALUE / 4

    /** A project read from a file or another app made safe: bad numbers fixed, bad clips dropped. */
    fun sanitized(p: VideoProject): VideoProject {
        val clips = p.clips.take(MAX_CLIPS).map(::sanitized).filter { it.durationUs >= MIN_CLIP_US && it.path.isNotBlank() }
        val ids = HashSet<Long>()
        val tooBig = p.nextId !in 1..MAX_ID || clips.any { it.id !in 1..MAX_ID }
        var next = if (tooBig) 1L else max(p.nextId, (clips.maxOfOrNull { it.id } ?: 0L) + 1)
        val unique = clips.map { c ->
            if (!tooBig && ids.add(c.id)) c else c.copy(id = next++).also { ids.add(it.id) }
        }
        return p.copy(clips = unique, nextId = next)
    }

    /**
     * For projects opened from a file (someone else may have made it): also drops clips whose path
     * is not a plain local file name, e.g. network shares ("\\server\x" would make Windows send
     * the user's login to that server), device names or relative paths. Whether each file exists is
     * checked when the project is opened.
     */
    fun sanitizedFromFile(p: VideoProject): VideoProject =
        sanitized(p.copy(clips = p.clips.take(MAX_CLIPS).filter { isSafeLocalPath(it.path) }))

    fun isSafeLocalPath(path: String): Boolean {
        if (path.isBlank() || path.length > 4096 || path.any { it < ' ' }) return false
        val p = path.replace('/', '\\')
        if (p.startsWith("\\\\")) return false // \\server\share, \\?\ and \\.\ device paths
        val f = java.io.File(path)
        if (!f.isAbsolute) return false
        val base = f.name.substringBefore('.').uppercase()
        if (base in WINDOWS_DEVICES) return false
        return true
    }

    private val WINDOWS_DEVICES = setOf("CON", "PRN", "AUX", "NUL", "CONIN$", "CONOUT$") +
        (1..9).flatMap { listOf("COM$it", "LPT$it") }

    fun sanitized(c: Clip): Clip {
        val src = if (c.kind == ClipKind.Photo) MAX_PHOTO_US else c.sourceDurationUs.coerceIn(0L, 48 * 3600 * US_PER_SECOND)
        // A photo always starts at 0; only its length counts.
        val i = if (c.kind == ClipKind.Photo) 0L else c.inUs.coerceIn(0L, src)
        val o = if (c.kind == ClipKind.Photo) (c.outUs - c.inUs).coerceIn(0L, src) else c.outUs.coerceIn(i, src)
        return c.copy(
            sourceDurationUs = src, inUs = i, outUs = o,
            width = c.width.coerceIn(0, 16384), height = c.height.coerceIn(0, 16384),
            fps = c.fps?.takeIf { it.isFinite() && it > 0 && it <= 1000 },
            volume = if (c.volume.isFinite()) c.volume.coerceIn(0f, 2f) else 1f
        )
    }

    private fun update(p: VideoProject, id: Long, change: (Clip) -> Clip): VideoProject {
        val i = p.indexOf(id)
        if (i < 0) return p
        val list = p.clips.toMutableList()
        list[i] = sanitized(change(list[i]))
        return p.copy(clips = list)
    }
}

/** "1:05.3" style time for the screen. */
fun formatTime(us: Long, tenths: Boolean = true): String {
    val total = max(0L, us)
    val s = total / US_PER_SECOND
    val h = s / 3600
    val m = (s / 60) % 60
    val sec = s % 60
    val base = if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    return if (tenths) base + ".%d".format((total % US_PER_SECOND) / 100_000) else base
}

/** Seconds (possibly fractional) to microseconds. */
fun secondsToUs(s: Double): Long = if (s.isFinite() && s > 0) min(s * US_PER_SECOND, Long.MAX_VALUE / 4.0).roundToLong() else 0L

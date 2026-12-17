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

/** How one clip changes into the next. [xfade] is FFmpeg's name for it. */
@Serializable
enum class TransitionKind(val label: String, val xfade: String) {
    Fade("Fade", "fade"),
    Black("Through black", "fadeblack"),
    White("Through white", "fadewhite"),
    Wipe("Wipe", "wipeleft"),
    Slide("Slide", "slideleft"),
    Circle("Circle", "circleopen")
}

/** The change into a clip from the one before it. The two clips overlap for [durationUs]. */
@Serializable
data class Transition(val kind: TransitionKind = TransitionKind.Fade, val durationUs: Long = 500_000)

/**
 * Text shown over the video from [startUs] for [durationUs]. The look is the same as a photo text
 * layer (see [layer]); position is the centre as a fraction of the picture.
 */
@Serializable
data class VideoText(
    val id: Long,
    val text: String = "Your text",
    val startUs: Long = 0,
    val durationUs: Long = 3 * US_PER_SECOND,
    val font: String = app.editorcut.desktop.core.photo.LayerFonts.DEFAULT,
    val bold: Boolean = true,
    val italic: Boolean = false,
    /** ARGB. */
    val color: Int = 0xFFFFFFFF.toInt(),
    val align: app.editorcut.desktop.core.photo.TextAlign = app.editorcut.desktop.core.photo.TextAlign.Center,
    val outline: Boolean = false,
    val outlineColor: Int = 0xFF000000.toInt(),
    val shadow: Boolean = true,
    val x: Float = 0.5f,
    val y: Float = 0.8f,
    val scale: Float = 1f,
    /** Fade in and out, each this long (0 = none). */
    val fadeUs: Long = 0
) {
    val endUs: Long get() = startUs + durationUs

    /** The photo editor's text layer with this look (so both draw text the same way). */
    fun layer() = app.editorcut.desktop.core.photo.TextLayer(
        id = id, text = text, font = font, bold = bold, italic = italic, color = color, align = align,
        outline = outline, outlineColor = outlineColor, shadow = shadow, x = x, y = y, scale = scale
    )

    /** How visible the text is at timeline time [t] (0..1), with its fades. */
    fun alphaAt(t: Long): Float {
        if (t < startUs || t >= endUs) return 0f
        val f = fadeUs.coerceAtMost(durationUs / 2)
        if (f <= 0) return 1f
        return minOf(1f, (t - startUs).toFloat() / f, (endUs - t).toFloat() / f).coerceIn(0f, 1f)
    }
}

/** A piece of music (or any sound file) placed on the music track at [startUs]. */
@Serializable
data class MusicItem(
    val id: Long,
    val path: String,
    val sourceDurationUs: Long,
    val startUs: Long = 0,
    val inUs: Long = 0,
    val outUs: Long = sourceDurationUs,
    val volume: Float = 1f,
    val fadeInUs: Long = 0,
    val fadeOutUs: Long = 0
) {
    val durationUs: Long get() = outUs - inUs
    val endUs: Long get() = startUs + durationUs
    val name: String get() = path.substringAfterLast('/').substringAfterLast('\\')

    /** Loudness at [t] into the piece (0..2): volume times the fades (straight lines). */
    fun gainAt(t: Long): Float {
        if (t < 0 || t >= durationUs) return 0f
        var g = volume
        if (fadeInUs > 0 && t < fadeInUs) g *= t.toFloat() / fadeInUs
        if (fadeOutUs > 0 && durationUs - t < fadeOutUs) g *= (durationUs - t).toFloat() / fadeOutUs
        return g
    }
}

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
    val muted: Boolean = false,
    /** The change from the clip before into this one (ignored on the first clip). */
    val transition: Transition? = null
) {
    val durationUs: Long get() = outUs - inUs
    val name: String get() = path.substringAfterLast('/').substringAfterLast('\\')
    /** True if this clip adds sound to the video. */
    val audible: Boolean get() = kind == ClipKind.Video && hasAudio && !muted && volume > 0f
}

/**
 * The video being edited: one main track of clips played one after another (overlapping during
 * transitions), texts on top and a music track.
 */
@Serializable
data class VideoProject(
    val clips: List<Clip> = emptyList(),
    val aspect: Aspect = Aspect.Auto,
    val nextId: Long = 1,
    val texts: List<VideoText> = emptyList(),
    val music: List<MusicItem> = emptyList()
) {
    // Where each clip starts; one more entry at the end = the length. Made once per project.
    @kotlinx.serialization.Transient
    private val starts: LongArray = LongArray(clips.size + 1).also { s ->
        for (i in clips.indices) {
            val next = s[i] + clips[i].durationUs
            s[i + 1] = if (i + 1 < clips.size) next - transitionUs(i + 1) else next
        }
    }

    /** Length of the main track (texts and music past it are cut off). */
    val durationUs: Long get() = starts[clips.size]

    fun clip(id: Long?): Clip? = if (id == null) null else clips.firstOrNull { it.id == id }

    fun indexOf(id: Long): Int = clips.indexOfFirst { it.id == id }

    /**
     * How long clip [index] and the one before it overlap: the transition's length, but at most half
     * of either clip and at most [Timeline.MAX_TRANSITION_US], so a clip never overlaps two others at once.
     */
    fun transitionUs(index: Int): Long {
        if (index <= 0 || index >= clips.size) return 0L
        val t = clips[index].transition ?: return 0L
        return minOf(t.durationUs, Timeline.MAX_TRANSITION_US, clips[index - 1].durationUs / 2, clips[index].durationUs / 2)
            .coerceAtLeast(0L).let { if (it < Timeline.MIN_TRANSITION_US) 0L else it }
    }

    /** Where clip [index] starts on the timeline (its transition in, if any, starts here). */
    fun startOf(index: Int): Long = starts[index.coerceIn(0, clips.size)]

    /** Where clip [index] ends on the timeline. */
    fun endOf(index: Int): Long = startOf(index) + (clips.getOrNull(index)?.durationUs ?: 0L)

    /**
     * The clip at timeline time [t] and how far into that clip; the last clip for t = end. During a
     * transition this is the clip coming in.
     */
    fun at(t: Long): Pair<Int, Long>? {
        if (clips.isEmpty()) return null
        if (t >= durationUs) return clips.lastIndex to clips.last().durationUs
        // Last clip that starts at or before t.
        var lo = 0
        var hi = clips.lastIndex
        while (lo < hi) {
            val mid = (lo + hi + 1) / 2
            if (starts[mid] <= t) lo = mid else hi = mid - 1
        }
        return lo to max(0L, t - starts[lo])
    }

    /** The finished picture's shape (Auto: the first clip, else 16:9). */
    companion object {
        /** Longest side may be at most this many times the shortest. */
        const val MAX_SHAPE_RATIO = 4
    }

    fun shape(): Pair<Int, Int> = when {
        aspect != Aspect.Auto -> aspect.w to aspect.h
        // Very long or tall pictures (panoramas) would make a frame no encoder accepts.
        clips.isNotEmpty() && clips[0].width > 0 && clips[0].height > 0 &&
            max(clips[0].width, clips[0].height) <= MAX_SHAPE_RATIO * min(clips[0].width, clips[0].height) -> clips[0].width to clips[0].height
        clips.isNotEmpty() && clips[0].width > 0 && clips[0].height > 0 -> if (clips[0].width >= clips[0].height) MAX_SHAPE_RATIO to 1 else 1 to MAX_SHAPE_RATIO
        else -> 16 to 9
    }

    /** Size of the finished picture with [longSide] as its longer side. Even numbers. */
    fun frameSize(longSide: Int = 1920): Pair<Int, Int> {
        val (w, h) = shape()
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
    const val MAX_TEXTS = 100
    const val MAX_MUSIC = 50
    const val MIN_TRANSITION_US = 100_000L
    const val MAX_TRANSITION_US = 3 * US_PER_SECOND
    /** Shortest text or music piece. */
    const val MIN_ITEM_US = 100_000L
    /** Latest point texts and music may start (they are cut off at the end of the video anyway). */
    const val MAX_TIME_US = 500 * 48 * 3600 * US_PER_SECOND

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
        val second = c.copy(id = p.nextId, inUs = if (c.kind == ClipKind.Photo) 0 else cut,
            outUs = if (c.kind == ClipKind.Photo) c.durationUs - offset else c.outUs, transition = null)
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
        list.add(i + 1, p.clips[i].copy(id = p.nextId, transition = null))
        return p.copy(clips = list, nextId = p.nextId + 1)
    }

    fun setVolume(p: VideoProject, id: Long, volume: Float): VideoProject =
        update(p, id) { it.copy(volume = if (volume.isFinite()) volume.coerceIn(0f, 2f) else 1f) }

    fun setMuted(p: VideoProject, id: Long, muted: Boolean): VideoProject = update(p, id) { it.copy(muted = muted) }

    fun setAspect(p: VideoProject, aspect: Aspect): VideoProject = p.copy(aspect = aspect)

    /** Sets (or with null removes) the transition into clip [id] from the clip before it. */
    fun setTransition(p: VideoProject, id: Long, t: Transition?): VideoProject =
        update(p, id) { it.copy(transition = t) }

    /** Puts the same transition between every pair of clips (null removes them all). */
    fun setAllTransitions(p: VideoProject, t: Transition?): VideoProject =
        p.copy(clips = p.clips.mapIndexed { i, c -> sanitized(c.copy(transition = if (i == 0) null else t)) })

    // ---------------------------------------------------------------- texts

    /** Adds a text at [at]; returns the project and the new text's id. */
    fun addText(p: VideoProject, at: Long, text: String = "Your text"): Pair<VideoProject, Long> {
        if (p.texts.size >= MAX_TEXTS) return p to -1L
        val id = p.nextId
        val end = p.durationUs
        val start = if (end > MIN_ITEM_US) at.coerceIn(0, end - MIN_ITEM_US) else 0
        val dur = (3 * US_PER_SECOND).coerceAtMost(max(MIN_ITEM_US, end - start))
        val t = sanitized(VideoText(id, text = text, startUs = start, durationUs = dur))
        return p.copy(texts = p.texts + t, nextId = id + 1) to id
    }

    fun updateText(p: VideoProject, id: Long, change: (VideoText) -> VideoText): VideoProject =
        p.copy(texts = p.texts.map { if (it.id == id) sanitized(change(it)) else it })

    fun removeText(p: VideoProject, id: Long): VideoProject = p.copy(texts = p.texts.filterNot { it.id == id })

    // ---------------------------------------------------------------- music

    /** Adds sound files to the music track, one after another from [at]. */
    fun addMusic(p: VideoProject, items: List<MusicItem>, at: Long): VideoProject {
        val room = MAX_MUSIC - p.music.size
        if (room <= 0) return p
        var next = p.nextId
        var t = at.coerceAtLeast(0)
        val added = items.take(room).mapNotNull { m ->
            sanitized(m.copy(id = next++, startUs = t)).takeIf { it.durationUs >= MIN_ITEM_US }?.also { t = it.endUs }
        }
        return p.copy(music = p.music + added, nextId = next)
    }

    fun updateMusic(p: VideoProject, id: Long, change: (MusicItem) -> MusicItem): VideoProject =
        p.copy(music = p.music.map { if (it.id == id) sanitized(change(it)) else it })

    fun removeMusic(p: VideoProject, id: Long): VideoProject = p.copy(music = p.music.filterNot { it.id == id })

    /** Snaps [t] to the nearest clip edge within [within] (for the playhead and split). */
    fun snap(p: VideoProject, t: Long, within: Long): Long {
        var best = t
        var bestD = within + 1
        for (i in 0..p.clips.size) {
            val edge = p.startOf(i)
            val d = kotlin.math.abs(edge - t)
            if (d <= within && d < bestD) { best = edge; bestD = d }
        }
        return best
    }

    /** Highest clip id; ids past it are given again from 1 (they never come near it in use). */
    private const val MAX_ID = Long.MAX_VALUE / 4

    /** A project read from a file or another app made safe: bad numbers fixed, bad clips dropped. */
    fun sanitized(p: VideoProject): VideoProject {
        val clips = p.clips.take(MAX_CLIPS).map(::sanitized).filter { it.durationUs >= MIN_CLIP_US && it.path.isNotBlank() }
            .mapIndexed { i, c -> if (i == 0 && c.transition != null) c.copy(transition = null) else c }
        val texts = p.texts.take(MAX_TEXTS).map(::sanitized)
        val music = p.music.take(MAX_MUSIC).map(::sanitized).filter { it.durationUs >= MIN_ITEM_US && it.path.isNotBlank() }
        // Ids are unique across clips, texts and music.
        val ids = HashSet<Long>()
        val all = clips.map { it.id } + texts.map { it.id } + music.map { it.id }
        val tooBig = p.nextId !in 1..MAX_ID || all.any { it !in 1..MAX_ID }
        var next = if (tooBig) 1L else max(p.nextId, (all.maxOrNull() ?: 0L) + 1)
        fun fresh(id: Long): Long = if (!tooBig && ids.add(id)) id else next++.also { ids.add(it) }
        return p.copy(
            clips = clips.map { c -> fresh(c.id).let { if (it == c.id) c else c.copy(id = it) } },
            texts = texts.map { t -> fresh(t.id).let { if (it == t.id) t else t.copy(id = it) } },
            music = music.map { m -> fresh(m.id).let { if (it == m.id) m else m.copy(id = it) } },
            nextId = next
        )
    }

    fun sanitized(t: VideoText): VideoText {
        fun f(v: Float, d: Float, lo: Float, hi: Float) = if (v.isFinite()) v.coerceIn(lo, hi) else d
        val l = t.layer().sanitized() as app.editorcut.desktop.core.photo.TextLayer
        val start = t.startUs.coerceIn(0L, MAX_TIME_US)
        val dur = t.durationUs.coerceIn(MIN_ITEM_US, MAX_TIME_US)
        return t.copy(
            text = l.text, x = l.x, y = l.y, scale = f(t.scale, 1f, app.editorcut.desktop.core.photo.Layers.MIN_SCALE, app.editorcut.desktop.core.photo.Layers.MAX_SCALE),
            font = t.font.take(200), startUs = start, durationUs = dur, fadeUs = t.fadeUs.coerceIn(0L, dur / 2)
        )
    }

    fun sanitized(m: MusicItem): MusicItem {
        val src = m.sourceDurationUs.coerceIn(0L, 48 * 3600 * US_PER_SECOND)
        val i = m.inUs.coerceIn(0L, src)
        val o = m.outUs.coerceIn(i, src)
        val d = o - i
        return m.copy(
            sourceDurationUs = src, inUs = i, outUs = o, startUs = m.startUs.coerceIn(0L, MAX_TIME_US),
            volume = if (m.volume.isFinite()) m.volume.coerceIn(0f, 2f) else 1f,
            fadeInUs = m.fadeInUs.coerceIn(0L, d), fadeOutUs = m.fadeOutUs.coerceIn(0L, d)
        )
    }

    /**
     * For projects opened from a file (someone else may have made it): also drops clips whose path
     * is not a plain local file name, e.g. network shares ("\\server\x" would make Windows send
     * the user's login to that server), device names or relative paths. Whether each file exists is
     * checked when the project is opened.
     */
    fun sanitizedFromFile(p: VideoProject): VideoProject = sanitized(p.copy(
        clips = p.clips.take(MAX_CLIPS).filter { isSafeLocalPath(it.path) },
        music = p.music.take(MAX_MUSIC).filter { isSafeLocalPath(it.path) }
    ))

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
            volume = if (c.volume.isFinite()) c.volume.coerceIn(0f, 2f) else 1f,
            transition = c.transition?.let { it.copy(durationUs = it.durationUs.coerceIn(MIN_TRANSITION_US, MAX_TRANSITION_US)) }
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

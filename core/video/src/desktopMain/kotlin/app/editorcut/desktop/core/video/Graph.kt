package app.editorcut.desktop.core.video

import app.editorcut.desktop.core.video.ClipDecoder.Companion.num
import app.editorcut.desktop.core.video.ClipDecoder.Companion.seconds

/** Pieces of FFmpeg filter graphs shared by the preview and the export, so both look the same. */
object Graph {
    /** Fits a picture inside [w] x [h] (black around it), [fps] per second, square pixels, BT.709 YUV. */
    fun fitChain(w: Int, h: Int, fps: Double): String =
        "fps=${num(fps)},scale=$w:$h:force_original_aspect_ratio=decrease:flags=bicubic:out_color_matrix=bt709:out_range=tv," +
            "pad=$w:$h:(ow-iw)/2:(oh-ih)/2:color=black,setsar=1,format=yuv420p"

    /** Cuts a stream to exactly [us] and starts its times at 0. */
    fun exactLength(us: Long): String = "trim=duration=${seconds(us)},setpts=PTS-STARTPTS"

    /**
     * A value written inside a filter graph: escaped for the filter option first, then for the graph,
     * as FFmpeg's documentation describes. Control characters are refused (never needed in a path).
     */
    fun escape(value: String): String {
        require(value.none { it < ' ' || it == '\u007f' }) { "Unusual characters in a file name" }
        val option = buildString { for (ch in value) { if (ch == '\\' || ch == '\'' || ch == ':') append('\\'); append(ch) } }
        return buildString { for (ch in option) { if (ch in "\\'[],;") append('\\'); append(ch) } }
    }
}

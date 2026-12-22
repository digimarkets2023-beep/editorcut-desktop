package app.editorcut.desktop.core.media.ffmpeg

import java.io.File

/**
 * How media files are handed to FFmpeg. Only readers of real media are allowed: playlists and
 * lists (HLS, DASH, concat...) name other files, and just opening one could read other files on
 * this computer or contact another computer on the network. FFmpeg looks at the content, not the
 * name, so checking the file extension would not be enough.
 */
object MediaInput {
    val READERS: String = listOf(
        // video
        "mov", "matroska", "webm", "avi", "asf", "flv", "live_flv", "mpegts", "mpeg", "mpegvideo", "m4v", "h261", "h263", "h264", "hevc", "vvc",
        "av1", "ivf", "obu", "vc1", "dv", "dnxhd", "dirac", "mxf", "nut", "wtv", "rm", "yuv4mpegpipe", "mjpeg", "gif", "apng",
        // sound
        "ogg", "mp3", "aac", "ac3", "eac3", "wav", "w64", "flac", "aiff", "amr", "amrnb", "amrwb", "caf", "au", "dts", "dtshd", "truehd", "mlp",
        "ape", "wv", "tta", "tak", "mpc", "mpc8", "dsf", "voc",
        // photos
        "image2", "gif_pipe", "bmp_pipe", "dds_pipe", "dpx_pipe", "exr_pipe", "hdr_pipe", "j2k_pipe", "jpeg_pipe", "jpeg_mpf", "jpegls_pipe",
        "jpegxl_pipe", "jpegxl_anim", "pam_pipe", "pbm_pipe", "pcx_pipe", "pgm_pipe", "ppm_pipe", "png_pipe", "psd_pipe", "qoi_pipe", "tiff_pipe",
        "webp_pipe", "webp_anim", "xbm_pipe"
    ).joinToString(",")

    /** Goes before every media input of ffmpeg and ffprobe. */
    val ALLOW: List<String> = listOf("-format_whitelist", READERS)

    /** "file:" makes sure a name like "-x.mp4" is read as a file, never as an option. */
    fun url(file: File): String = "file:" + file.absolutePath

    /** The arguments that open [file] as an input. */
    fun args(file: File): List<String> = ALLOW + listOf("-i", url(file))
}

package app.editorcut.desktop.core.media.probe

import app.editorcut.desktop.core.media.ffmpeg.FfmpegInstall
import app.editorcut.desktop.core.media.ffmpeg.MediaInput
import app.editorcut.desktop.core.media.process.ProcessRunner
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** What a media file contains, as reported by FFprobe. */
data class MediaInfo(
    val container: String,
    val durationSeconds: Double?,
    val sizeBytes: Long?,
    val video: List<VideoStream>,
    val audio: List<AudioStream>,
    /** When the file's first moment is (usually 0); "-ss" positions count from here. */
    val startSeconds: Double? = null,
    /** Text tags of the file and of its first sound (title, artist...), keys in lower case. */
    val tags: Map<String, String> = emptyMap()
) {
    val hasVideo: Boolean get() = video.isNotEmpty()
    val hasAudio: Boolean get() = audio.isNotEmpty()
}

data class VideoStream(
    val index: Int,
    val codec: String,
    val width: Int,
    val height: Int,
    /** Frames per second, or null for still images / unknown. */
    val fps: Double?,
    /** Clockwise rotation from the file's display matrix (phones store portrait video this way). */
    val rotationDegrees: Int,
    val durationSeconds: Double?
) {
    /** Width and height the way the video is meant to be shown (after rotation). */
    val displayWidth: Int get() = if (rotationDegrees % 180 != 0) height else width
    val displayHeight: Int get() = if (rotationDegrees % 180 != 0) width else height
}

data class AudioStream(
    val index: Int,
    val codec: String,
    val sampleRate: Int,
    val channels: Int,
    val durationSeconds: Double?
)

/** [notMedia]: a playlist or another kind of file that is never opened. */
class MediaProbeException(message: String, val notMedia: Boolean = false) : Exception(message)

class MediaProbe(
    private val install: FfmpegInstall,
    private val runner: ProcessRunner = ProcessRunner()
) {
    suspend fun probe(file: File): MediaInfo {
        if (!file.isFile) throw MediaProbeException("File not found: ${file.name}")
        val result = runner.run(
            listOf(
                install.ffprobe.path, "-hide_banner", "-v", "error",
                "-print_format", "json", "-show_format", "-show_streams"
            ) + MediaInput.ALLOW + MediaInput.url(file),
            timeout = 60.seconds
        )
        if (!result.ok && "not on whitelist" in result.stderr) throw MediaProbeException("This file cannot be used: ${file.name}", notMedia = true)
        if (!result.ok) throw MediaProbeException("Cannot read ${file.name}: ${result.stderr.lineSequence().firstOrNull().orEmpty()}")
        return parse(result.stdout)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        fun parse(ffprobeJson: String): MediaInfo {
            val raw = try {
                json.decodeFromString<RawProbe>(ffprobeJson)
            } catch (e: Exception) {
                throw MediaProbeException("Unexpected FFprobe output")
            }
            val format = raw.format
            return MediaInfo(
                container = format?.formatName.orEmpty(),
                durationSeconds = format?.duration?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 },
                sizeBytes = format?.size?.toLongOrNull(),
                startSeconds = format?.startTime?.toDoubleOrNull()?.takeIf { it.isFinite() && kotlin.math.abs(it) < 1e7 },
                // OGG, FLAC and Opus keep their tags on the sound stream, MP3 and MP4 on the file.
                tags = (textTags(raw.streams.firstOrNull { it.codecType == "audio" }?.tags) + textTags(format?.tags))
                    .entries.take(MAX_TAGS).associate { it.key to it.value },
                video = raw.streams.filter { it.codecType == "video" && (it.width ?: 0) > 0 }.map { s ->
                    VideoStream(
                        index = s.index,
                        codec = s.codecName.orEmpty(),
                        width = s.width ?: 0,
                        height = s.height ?: 0,
                        fps = parseRate(s.avgFrameRate) ?: parseRate(s.rFrameRate),
                        rotationDegrees = rotation(s),
                        durationSeconds = s.duration?.toDoubleOrNull()
                    )
                },
                audio = raw.streams.filter { it.codecType == "audio" }.map { s ->
                    AudioStream(
                        index = s.index,
                        codec = s.codecName.orEmpty(),
                        sampleRate = s.sampleRate?.toIntOrNull() ?: 0,
                        channels = s.channels ?: 0,
                        durationSeconds = s.duration?.toDoubleOrNull()
                    )
                }
            )
        }

        private const val MAX_TAGS = 100

        private fun textTags(o: kotlinx.serialization.json.JsonObject?): Map<String, String> =
            o.orEmpty().mapNotNull { (k, v) ->
                val s = (v as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { it.isString }?.content ?: return@mapNotNull null
                k.lowercase().take(64) to s.take(1000)
            }.toMap()

        /** "30000/1001" -> 29.97; "0/0" -> null. */
        fun parseRate(rate: String?): Double? {
            val parts = rate?.split('/') ?: return null
            val n = parts.getOrNull(0)?.toDoubleOrNull() ?: return null
            val d = parts.getOrNull(1)?.toDoubleOrNull() ?: 1.0
            if (n <= 0 || d <= 0) return null
            return n / d
        }

        /** FFprobe reports a counter-clockwise display-matrix rotation (e.g. -90); returns 0/90/180/270 clockwise. */
        private fun rotation(s: RawStream): Int {
            val r = s.sideData.firstNotNullOfOrNull { it.rotation } ?: (s.tags?.get("rotate") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()?.let { -it } ?: 0
            return Math.floorMod(-r, 360) / 90 * 90
        }
    }
}

@Serializable
private data class RawProbe(
    val streams: List<RawStream> = emptyList(),
    val format: RawFormat? = null
)

@Serializable
private data class RawStream(
    val index: Int = 0,
    @SerialName("codec_type") val codecType: String? = null,
    @SerialName("codec_name") val codecName: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    @SerialName("avg_frame_rate") val avgFrameRate: String? = null,
    @SerialName("r_frame_rate") val rFrameRate: String? = null,
    @SerialName("sample_rate") val sampleRate: String? = null,
    val channels: Int? = null,
    val duration: String? = null,
    val tags: kotlinx.serialization.json.JsonObject? = null,
    @SerialName("side_data_list") val sideData: List<RawSideData> = emptyList()
)

@Serializable
private data class RawSideData(val rotation: Int? = null)

@Serializable
private data class RawFormat(
    @SerialName("format_name") val formatName: String? = null,
    val duration: String? = null,
    val size: String? = null,
    @SerialName("start_time") val startTime: String? = null,
    val tags: kotlinx.serialization.json.JsonObject? = null
)

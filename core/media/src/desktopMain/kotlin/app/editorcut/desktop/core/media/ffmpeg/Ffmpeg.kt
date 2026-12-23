package app.editorcut.desktop.core.media.ffmpeg

import app.editorcut.desktop.core.media.Platform
import app.editorcut.desktop.core.media.process.ProcessRunner
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** Where the FFmpeg programs are. */
data class FfmpegInstall(val dir: File, val ffmpeg: File, val ffprobe: File) {
    val buildInfo: File get() = File(dir, "BUILDINFO.txt")
    val licensesDir: File get() = File(dir, "licenses")
}

object FfmpegLocator {
    /** System property / environment variable that points at a folder with ffmpeg + ffprobe (development, tests). */
    const val OVERRIDE_PROPERTY = "editorcut.ffmpeg.dir"
    const val OVERRIDE_ENV = "EDITORCUT_FFMPEG_DIR"

    /**
     * Finds the bundled programs in `<app resources>/ffmpeg` (the installed app and `gradlew :app:run`).
     * The override folder is only honoured when there is no app resources folder, i.e. in tests and
     * development, so an installed app never picks up FFmpeg from an environment variable.
     */
    fun locate(
        platform: Platform? = Platform.detect(),
        property: (String) -> String? = System::getProperty,
        env: (String) -> String? = System::getenv
    ): FfmpegInstall? {
        platform ?: return null
        val resources = property("compose.application.resources.dir")?.takeIf { it.isNotBlank() }
        val candidates = if (resources != null) listOf(File(resources, "ffmpeg").path)
        else listOfNotNull(property(OVERRIDE_PROPERTY), env(OVERRIDE_ENV))
        return candidates.asSequence()
            .filter { it.isNotBlank() }
            .map { File(it).absoluteFile }
            .mapNotNull { dir ->
                val ff = File(dir, "ffmpeg${platform.exeSuffix}")
                val fp = File(dir, "ffprobe${platform.exeSuffix}")
                if (ff.isFile && fp.isFile) FfmpegInstall(dir, ff, fp) else null
            }
            .firstOrNull()
    }
}

/** What the running FFmpeg says about itself. */
data class FfmpegBuild(
    val version: String,
    val configureFlags: List<String>,
    val licenseText: String
)

/** Outcome of the start-up check. Only a [Ready] FFmpeg is ever used. */
sealed interface FfmpegStatus {
    data class Ready(val install: FfmpegInstall, val build: FfmpegBuild) : FfmpegStatus
    data object Missing : FfmpegStatus
    data class Rejected(val reason: String) : FfmpegStatus
}

/**
 * Checks, every time the app starts, what the FFmpeg next to the app reports about itself: an LGPL
 * build without network access. This catches a wrong or broken build (e.g. a developer dropping a
 * GPL FFmpeg into the folder). It is not a defence against someone who can write into the app's
 * install folder: such a person could also change the app itself.
 */
class FfmpegChecker(private val runner: ProcessRunner = ProcessRunner()) {

    suspend fun check(install: FfmpegInstall?): FfmpegStatus {
        install ?: return FfmpegStatus.Missing
        return try {
            checkPrograms(install)
        } catch (e: java.io.IOException) { // not allowed to run, damaged, or for another system
            FfmpegStatus.Rejected("FFmpeg cannot be started: ${e.message}")
        }
    }

    private suspend fun checkPrograms(install: FfmpegInstall): FfmpegStatus {
        val version = runner.run(listOf(install.ffmpeg.path, "-hide_banner", "-version"), 30.seconds)
        val conf = runner.run(listOf(install.ffmpeg.path, "-hide_banner", "-buildconf"), 30.seconds)
        val lic = runner.run(listOf(install.ffmpeg.path, "-hide_banner", "-L"), 30.seconds)
        val probe = runner.run(listOf(install.ffprobe.path, "-hide_banner", "-version"), 30.seconds)
        if (!version.ok || !conf.ok || !lic.ok || !probe.ok) {
            return FfmpegStatus.Rejected("FFmpeg did not start (exit ${version.exitCode}).")
        }
        val build = FfmpegBuild(
            version = parseVersion(version.stdout),
            configureFlags = parseConfigure(conf.stdout),
            licenseText = lic.stdout.trim()
        )
        val problems = problems(build, version.stdout)
        return if (problems.isEmpty()) FfmpegStatus.Ready(install, build)
        else FfmpegStatus.Rejected(problems.joinToString("; "))
    }

    companion object {
        private val FORBIDDEN_FLAGS = setOf(
            "--enable-gpl", "--enable-nonfree", "--enable-version3", "--enable-libx264", "--enable-libx265",
            "--enable-libxvid", "--enable-libfdk-aac", "--enable-postproc", "--enable-network"
        )

        fun parseVersion(versionOutput: String): String =
            Regex("""ffmpeg version (\S+)""").find(versionOutput)?.groupValues?.get(1) ?: "unknown"

        /** `-buildconf` prints one flag per line after "configuration:". */
        fun parseConfigure(buildconf: String): List<String> =
            buildconf.lineSequence().map { it.trim() }.filter { it.startsWith("--") }.toList()

        fun problems(build: FfmpegBuild, versionOutput: String): List<String> = buildList {
            // FFmpeg wraps this text over several lines, so compare with all whitespace collapsed.
            val text = build.licenseText.replace(Regex("\\s+"), " ")
            val lgpl = text.contains("GNU Lesser General Public License") &&
                !text.contains("terms of the GNU General Public License")
            if (!lgpl) add("not an LGPL build")
            build.configureFlags.map { it.substringBefore('=') }.filter { it in FORBIDDEN_FLAGS }
                .forEach { add("built with $it") }
            if ("--disable-network" !in build.configureFlags) add("network access is not disabled")
            if (versionOutput.contains("libpostproc")) add("contains libpostproc (GPL)")
        }
    }
}

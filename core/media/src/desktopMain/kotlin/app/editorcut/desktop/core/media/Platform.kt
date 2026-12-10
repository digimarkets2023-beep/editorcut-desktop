package app.editorcut.desktop.core.media

/** The computer types we ship FFmpeg for. [id] matches the folder names used by tools/ffmpeg/build.sh. */
enum class Platform(val id: String, val exeSuffix: String) {
    WindowsX64("windows-x64", ".exe"),
    LinuxX64("linux-x64", ""),
    MacosArm64("macos-arm64", "");

    companion object {
        /** Null on a computer type we do not ship FFmpeg for (e.g. Linux on ARM, Intel Macs). */
        fun detect(
            osName: String = System.getProperty("os.name").orEmpty(),
            osArch: String = System.getProperty("os.arch").orEmpty()
        ): Platform? {
            val os = osName.lowercase()
            val arch = osArch.lowercase()
            val x64 = arch == "amd64" || arch == "x86_64"
            val arm64 = arch == "aarch64" || arch == "arm64"
            return when {
                os.startsWith("windows") && x64 -> WindowsX64
                os.startsWith("linux") && x64 -> LinuxX64
                os.startsWith("mac") && arm64 -> MacosArm64
                else -> null
            }
        }
    }
}

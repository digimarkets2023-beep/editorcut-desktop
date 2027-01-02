package app.editorcut.desktop.legal

import java.io.File

/** One open-source part of the app. [files]: its texts, below the app's resources folder. */
data class LegalPart(val name: String, val use: String, val licence: String, val credit: String, val files: List<String>)

/** Everything in the app that others made. Keep in step with docs/LICENSES.md and NOTICE. */
object LegalParts {
    /** The plain text: LICENSE itself carries our own copyright line, which is not true for libraries. */
    private const val APACHE = "legal/Apache-2.0.txt"

    private val everywhere = listOf(
        LegalPart("EditorCut Desktop", "This app", "Apache-2.0", "Copyright 2026 Sarthak Agiwal", listOf("legal/LICENSE", "legal/NOTICE")),
        LegalPart("FFmpeg", "Reads and writes video and sound (separate programs)", "LGPL-2.1 or later", "The FFmpeg developers",
            listOf("ffmpeg/licenses/ffmpeg-COPYING.LGPLv2.1", "ffmpeg/licenses/ffmpeg-LICENSE.md", "ffmpeg/BUILDINFO.txt")),
        LegalPart("LAME", "MP3 sound, inside FFmpeg", "LGPL-2.0 or later", "The LAME project", listOf("ffmpeg/licenses/lame-COPYING")),
        LegalPart("libvpx", "WebM video, inside FFmpeg", "BSD-3-Clause", "The WebM project authors", listOf("ffmpeg/licenses/libvpx-LICENSE", "ffmpeg/licenses/libvpx-PATENTS")),
        LegalPart("Opus", "Opus sound, inside FFmpeg", "BSD-3-Clause", "Xiph.Org, Skype and others", listOf("ffmpeg/licenses/opus-COPYING")),
        LegalPart("dav1d", "Reads AV1 video, inside FFmpeg", "BSD-2-Clause", "VideoLAN and dav1d authors", listOf("ffmpeg/licenses/dav1d-COPYING")),
        LegalPart("zlib, nv-codec-headers", "Inside FFmpeg", "Zlib, MIT", "Jean-loup Gailly and Mark Adler; NVIDIA and others",
            listOf("ffmpeg/licenses/zlib-LICENSE.txt", "ffmpeg/licenses/nv-codec-headers-LICENSE.txt")),
        LegalPart("Compiler runtime", "Inside FFmpeg on Windows", "GCC Runtime Library Exception, MinGW-w64 licences", "Free Software Foundation; MinGW-w64 project",
            listOf("ffmpeg/licenses/mingw-libgcc-COPYING.RUNTIME", "ffmpeg/licenses/mingw-winpthreads-COPYING",
                "ffmpeg/licenses/mingw-crt-COPYING.MinGW-w64-runtime.txt", "ffmpeg/licenses/mingw-crt-COPYING.MinGW-w64.txt")),
        LegalPart("Kotlin, coroutines, serialization, datetime, atomicfu", "Programming language and libraries", "Apache-2.0", "JetBrains s.r.o. and contributors", listOf(APACHE)),
        LegalPart("Compose Multiplatform, Material 3, AndroidX", "The app's screens", "Apache-2.0", "JetBrains s.r.o.; The Android Open Source Project", listOf(APACHE)),
        LegalPart("JetBrains annotations, JSpecify, jbr-api, poko", "Small helper libraries", "Apache-2.0", "JetBrains s.r.o.; The JSpecify Authors; Drew Hamilton", listOf(APACHE)),
        LegalPart("Material Icons", "Icons", "Apache-2.0", "Google LLC", listOf(APACHE)),
        LegalPart("Skia, Skiko", "Drawing (zlib is inside too)", "BSD-3-Clause, Apache-2.0", "Google LLC; JetBrains s.r.o.", listOf("legal/Skia-BSD-3-Clause.txt", APACHE)),
        LegalPart("FreeType, HarfBuzz, ICU", "Text, inside Skia", "FreeType License, MIT, Unicode-3.0", "The FreeType Project; HarfBuzz authors; Unicode, Inc.",
            listOf("legal/FreeType-FTL.txt", "legal/HarfBuzz-MIT.txt", "legal/ICU-LICENSE.txt")),
        LegalPart("libjpeg-turbo, libpng, libwebp, Wuffs, Expat", "Photo formats, inside Skia", "IJG and BSD, libpng-2.0, BSD-3-Clause, Apache-2.0, MIT",
            "Independent JPEG Group and others",
            listOf("legal/libjpeg-turbo-LICENSE.md", "legal/libpng-LICENSE.txt", "legal/libwebp-BSD-3-Clause.txt", "legal/Wuffs-LICENSE.txt", "legal/Expat-MIT.txt")),
        LegalPart("SPIRV-Cross, D3D12 Memory Allocator", "Drawing on the graphics card, inside Skia", "Apache-2.0, MIT", "The Khronos Group and Arm; Advanced Micro Devices, Inc.",
            listOf("legal/SPIRV-Cross-LICENSE.txt", "legal/D3D12MemoryAllocator-MIT.txt")),
        LegalPart("MaterialKolor", "Colour theme", "MIT", "Jordon de Hoog", listOf("legal/MaterialKolor-MIT.txt")),
        LegalPart("material-color-utilities", "Colour maths", "Apache-2.0", "Google LLC", listOf(APACHE)),
        LegalPart("colormath", "Colour maths", "MIT", "AJ Alt", listOf("legal/colormath-MIT.txt")),
        LegalPart("Inter", "The app's font", "SIL Open Font License 1.1", "The Inter Project Authors", listOf("legal/OFL-1.1.txt")),
        LegalPart("ONNX Runtime", "Runs the AI tools on this computer", "MIT", "Microsoft Corporation",
            listOf("legal/OnnxRuntime-LICENSE.txt", "legal/OnnxRuntime-ThirdPartyNotices.txt")),
        LegalPart("U²-Net, U²-Netp", "AI models: remove background", "Apache-2.0", "Xuebin Qin and others", listOf("legal/U-2-Net-Apache-2.0.txt")),
        LegalPart("MODNet", "AI model: portraits (only if you download it)", "Apache-2.0", "Zhanghan Ke and others", listOf("legal/MODNet-Apache-2.0.txt")),
        LegalPart("Real-ESRGAN", "AI models: upscale (only if you download them)", "BSD-3-Clause", "Xintao Wang", listOf("legal/Real-ESRGAN-BSD-3-Clause.txt")),
        LegalPart("FBCNN", "AI model: repair old photos (only if you download it)", "Apache-2.0", "Jiaxi Jiang and others", listOf("legal/FBCNN-Apache-2.0.txt")),
        LegalPart("NAFNet", "AI model: remove blur (only if you download it)", "MIT; parts Apache-2.0", "megvii-model; BasicSR authors", listOf("legal/NAFNet-LICENSE.txt")),
        LegalPart("Restormer", "AI model: remove rain (only if you download it)", "MIT", "Syed Waqas Zamir and contributors", listOf("legal/Restormer-MIT.txt")),
        LegalPart("DDColor", "AI model: add colour (only if you download it)", "Apache-2.0", "Xiaoyang Kang and others", listOf("legal/DDColor-Apache-2.0.txt")),
        LegalPart("LaMa", "AI model: fill the place of removed things (only if you download it)", "Apache-2.0", "Samsung Research", listOf("legal/LaMa-Apache-2.0.txt")),
        LegalPart("MobileSAM", "AI models: outlines of things (only if you download them)", "Apache-2.0; ONNX conversion MIT", "Chaoning Zhang and others; Meta; conversion by Acly", listOf("legal/MobileSAM-Apache-2.0.txt", "legal/NOTICE")),
        LegalPart("OWLv2", "AI model: finds things from words (only if you download it)", "Apache-2.0", "Google Research", listOf(APACHE, "legal/NOTICE")),
        LegalPart("CLIP word list", "Splits typed words for OWLv2", "MIT", "OpenAI", listOf("legal/CLIP-MIT.txt")),
        LegalPart("Java Native Access, libffi", "Talks to system libraries", "Apache-2.0, MIT", "Timothy Wall and contributors; Anthony Green, Red Hat and others",
            listOf(APACHE, "legal/libffi-MIT.txt")),
        LegalPart("Apache Commons Compress, IO, Lang, Codec", "Unpacks the OpenH264 download", "Apache-2.0", "The Apache Software Foundation", listOf(APACHE, "legal/NOTICE")),
        LegalPart("Apache PDFBox, FontBox, Commons Logging", "Changes and writes PDF files", "Apache-2.0; parts BSD and SIL OFL 1.1", "The Apache Software Foundation and others",
            listOf("legal/PDFBox-LICENSE.txt", "legal/FontBox-LICENSE.txt", "legal/NOTICE")),
        LegalPart("PDFium", "Shows PDF pages", "BSD-3-Clause and Apache-2.0", "The PDFium Authors; built by Benoit Blanchon (MIT)", listOf("pdfium/licenses/pdfium.txt", "pdfium/LICENSE")),
        LegalPart("Parts inside PDFium", "Fonts, pictures and text helpers", "BSD, MIT, Apache-2.0, FreeType, IJG, Unicode, Zlib, Boost", "Their authors, named in the texts",
            listOf("abseil", "agg23", "brotli", "dragonbox-Apache2-LLVM", "dragonbox-Boost", "fast_float", "freetype", "harfbuzz", "highway", "icu", "lcms", "libopenjpeg", "libyuv", "llvm-libc", "simdutf", "zlib")
                .map { "pdfium/licenses/$it.txt" } + listOf("pdfium/licenses/libjpeg_turbo.ijg", "pdfium/licenses/libjpeg_turbo.md", "pdfium/licenses/rust-library.html")),
        LegalPart("OpenH264", "Backup H.264 encoder (only if you download it)", "Cisco binary licence (BSD-2-Clause)", "Cisco Systems, Inc.", listOf("legal/OpenH264-BINARY_LICENSE.txt")),
        LegalPart("Java runtime (OpenJDK, Eclipse Temurin)", "Runs the app", "GPLv2 with Classpath Exception", "Oracle and OpenJDK contributors; Eclipse Adoptium", listOf(JAVA))
    )

    /** The parts in this system's build. */
    val all: List<LegalPart> = forSystem(System.getProperty("os.name"))

    /** Compiler runtime texts exist only on Windows; Macs have no NVIDIA encoder part. */
    internal fun forSystem(os: String): List<LegalPart> = everywhere.map { p ->
        p.copy(files = p.files.filter { f -> ("mingw-" !in f || os.startsWith("Windows")) && ("nv-codec" !in f || !os.startsWith("Mac")) })
    }.filter { it.files.isNotEmpty() }

    /** Stands for the Java runtime's own licence, which sits in its folder and not in ours. */
    const val JAVA = "java-runtime"

    fun resourcesDir(): File? = System.getProperty("compose.application.resources.dir")?.takeIf { it.isNotBlank() }?.let(::File)

    /** The text of [file] (one of [LegalPart.files]) as lines; null if this build does not have it. */
    fun read(file: String, resources: File? = resourcesDir(), javaHome: File = File(System.getProperty("java.home"))): List<String>? {
        val f = if (file == JAVA) listOf("LICENSE", "ASSEMBLY_EXCEPTION").map { File(javaHome, "legal/java.base/$it") }
        else listOf(File(resources ?: return null, file))
        val found = f.filter { it.isFile }
        if (found.isEmpty()) return null
        return runCatching { found.flatMap { f2 -> f2.readText().let { if (f2.extension == "html") plain(it) else it }.lines() + "" } }.getOrNull()
    }

    /** Words of a web page without its marks. */
    internal fun plain(html: String): String = html.replace(Regex("<[^>]*>"), "").replace(Regex("&#(\\d+);")) { it.groupValues[1].toIntOrNull()?.takeIf(Character::isValidCodePoint)?.let(Character::toString) ?: it.value }
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&").replace(Regex("\\n\\s*\\n\\s*\\n"), "\n\n")

    fun title(file: String) = if (file == JAVA) "GPLv2 with Classpath Exception" else file.substringAfterLast('/')
}

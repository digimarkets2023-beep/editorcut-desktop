# Third-party licences

Every library, native program, font and AI model in EditorCut Desktop, with its licence.
Add a row **before** adding anything (rules: [CONTRIBUTING.md](../CONTRIBUTING.md)).
The licence gate (`./gradlew checkLicense`) checks all Maven libraries automatically against
`config/allowed-licenses.json`; the full generated list is in
`app/build/reports/dependency-license/dependency-licenses.md` after a build.

## Libraries shipped in the app

| Library | Used for | Licence | Added |
|---|---|---|---|
| Kotlin standard library, kotlinx.coroutines (+ swing), kotlinx.serialization-core, kotlinx.datetime, atomicfu | Language, background work | Apache-2.0 | Stage 1 |
| Compose Multiplatform 1.13.0 (runtime, ui, foundation, animation, resources) | UI | Apache-2.0 | Stage 1 |
| Compose Material 3 1.13.0, Material icons core 1.7.3 | UI components, icons | Apache-2.0 | Stage 1 |
| AndroidX (JetBrains multiplatform builds): lifecycle, savedstate, navigationevent, collection, annotation, graphics-shapes, arch.core | Pulled in by Compose | Apache-2.0 | Stage 1 |
| Skiko / Skia | Drawing | Apache-2.0 (Skiko), BSD-3-Clause (Skia) | Stage 1 |
| Inside Skia's native library: FreeType, libjpeg-turbo, ICU (+ icudtl.dat), HarfBuzz, libpng, zlib, Expat, libwebp, Wuffs, SPIRV-Cross, D3D12 Memory Allocator (Windows) | Fonts, image codecs (photo open/save from stage 3), text shaping | FTL, IJG/BSD-3, Unicode-3.0, MIT, libpng-2.0, Zlib, MIT, BSD-3, Apache-2.0/MIT, Apache-2.0, MIT — credited in NOTICE; full texts in `third_party/licenses/` (Skia, libjpeg-turbo, libpng, libwebp, HarfBuzz, Expat, Wuffs, FreeType; stage 3; full ICU 78 licence, SPIRV-Cross, D3D12MA: stage 11) | Stage 1, 3 |
| Material Icons path data (Google material-design-icons), copied into `EcIcons.kt` | Toolbar, layer-list, video player, timeline and video panel (music, transitions) icons not in the core set | Apache-2.0 | Stage 3, 5, 7, 8 |
| material-kolor 5.0.1 | Builds the colour scheme from the brand colour | MIT, Copyright (c) 2026 Jordon de Hoog (`legal/MaterialKolor-MIT.txt`) | Stage 1 |
| material-color-utilities 5.0.1 (MaterialKolor's port of Google's code) | Colour maths for material-kolor | Apache-2.0 (its POM wrongly says MIT; the code is Google's Apache-2.0 material-color-utilities) | Stage 1 |
| colormath 3.6.1 | Pulled in by material-kolor | MIT, Copyright 2021 AJ Alt (`legal/colormath-MIT.txt`) | Stage 1 |
| poko-annotations | Pulled in by material-kolor (annotations only) | Apache-2.0 | Stage 1 |
| JetBrains annotations, JSpecify, jbr-api | Annotations / runtime API | Apache-2.0 | Stage 1 |
| kotlinx.serialization-json 1.13.0 | Reading FFprobe output; video project data (stage 7) | Apache-2.0 | Stage 2 |
| JNA 5.19.1 | Loading Cisco's OpenH264 library and, from stage 8, encoding with it (`OpenH264Encoder`) | Dual Apache-2.0 / LGPL-2.1+; **used under Apache-2.0**. Its native `jnidispatch` includes libffi (MIT, text in `third_party/licenses/libffi-MIT.txt`) | Stage 2 |
| Apache Commons Compress 1.28.0 (+ commons-io 2.20.0, commons-lang3 3.18.0, commons-codec 1.19.0) | Unpacking Cisco's `.bz2` download | Apache-2.0 | Stage 2 |
| Apache PDFBox, FontBox, PDFBox-IO 3.0.8 (+ commons-logging) | Reads, changes and writes PDF files (`core:documents`) | Apache-2.0; parts BSD-3 (original PDFBox/FontBox, Adobe CMaps and glyph lists, TwelveMonkeys), its Liberation Sans font SIL OFL 1.1, CMYK profile CC0. Full texts: `legal/PDFBox-LICENSE.txt`, `legal/FontBox-LICENSE.txt` | 0.2 |

## Bundled runtime

| Component | Licence | Note |
|---|---|---|
| Java runtime (Eclipse Temurin 21, trimmed by jlink; from stage 3 also its ImageIO for TIFF/BMP/GIF, from stage 7 its Java Sound for preview sound) | GPLv2 with Classpath Exception | The Classpath Exception allows shipping it with apps under any licence. The duty to offer its source stays: each release carries the matching `OpenJDK21U-jdk-sources_*` archive; the JDK version is pinned in `build.yml`. On Windows it includes Microsoft's redistributable C++ runtime (`msvcp140`, `vcruntime140`, `ucrtbase`) |

## Fonts

| Font | Licence | Note |
|---|---|---|
| Inter (variable) | SIL OFL 1.1, Copyright 2016 The Inter Project Authors | Text in `third_party/licenses/OFL-1.1.txt`, credited in NOTICE |
| Fonts installed on the user's computer | Their own licences | Text layers can use them (and system fallback fonts for emoji and other scripts). They are only drawn into the user's picture, never bundled or redistributed, so no credit is needed |

## Build and test tools (not shipped)

| Tool | Licence |
|---|---|
| Gradle 9.7.1 + wrapper | Apache-2.0 |
| Kotlin Gradle plugin, Compose Gradle plugin | Apache-2.0 |
| jk1 dependency-license-report 3.1.6 | Apache-2.0 |
| Foojay toolchain resolver | Apache-2.0 |
| MSYS2 / GCC / nasm / meson / ninja (FFmpeg build only) | Build tools, not shipped. But on Windows the static libgcc (GCC Runtime Library Exception), winpthreads (MIT/BSD) and mingw-w64 runtime (ZPL/public domain/BSD-style) **are** inside ffmpeg.exe; their licence texts ship in `ffmpeg/licenses` |
| kotlin.test / JUnit | Apache-2.0 / EPL-2.0 (tests only) |
| WiX Toolset (downloaded by Compose to build .msi) | MS-RL (build tool only, not shipped) |

## Shipped with every installer

LICENSE, NOTICE and `third_party/licenses/*` are copied into the installed app's `legal` folder
(`app/build.gradle.kts`, task `collectLegalFiles`); the bundled Java runtime brings its own `legal/` folder.

## Native programs (bundled, separate programs)

Built by `tools/ffmpeg/build.sh`, details and rules in [FFMPEG.md](FFMPEG.md). Licence texts ship in
the installed app's `ffmpeg/licenses` folder; exact sources are published with each release.

| Component | Version | Licence |
|---|---|---|
| FFmpeg (`ffmpeg`, `ffprobe`), LGPL build | 9.1 | LGPL-2.1-or-later |
| libvpx (inside FFmpeg) | 1.17.0 | BSD-3-Clause + Google patent grant |
| Opus (inside FFmpeg) | 1.6.1 | BSD-3-Clause |
| LAME (inside FFmpeg) | 3.100 | LGPL-2.0-or-later |
| dav1d (inside FFmpeg) | 1.5.5 | BSD-2-Clause |
| zlib (inside FFmpeg) | 1.4 | Zlib |
| nv-codec-headers (inside FFmpeg) | 13.0.19.1 | MIT |

## Native library (bundled, loaded into the app)

| Component | Version | Licence |
|---|---|---|
| PDFium, shows PDF pages. Built without JavaScript (V8) and XFA by [bblanchon/pdfium-binaries](https://github.com/bblanchon/pdfium-binaries) (packaging: MIT) | chromium/8244, each archive pinned by SHA-256 in `core/documents/build.gradle.kts` | BSD-3-Clause and Apache-2.0 |
| Inside PDFium: Abseil, AGG 2.3, Brotli, dragonbox, fast_float, FreeType, HarfBuzz, Highway, ICU, Little CMS, libjpeg-turbo, OpenJPEG, libyuv, LLVM libc, simdutf, zlib, Rust standard library | as above | Apache-2.0, BSD, MIT, Boost, FTL, IJG, Unicode-3.0, Zlib. Texts ship in `pdfium/licenses` |

`rust-library.html` lists every package of the Rust library's source tree, also `rug` and `gmp-mpfr-sys` (LGPL-3.0). Those are only
used by Rust's own tests; checked on 2027-01-02 that the Windows library contains none of their code. The GPL lines in `icu.txt`
are about build scripts of ICU, which are not shipped.

Own code talks to PDFium through JNA (`Pdfium.kt`), so no third-party binding is used.

## Downloaded on request (never bundled)

| Component | Source | Licence | Check |
|---|---|---|---|
| Cisco OpenH264 2.7.0 binary | `https://ciscobinary.openh264.org/` | Cisco binary licence (BSD-2-Clause code; Cisco pays the H.264 patent fees for its own binaries) | SHA-256 of the download and of the library, pinned in `OpenH264Release`. Cisco's full licence text ships in `legal/OpenH264-BINARY_LICENSE.txt`. Export uses it only when the computer has no working H.264 encoder; it is called through JNA (written from `codec_api.h`), never linked into FFmpeg, and the exported file's `encoder` tag carries Cisco's notice |

## AI (stage 6)

| Component | Version / file | Licence | Notes |
|---|---|---|---|
| ONNX Runtime (Java, CPU) `com.microsoft.onnxruntime:onnxruntime` | 1.32.0 | MIT | Jar has natives for Windows, Linux, macOS. `legal/OnnxRuntime-LICENSE.txt` and `legal/OnnxRuntime-ThirdPartyNotices.txt` (from the v1.32.0 tag) |
| U²-Netp `u2netp.onnx` (4.6 MB) | **bundled**; fetched at build time, SHA-256 pinned in `core/ai/build.gradle.kts` | Apache-2.0 (xuebinqin/U-2-Net) | `legal/U-2-Net-Apache-2.0.txt` |
| U²-Net `u2net.onnx` (176 MB) | downloaded on request | Apache-2.0 | same |
| MODNet `modnet_portrait_matting.onnx` (26 MB) | downloaded on request | Apache-2.0 (ZHKKKe/MODNet) | `legal/MODNet-Apache-2.0.txt` |
| Real-ESRGAN: `RealESRGAN-x4v3.ort`, `RealESRGAN_x4plus.ort`, `RealESRGAN_x2plus.ort`, `RealESRGAN_x4plus_anime_6B.ort` | downloaded on request | BSD-3-Clause (xinntao/Real-ESRGAN) | `legal/Real-ESRGAN-BSD-3-Clause.txt` |
| FBCNN `fbcnn_color_fp16.onnx` (144 MB), repair | downloaded on request | Apache-2.0 (jiaxi-jiang/FBCNN) | `legal/FBCNN-Apache-2.0.txt` |
| NAFNet `deblurring_nafnet_2025may.onnx` (92 MB), unblur | downloaded on request | MIT, parts Apache-2.0 (megvii-research/NAFNet; file from OpenCV Zoo) | `legal/NAFNet-LICENSE.txt` |
| Restormer `restormer_deraining.onnx` (107 MB), rain | downloaded on request | MIT (swz30/Restormer) | `legal/Restormer-MIT.txt` |
| DDColor `ddcolor_paper_tiny.ort` (221 MB), colour | downloaded on request | Apache-2.0 (piddnad/DDColor) | `legal/DDColor-Apache-2.0.txt` |
| LaMa `LaMa_512.onnx` (208 MB), fill | downloaded on request | Apache-2.0 (advimman/lama) | `legal/LaMa-Apache-2.0.txt` |
| MobileSAM encoder + decoder (45 MB), outlines | downloaded on request | Apache-2.0 (ChaoningZhang/MobileSAM); ONNX conversion by Acly, MIT | `legal/MobileSAM-Apache-2.0.txt`; second source `huggingface.co/Acly/MobileSAM`, pinned commit |
| OWLv2 base patch16, quantised (163 MB), finds things from words | downloaded on request | Apache-2.0 (google-research/scenic) | `legal/Apache-2.0.txt`; second source `huggingface.co/onnx-community`, pinned commit |
| CLIP word list `clip_merges.txt` (0.5 MB) | **bundled** | MIT, Copyright (c) 2021 OpenAI | `legal/CLIP-MIT.txt` |

The planner, the word table (`words.tsv`) and the selection, fill and recolour code in `core/ai/.../edit/` are the owner's own
code, shared with the EditorCut Android app; here they are under this project's Apache-2.0 licence.

The model files are ONNX / ORT conversions (a modified form) of the original weights, published in
`https://huggingface.co/T8RIN/imagetoolbox-models` (pinned to commit `5dbccff1`). That collection
declares no licence of its own; a format conversion adds no rights, so the original authors'
licences above apply. EditorCut downloads its own identical copies first (GitHub release
`digimarkets2023-beep/editorcut` `models-v1`, same SHA-256), then that collection. The licences were
checked in the Android app's `docs/AI_MODEL_LICENCES.md`. The Real-ESRGAN `.ort` files were matched
to the official models by name, type and size; every official Real-ESRGAN weight is BSD-3-Clause. Every file is checked
by SHA-256 and exact size before it is used; a file that does not match is deleted. Pins live in
`core/ai/.../AiModels.kt`.
Planned list and rejected items: [PLAN.md, section 1.3](PLAN.md#13-libraries-and-licences).

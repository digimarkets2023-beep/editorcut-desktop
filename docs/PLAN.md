# EditorCut Desktop — Plan (Stage 0)

Status: **draft for the owner's review.** No app code has been written yet.
Date: 2026-12-10 · Repo: `D:\EditorCutDesktop` (its own git repo, separate from the Android app)

EditorCut Desktop is a free, open-source (Apache-2.0) photo, video and audio editor for Windows, macOS
and Linux. It works fully offline, needs no account and has no ads or tracking. It uses the same design
as the EditorCut Android app and can swap files and projects with the phone over home Wi-Fi.

What this repo must never contain (taken from the Android project's rules and the owner's brief):
`admob.properties`, `keystore.properties`, any `.jks`/`.keystore`/`.p12` file, any AdMob or publisher
ID, anything from `D:\VedioEditor\release`, and the Android `core:ads` module. The desktop app has no ads.

---

## 1. Technology

### 1.1 Main choices

| Area | Choice | Why |
|---|---|---|
| Language | Kotlin 2.x (JVM) | Same language as the Android app, so code can be shared later |
| UI | Compose Multiplatform for Desktop (JetBrains) | Same UI toolkit as Android; one design system for both |
| Drawing / image work | Skia through Skiko (comes with Compose Desktop) | Fast GPU drawing, decodes and encodes JPEG/PNG/WebP, SkSL shaders for filters |
| Video and audio | **FFmpeg, LGPL build only**, shipped as separate `ffmpeg` / `ffprobe` programs | Plays, cuts, joins and exports nearly every format; running it as a separate program keeps the LGPL boundary clean and a crash in a bad file cannot crash the editor |
| AI | ONNX Runtime (Java API), CPU first | Same runtime and same models as the Android app |
| Java runtime | JDK 21 LTS, bundled in the installer by `jpackage` (Eclipse Temurin or JetBrains Runtime) | Users do not need to install Java. Move to JDK 25 LTS once the toolchain supports it |
| Installers | Compose Desktop packaging: `.msi` (Windows), `.dmg` (macOS), `.deb` + `.rpm` (Linux); AppImage later | Standard installers per OS |
| Build | Gradle with version catalog, multi-module like the Android app | Familiar layout |

### 1.2 How video works without GPL parts

- **Preview:** `ffmpeg` decodes video at preview size and sends raw frames to the app through a pipe;
  the app draws them with Skia. Audio is decoded to PCM the same way and played with Java Sound.
  The audio clock drives the video, so they stay in sync. If this turns out too slow, stage 7 switches
  to calling FFmpeg's shared libraries directly (still LGPL-clean when the libraries are loaded at runtime).
- **Export:** the timeline is turned into one FFmpeg `filter_complex` (trim, speed, `xfade` transitions,
  overlays, `amix`/`afade` for audio). Text is drawn by Skia into transparent images and laid on top,
  so exported text looks exactly like the preview, and FFmpeg does not need fontconfig.
- **H.264 (MP4) encoding without x264** (x264 is GPL):
  1. The operating system's encoder: Media Foundation (`h264_mf`) on Windows, VideoToolbox on macOS,
     NVENC on Windows and Linux where the hardware has it. These handle 4K. (Stage 2 decision:
     VA-API / Quick Sync on Linux are left out for now, because VA-API would make FFmpeg need
     libva on every Linux computer. Revisit in 0.8.)
  2. Fallback: Cisco **OpenH264** (BSD-2). The user downloads Cisco's own binary in Settings,
     because Cisco pays the H.264 patent fees only for its own binaries. (Stage 2 decision: FFmpeg
     is not linked to it, so FFmpeg still starts without it. The export step calls it through
     JNA, see docs/FFMPEG.md.)
  - Audio: FFmpeg's built-in AAC encoder (LGPL). Not `fdk-aac` (non-free).
  - Also offered: WebM (VP9 via libvpx, BSD) and AV1 (SVT-AV1 or libaom, BSD).
  - Honest note: H.264/H.265/AAC are patent-encumbered formats. Using the OS encoders and Cisco's
    binary is the usual way open-source apps handle this. This is not legal advice.
- **Our FFmpeg build:** we build FFmpeg ourselves in GitHub Actions from a pinned source release with a
  script kept in this repo. Never `--enable-gpl`, never `--enable-nonfree`. CI fails the build if
  `ffmpeg -L` does not say "LGPL version 2.1 or later" or if the configure line contains a GPL flag.
  The About screen shows the FFmpeg version and configure line and links the exact source, as LGPL requires.

### 1.3 Libraries and licences

Every library is recorded in `docs/LICENSES.md` when it is added, and CI checks the dependency licences
on every build (Gradle dependency-license-report plugin; the build fails on GPL/AGPL/unknown).

**Planned (allowed):**

| Library | Used for | Licence |
|---|---|---|
| Kotlin stdlib, kotlinx.coroutines, kotlinx.serialization, kotlinx.datetime | Language, background work, project files | Apache-2.0 |
| Compose Multiplatform (+ Material 3, resources, navigation) | UI | Apache-2.0 |
| Skiko / Skia | Drawing, image decode/encode, shaders | Apache-2.0 / BSD-3 |
| Koin | Dependency injection (Hilt is Android-only) | Apache-2.0 |
| FileKit | Native open/save dialogs | MIT |
| TwelveMonkeys ImageIO | Read TIFF, PSD, BMP, ICO, more | BSD-3 |
| metadata-extractor | Read EXIF / XMP | Apache-2.0 |
| ONNX Runtime (Java) | AI inference | MIT |
| Ktor (server + client, CIO engine) | Phone link | Apache-2.0 |
| Bouncy Castle | Phone-link certificates | MIT-style (Bouncy Castle licence) |
| JmDNS | Find the phone on Wi-Fi | Apache-2.0 |
| ZXing core | Draw the pairing QR code | Apache-2.0 |
| kotlin-logging + SLF4J simple | Local log file only | Apache-2.0 / MIT |
| Material Symbols | Icons | Apache-2.0 |
| Inter, Manrope, Plus Jakarta Sans, Outfit fonts | Same fonts as the Android app | SIL OFL-1.1 (already accepted for the Android app) |
| JUnit 5, kotlin.test, Compose UI test | Tests only, never shipped | EPL-2.0 / Apache-2.0 |
| Java runtime bundled in the installer | Runs the app | GPLv2 **with Classpath Exception** — this exception exists exactly so apps of any licence can ship it; it does not make our code GPL |

**Native programs shipped next to the app (separate binaries):**

| Component | Licence | Notes |
|---|---|---|
| FFmpeg / FFprobe (our LGPL build) | LGPL-2.1+ | Source link, build script and configure line published |
| libvpx, libaom or SVT-AV1, dav1d, libwebp, libopus, libvorbis, zlib | BSD / BSD-like | Built into our FFmpeg |
| LAME (MP3) | LGPL-2.0 | Built into our FFmpeg as a shared part |
| OpenH264 | BSD-2 | Cisco's binary, downloaded by the user from Settings (never bundled) |

**AI models (same list and SHA-256 pins as the Android app):**

| Model | Feature | Weights licence |
|---|---|---|
| U²-Netp (bundled) | Remove background | Apache-2.0 |
| U²-Net, ISNet, MODNet (download) | Remove background, better quality | Apache-2.0 |
| BiRefNet swin-tiny, InSPyReNet (download) | Remove background, most detail | MIT |
| Real-ESRGAN x4plus / anime | Upscale ×2 / ×4 | BSD-3 |

The Android project's open item carries over: the DIS5K dataset terms (used to train ISNet, BiRefNet and
InSPyReNet) still need to be read by hand before those three are offered in a production release.

**Rejected (do not add):**

| Item | Reason |
|---|---|
| x264, x265, Xvid, `--enable-gpl` FFmpeg, libpostproc, vid.stab, rubberband, frei0r | GPL |
| fdk-aac, `--enable-nonfree` | Non-free |
| vlcj | GPL-3 |
| JavaCV / bytedeco FFmpeg presets | Ships its own FFmpeg build; we use one we can audit |
| Kdenlive, Shotcut, OpenShot, Olive, Open Video Editor code | GPL — may be read for ideas, never copied |
| BRIA RMBG-1.4 / 2.0, Depth Anything V2 Base/Large/Giant, Depth Anything 3 Large/Giant | Non-commercial (CC-BY-NC) |
| YOLO (Ultralytics) models | AGPL |
| CUDA runtime bundled in the installer | NVIDIA EULA, not open source; GPU support comes later via DirectML/CoreML |
| Any analytics, crash-reporting or ad SDK | Against the project's privacy promise |

---

## 2. What can be shared with the Android app

The Android project (`D:\VedioEditor`) was only read, not changed. I counted Android-only imports per file.

**Important for the owner:** this desktop repo is public. Any Android code that moves into a shared
module becomes public too, under Apache-2.0. The parts listed below are fine to publish (they are our own
code or ImageToolbox code, which is already Apache-2.0), but nothing will be copied until you say yes.
Copied ImageToolbox-derived files keep their copyright headers and the NOTICE credits T8RIN/ImageToolbox.

### 2.1 Pure Kotlin today — can move to a shared module (`shared:project`)

| Android file(s) | Module | What it is |
|---|---|---|
| `model/VideoProject.kt` (431 lines) | `core:media-engine` | The whole video project data model (clips, text, stickers, audio, transitions) |
| `timeline/TimelineEditor.kt`, `LayerEditors.kt`, `TextEditor.kt` | `core:media-engine` | Timeline editing rules: trim, split, move, layers |
| `engine/TextTiming.kt`, `EffectPlan.kt`, `Looks.kt`, `LivePreview.kt` | `core:media-engine` | Timing maths, effect planning, look presets, preview logic |
| `audio/AudioEdit.kt` | `core:media-engine` | Audio edit model |
| `ProjectCodec.kt` | `core:projects` | Project to/from JSON (kotlinx.serialization) — the key to opening phone projects on the PC |
| Most of `core:domain` (118 files; only 3 touch Android) | `core:domain` | Image formats, export profiles, plain models |
| Colour values, shapes, motion tokens | `core:designsystem` | Brand colours (Ember, Violet, Mint, Ink), radii, animation timings |
| `.cube` LUT file parser (part of `CubeLut.kt`) | `core:media-engine` | Needs splitting from its Media3 part |
| Pure maths in `lib/curves`, `lib/palette`, `lib/colors` | `lib/*` | Curve and colour maths; check each file |

**Plan:** in the desktop repo first, then (version 0.2) turn them into a Kotlin Multiplatform module
(`jvm` + `android` targets) that both apps use, so a project saved on the phone opens on the PC and the
other way round. Android paths (`content://` URIs) are swapped for a "media reference" that both sides
understand; missing files get a "Find media" step.

### 2.2 Small changes needed to share

| File | Android part to remove |
|---|---|
| `DesignDirection.kt` | `SharedPreferences`, `Context` → move to a settings interface |
| `EditorCutTypography.kt` | Fonts loaded from Android resources → Compose Multiplatform resources |
| `core:domain` `ImageCompressor.kt`, `Quality.kt`, `BuiltInImageExportProfile.kt` | `Bitmap`, `@StringRes`, `@IntRange` annotations |

### 2.3 Android-only — stays in the Android app, rewritten for desktop

| Android part | Desktop replacement |
|---|---|
| Media3 Transformer / CompositionPlayer, GL effects (`CompositionFactory`, `VideoExporter`, `Transitions`, `ColorGradeEffect`, `ClipReverser`, `AudioEngine`, `FrameExtractor`, `WaveformExtractor`, `MediaProbe`) | FFmpeg-based engine (`core:media`) |
| Room database (`core:projects` DB parts) | Project files + a small recent-projects list (JSON) |
| WorkManager foreground service | Coroutines with a progress panel and taskbar progress |
| Hilt | Koin |
| `core:filters` (670 files, mostly Compose UI for filter settings, plus Android `Bitmap` work) | Filter maths ported to SkSL shaders; settings UI rebuilt for mouse/keyboard |
| ML Kit, MediaPipe | ONNX Runtime only |
| `core:ads`, UMP, AdMob, internet-required page | **Not used on desktop** |
| `core:data` (58 of 93 files use Android) | Rewritten with Skia / TwelveMonkeys / FFmpeg |

---

## 3. MVP — version 0.1

Desktop-first layout: a left tool rail, a big canvas, a right properties panel, a bottom timeline for
video, keyboard shortcuts, drag-and-drop from the file manager, undo/redo everywhere.

**Photo**
- Open and save JPEG, PNG, WebP, BMP, GIF (first frame), TIFF; more via FFmpeg (AVIF, JPEG XL later).
- Crop (free and fixed ratios), rotate, flip, straighten, resize (pixels, %, presets), convert format
  with quality and metadata (keep / remove EXIF) options, batch convert a folder.
- Filters (the most useful 30 from the Android set as GPU shaders), adjustments (exposure, contrast,
  saturation, temperature…), curves (RGB + per channel).
- Text layers (font, size, colour, outline, shadow, alignment) and image layers (add, move, scale,
  rotate, opacity, order, hide/show).
- AI remove background (U²-Netp built in; better models downloaded on request, SHA-256 checked).
- AI upscale ×2 / ×4 (Real-ESRGAN, tiled so big images do not run out of memory).

**Video**
- Timeline with one main video track plus one text track and one music track.
- Import video and photos, trim, split, delete, reorder, join.
- Text with timing, music with volume and fade in/out, video volume and mute.
- Transitions between clips (fade, dissolve, wipe, slide — FFmpeg `xfade`).
- Aspect presets (16:9, 9:16, 1:1, 4:5).
- Export MP4 (H.264 + AAC) at 480p, 720p, 1080p, 1440p, 4K; frame rate 24/25/30/60; progress bar and cancel.

**Audio**
- Trim, fade, volume, convert between MP3, AAC/M4A, WAV, FLAC, OGG, Opus.

**Projects**
- `.ecproj` project file: a zip with `project.json` (our own versioned schema; the phone link
  in the later stage converts to and from the Android project) and a
  "pack media into the file" option. Autosave, recent projects on the home screen.

**Look**
- Light and dark theme, follow-system option, same colours, fonts, shapes and motion as the Android
  app. The Android app is choosing between three new looks (A Clean pro / B Creator / C Dark studio);
  desktop will use whichever look the owner picks there, and the current look until then.
- In-app "Open-source licences" screen and About screen with the FFmpeg source link.

**Not in 0.1:** phone link (0.2), multiple video tracks, keyframes, templates, plugins, GPU AI.

---

## 4. Phone link design (no account, no cloud)

Goal: send photos, videos and projects between the phone and the PC over the same Wi-Fi. Nothing goes
through the internet or any server; there is no account.

### 4.1 Pairing (first time)
1. On the PC: *Link phone* shows a QR code and a 6-digit code.
   The QR holds: the PC's local address and port, the SHA-256 fingerprint of the PC's link
   certificate, and a one-time 128-bit pairing token (valid 2 minutes, single use).
2. On the phone: *Link computer* → scan the QR.
3. The phone connects with TLS 1.3 and checks that the PC's certificate matches the fingerprint in
   the QR (so nobody in the middle can pretend to be the PC). It sends the token and its own certificate.
4. Both screens then show a 6-digit code made from both certificates (a "short authentication
   string", the same idea as Bluetooth number matching). The user checks they match and taps *Confirm*
   on both. This also covers the case where the QR cannot be scanned and the user types the PC's
   address by hand: then the matching 6-digit codes are what proves no one is in the middle.
5. Each side saves the other's certificate fingerprint and a name ("Sarthak's PC"). Pairing is done.

### 4.2 Later connections
- The PC announces itself on the local network (mDNS, `_editorcut._tcp`); the phone finds it.
- Both sides use TLS 1.3 with mutual authentication and **only** accept the pinned certificate of
  the paired device. No normal certificate authorities, no "trust all certificates" code.
- Each device's link key is created on that device and never leaves it (Android Keystore on the
  phone, an OS-protected file on the PC).
- Either side can remove a paired device at any time; that deletes its fingerprint.

### 4.3 Sending
- Send files (any photo/video/audio) and projects (`.ecproj`) both ways, with a progress bar,
  resume after a dropped connection, and a SHA-256 check of every finished file.
- Received files go to a folder the user chose (PC) or to `Pictures/EditorCut` / `Movies/EditorCut`
  (phone). Nothing is opened or run automatically. Project files are checked (size limits, no paths
  that escape the folder) before opening.
- The link only runs while the *Link* screen is open or a transfer is in progress; the PC side listens
  only on the local network interface, never on the internet.

### 4.4 What the Android app must add later (version 0.2)
1. **Owner decision first:** Android hard rule 2 says "no user media ever leaves the device". The
   phone link sends media to the user's own PC when the user taps Send. The rule needs a written
   exception ("only to the user's own paired device on the local network, only when they tap Send").
   The Privacy Policy and the Play Console Data safety form must be updated to match.
2. New `feature:phone-link` screen: scan QR (reuse the app's existing QR scanner), show the 6-digit
   code, list of paired computers, send/receive screens.
3. `core:link` module: TLS client with certificate pinning, mDNS discovery (`NsdManager`), key stored in
   Android Keystore, the same transfer protocol as desktop (shared Kotlin code from section 2).
4. Transfers run in a foreground service (type `dataSync`) with a progress notification.
5. Permissions: `ACCESS_WIFI_STATE`, `CHANGE_WIFI_MULTICAST_STATE`, and Android's new local-network
   permission on versions that require it. No location permission.
6. "Share to PC" in the Video editor, Photo editor and Projects list; "Open from PC" in Projects.
7. Network security config stays strict: no cleartext; pinning is done in code for the link only.
8. Security review of the link before release (pairing, pinning, size limits, zip/path checks).

---

## 5. Roadmap after 0.1

| Version | Main content |
|---|---|
| **0.2** | Phone link (desktop + Android); shared Kotlin Multiplatform module for the project model; open phone projects on the PC and back |
| **0.3** | Multi-track timeline: several video/overlay tracks (picture-in-picture), several audio tracks, voice-over recording, audio waveforms |
| **0.4** | Templates: project templates (intro, reel, slideshow), saved text styles, LUT import (`.cube`), more formats (HEIC/HEIF, AVIF, JPEG XL) |
| **0.5** | Keyframes for position, scale, rotation, opacity, volume; speed ramps; chroma key (green screen); video stabilise (LGPL-safe method only) |
| **0.6** | More AI: object eraser (LaMa, Apache-2.0), denoise, depth blur (Depth Anything V2 Small only), auto-captions (whisper.cpp MIT + Whisper weights MIT), video background removal; GPU speed-up via DirectML (Windows) and CoreML (macOS) |
| **0.7** | Plugins: sandboxed WebAssembly plugins (Chicory runtime, Apache-2.0) for filters, effects and export presets; plugin manifest with licence field; no plugin can read files the user did not give it |
| **0.8** | Performance: proxy media for 4K editing, hardware decode, GPU compositing, faster preview |
| **0.9** | Translations, accessibility pass (keyboard-only use, screen readers), signed auto-update with signature check |
| **1.0** | Stable project file format (old projects always open), signed installers on all three OSes, user guide, full security and licence audit |

---

## 6. Repo setup (stage 1)

| File | Content |
|---|---|
| `README.md` | What the app is, screenshots, download links, how to build, privacy promise (offline, no account, no tracking) |
| `LICENSE` | Apache-2.0 full text |
| `NOTICE` | Copyright line, credits for ImageToolbox-derived code, FFmpeg (LGPL) notice and source link, fonts (OFL), AI model credits |
| `CONTRIBUTING.md` | How to build, code style, one feature per pull request, **DCO sign-off** (`git commit -s`) instead of a CLA, licence rules for new libraries/models (section 1.3), no GPL code |
| `SECURITY.md` | How to report a security problem privately (GitHub private vulnerability reporting), what is in scope (file parsing, phone link, model downloads, project files, plugins), response time goal |
| `CODE_OF_CONDUCT.md` | Contributor Covenant 2.1 |
| `TRADEMARKS.md` | The code is Apache-2.0, but the name and logo "EditorCut" are not licensed for forks |
| `docs/LICENSES.md` | Every library, native binary, font and model with its licence |
| `.gitignore` | `build/`, `.gradle/`, `.idea/`, `out/`, `local.properties`, `*.jks`, `*.keystore`, `*.p12`, `*.pfx`, `*.pem`, `*.key`, `signing/`, `.env*`, `admob.properties`, `keystore.properties`, downloaded `ffmpeg/` binaries, downloaded `*.onnx` models, OS junk files |
| `.github/workflows/build.yml` | On every push and pull request, on `windows-latest`, `macos-latest` (Apple Silicon) and `ubuntu-22.04`: set up JDK 21, cache Gradle, build, run tests, check dependency licences, build installers, upload them as artifacts |
| `.github/workflows/ffmpeg.yml` | Builds our LGPL FFmpeg for the three OSes from the pinned source and checks it has no GPL/non-free parts |
| `.github/dependabot.yml` | Weekly updates for Gradle and GitHub Actions |

CI safety: workflow permissions `contents: read`; third-party actions pinned to exact commit SHAs;
pull-request builds get no secrets; signing secrets (later) are used only for tagged releases.
Intel Macs: decided in stage 11 (GitHub is phasing out Intel Mac runners).

Proposed modules: `app` (desktop entry point), `core:designsystem`, `core:ui`, `core:imaging`,
`core:media` (FFmpeg wrapper), `core:ai`, `core:project` (becomes `shared:project` in 0.2),
`core:settings`, `feature:home`, `feature:photo-editor`, `feature:video-editor`, `feature:audio-editor`,
`feature:export`, `feature:settings`, `feature:link` (0.2).

---

## 7. Effort estimate (honest)

"Session" = one working session with Claude Code (a few hours). Ranges are wide on purpose: video
preview and the FFmpeg build on three OSes are the parts most likely to take longer than planned.

| Stage | Work | Sessions |
|---|---|---|
| 0 | This plan | done |
| 1 | Repo, licence files, Gradle modules, empty window with theme, CI on 3 OSes, installers | 2–3 |
| 2 | Our LGPL FFmpeg build for 3 OSes in CI + licence checks + OpenH264 download | 3–6 |
| 3 | Photo: open/save/convert, crop/rotate/resize, undo/redo, batch convert | 3–5 |
| 4 | Filters, adjustments, curves (GPU shaders) | 3–5 |
| 5 | Text and image layers | 4–6 |
| 6 | AI: ONNX Runtime, model download + SHA-256, remove background, upscale | 3–4 |
| 7 | Video: timeline model (from Android), trim/split/join UI, preview player with sound | 8–12 |
| 8 | Video: text, music, transitions, MP4 export up to 4K with hardware encoders | 5–8 |
| 9 | Audio editor and conversion | 1–2 |
| 10 | Project files, autosave, recent projects | 2–3 |
| 11 | Polish, licences screen, installers on 3 OSes, security + licence audit, 0.1 release | 3–5 |
| **0.1 total** | | **37–59 sessions** (about 2–4 months at 4–5 sessions a week) |
| 0.2 | Phone link: desktop side 5–8, Android side 5–8, shared module 2–4, security review 1–2 | 13–22 |
| 0.3–1.0 | Each version | roughly 10–25 each |

Things that cost money and are the owner's choice (not needed to start):
- macOS: Apple Developer account (99 USD/year) to sign and notarise; without it macOS warns users.
- Windows: a code-signing certificate (or Azure Trusted Signing, a monthly fee); without it Windows
  SmartScreen warns users for a while.

---

## 8. Decisions needed from the owner

1. Is the name **EditorCut Desktop** final for the public repo and installers?
2. Copyright line for `LICENSE`/`NOTICE`: your name, or "The EditorCut Desktop authors"?
3. OK to publish the pure-Kotlin Android parts listed in section 2.1 (Apache-2.0, public) so both
   apps can share them?
4. OK to add the phone-link exception to Android hard rule 2 (section 4.4, item 1) when we reach 0.2?
5. Where will the public repo live (your GitHub account or a new organisation), and when should it
   become public — at stage 1, or at the 0.1 release?
6. A contact address for security reports (or GitHub's private reporting only)?
7. DCO sign-off for contributors (recommended, simple) or a CLA (lets you re-license later, but puts
   off contributors)?
8. Code signing (Apple, Windows): now, at 0.1, or later?

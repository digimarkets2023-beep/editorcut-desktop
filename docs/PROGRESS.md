# Progress

## Done

- **Stage 0 (2026-12-10)** — Plan written: [PLAN.md](PLAN.md).
- **Stage 1 (2026-12-10)** — Project setup:
  - Repo files: LICENSE (Apache-2.0), NOTICE, README, CONTRIBUTING (DCO sign-off), SECURITY,
    CODE_OF_CONDUCT, TRADEMARKS, `.gitignore` that blocks keys/secrets, `.gitattributes`.
  - Gradle 9.7.1 (wrapper checksum pinned), Kotlin 2.4.20, Compose Multiplatform 1.13.0, JDK 21.
    Modules: `app`, `core:designsystem` (Kotlin Multiplatform, ready to share with Android later).
  - Design system matching the Android app: colours generated from the Ember seed (tonal spot),
    same type scale (Inter), cut corners, same motion timings. Light / dark / follow system.
  - Main window: navigation rail (Home, Projects, Settings), Home with the five tool cards
    (marked "coming" with their stage), empty Projects screen, Settings with theme + About.
    Theme choice is saved in the user's config folder.
  - Tests: colour contrast >= 4.5:1 for all text pairs in light and dark, settings save/load,
    corrupt settings file, config folder per OS, off-screen render of Home and Settings
    (PNGs in `app/build/screenshots`).
  - Licence gate `checkLicense`: proven to fail when a licence is not allowed; all 108 current
    libraries are Apache-2.0 or MIT.
  - Installers: `.msi` built and the packaged app starts on Windows 11. `.dmg`, `.deb`, `.rpm`
    are built by CI on macOS and Linux.
  - CI: `.github/workflows/build.yml` on Windows, macOS (Apple Silicon), Linux; actions pinned
    to commit SHAs, read-only permissions, wrapper validation, uploads installers and screenshots.
    Dependabot for Gradle and Actions.
  - End-of-stage reviews (2026-12-10):
    - Security review: no high/medium findings. Fixed all lows: settings file is flushed to
      disk before the swap and never left half-written, size limit read safely, relative or
      missing config folders are refused, settings are saved off the UI thread (last change
      wins), bundled Java runtime trimmed to `java.instrument` + `jdk.unsupported`, Google's
      Maven repository limited to `androidx.*`, CONTRIBUTING wording corrected.
    - Licence audit: nothing forbidden. Fixed: Inter copyright year (2016) and OFL header,
      material-color-utilities recorded as Apache-2.0 (its POM wrongly says MIT), credits for
      the libraries inside Skia's native library (FreeType, libjpeg-turbo, ICU, HarfBuzz, libpng,
      zlib, Expat, libwebp) with FreeType and Unicode licence texts, and LICENSE + NOTICE +
      licence texts now ship inside every installed copy (`legal` folder).

- **Stage 2 (2026-12-10)** — Video engine (FFmpeg) foundation:
  - `tools/ffmpeg/build.sh`: builds FFmpeg 9.1 (LGPL-2.1+) plus libvpx, Opus, LAME, dav1d, zlib and
    NVIDIA headers from pinned, SHA-256-checked source archives (FFmpeg's release signature checked
    too). Only the `file` and `pipe` protocols, no network, no capture devices. Static programs that
    need only operating-system libraries. Writes BUILDINFO.txt, licence texts and the exact sources.
  - `tools/ffmpeg/check-lgpl.sh`: checks the finished programs (LGPL, forbidden parts, protocols,
    needed encoders/decoders/filters, runtime libraries).
  - New module `core:media`: finds the bundled FFmpeg, checks it again on every app start (refuses
    GPL or network-enabled builds), runs programs safely (no shell, time limits, killed on cancel),
    reads media details with FFprobe (size, fps, rotation, audio), OpenH264 download from Cisco with
    both hashes checked, size limits and strict trailing-data check.
  - Settings > Video engine: FFmpeg status and licence files, OpenH264 download / remove with
    Cisco's notice and licence link.
  - Installers bundle FFmpeg per OS (`collectFfmpeg`); CI builds FFmpeg on all three OSes (cached
    until tools/ffmpeg changes), checks it, requires it for installers, uploads the exact sources.
  - Gradle checksum verification (`gradle/verification-metadata.xml`) for every library and plugin.
  - Tests: FFprobe parsing, licence-check logic, locator, OpenH264 installer (good file, wrong
    hashes, oversized download, https-only), real FFmpeg (start-up check, make a VP9/Opus clip and
    read it back, network address refused), real Cisco library loaded through JNA (version 2.7.0).
  - `EditorCut Desktop --self-check`: the installed app runs its FFmpeg check without a window and
    exits 0/1. Verified on the Windows build (ready; refuses when ffprobe is missing); CI runs it on
    all three OSes after packaging.
  - End-of-stage reviews (2026-12-10):
    - Security review (1 medium, 5 low), all fixed: cancelling now stops FFmpeg at once; the
      FFmpeg override folder only works in development (never in an installed app); OpenH264 is
      copied, re-checked and only then loaded; removing it waits for a running download; a
      stalled download is closed by a watchdog (5 min or on cancel); the Windows DLL check now
      fails instead of being skipped when objdump is missing, and CI runs it in MSYS2.
    - Licence audit (6 items), all fixed: Cisco's full OpenH264 licence text ships in `legal/`
      and is listed in Settings; a tag-triggered release job attaches the exact FFmpeg sources to
      every GitHub release; NOTICE and Settings show the real releases address (set by CI);
      MinGW-w64 runtime / winpthreads / libgcc notices ship with the Windows FFmpeg; libffi (inside
      JNA) credited; Apache Commons NOTICE texts copied word for word.

## Next

- **Stage 3** — Photo: open/save/convert, crop/rotate/resize, undo/redo, batch convert.

## Known issues / open items

- CI has not run yet: the repo is not on GitHub (owner decision 5 in PLAN.md section 8).
- No app icon yet (uses the default); the icon is drawn in stage 11 or when the owner supplies one.
- macOS and Linux installers are untested on real machines; unsigned installers will show
  Gatekeeper / SmartScreen warnings until code signing (decision 8).
- Defaults used until the owner decides (PLAN.md section 8): name "EditorCut Desktop",
  copyright "The EditorCut Desktop authors", DCO, security reports via GitHub private reporting only,
  no Android code copied (only the public brand values: colours, type sizes, corner sizes, timings).
- FFmpeg was built and tested locally on Windows only. The Linux and macOS builds are written
  but have not run yet (they need CI or those computers).
- `verification-metadata.xml` was generated on Windows. Compose 1.13 uses one Skia package for all
  OSes, so it should also hold on macOS/Linux; if CI reports a missing checksum there, regenerate
  it on that OS and merge.
- FFmpeg corresponding source: CI keeps it for 90 days; every public release must attach the
  `ffmpeg-sources-*` archives (LGPL). Add this to the release checklist in stage 11.
- OpenH264 is downloaded and checked but not used for encoding yet (stage 8 export).
- The Windows installer is now ~100 MB because ffmpeg.exe and ffprobe.exe each contain all the
  libraries. Option for later (0.8): shared FFmpeg libraries (LGPL-friendly, about half the size).
- Local (non-CI) builds show a placeholder instead of the releases address; only CI builds
  (`-Psource.url=...`) may be published.
- When the repo is on GitHub: turn on Security > Private vulnerability reporting (SECURITY.md relies on it).
- The first start after installing can take ~8 s on Windows (antivirus scan of new files).
- `debMaintainer` is a placeholder address (`maintainers@editorcut.invalid`) until there is a
  project contact.

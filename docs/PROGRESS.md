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

## Next

- **Stage 2** — Build our own LGPL FFmpeg for Windows, macOS and Linux in CI, check it has no
  GPL/non-free parts, OpenH264 download on first use.

## Known issues / open items

- CI has not run yet: the repo is not on GitHub (owner decision 5 in PLAN.md section 8).
- No app icon yet (uses the default); the icon is drawn in stage 11 or when the owner supplies one.
- macOS and Linux installers are untested on real machines; unsigned installers will show
  Gatekeeper / SmartScreen warnings until code signing (decision 8).
- Defaults used until the owner decides (PLAN.md section 8): name "EditorCut Desktop",
  copyright "The EditorCut Desktop authors", DCO, security reports via GitHub private reporting only,
  no Android code copied (only the public brand values: colours, type sizes, corner sizes, timings).
- Not done yet (security review, low): Gradle dependency checksum verification
  (`gradle/verification-metadata.xml`). It must be generated on all three OSes because Skia's
  native files differ per OS; planned together with stage 2's CI work.
- When the repo is on GitHub: turn on Security > Private vulnerability reporting (SECURITY.md relies on it).
- The first start after installing can take ~8 s on Windows (antivirus scan of new files).
- `debMaintainer` is a placeholder address (`maintainers@editorcut.invalid`) until there is a
  project contact.

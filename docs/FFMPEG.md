# Bundled FFmpeg

EditorCut Desktop uses FFmpeg for video and audio work: reading files, building previews and
exporting. It ships as two separate programs (`ffmpeg`, `ffprobe`) next to the app, built by us
from source with [`tools/ffmpeg/build.sh`](../tools/ffmpeg/build.sh).

## Licence rules

- FFmpeg is built as **LGPL-2.1-or-later**: never `--enable-gpl`, `--enable-nonfree` or
  `--enable-version3`, and never with GPL-only libraries (x264, x265, Xvid, fdk-aac, libpostproc).
- The checks run in five places:
  1. `build.sh` refuses those options before configuring and stops unless FFmpeg's own
     configure reports `License: LGPL version 2.1 or later`.
  2. [`check-lgpl.sh`](../tools/ffmpeg/check-lgpl.sh) checks the finished programs (licence
     text, configure line, no forbidden encoders, protocols, needed features, runtime libraries).
     CI runs it on every build, including cached ones.
  3. The app checks FFmpeg again every time it starts (`FfmpegChecker`) and refuses a build that
     is not LGPL or has network access. It then acts as if FFmpeg were missing.
  4. CI runs `EditorCut Desktop --self-check` on every packaged app, which runs check 3 on the
     installed layout.
  5. The app's licence gate (`./gradlew checkLicense`) covers the Java libraries.
- **Corresponding source (LGPL section 6):** `build.sh` copies the exact source archives into
  `ffmpeg-bin/<platform>/sources`. CI uploads them with every main build
  (`ffmpeg-sources-<platform>`), and the release job (tag `v*`) attaches them to the GitHub release,
  next to the installers built from them. NOTICE and Settings show that release address.
  `BUILDINFO.txt` (shipped next to the programs) lists every source, its SHA-256 and the exact
  configure line. Licence texts are shipped in the `ffmpeg/licenses` folder.

## What is inside

| Part | Version | Licence | Why |
|---|---|---|---|
| FFmpeg | 9.1 | LGPL-2.1-or-later | Decode/encode, filters, mux/demux |
| libvpx | 1.17.0 | BSD-3-Clause (+ patent grant) | VP8/VP9 (WebM) encoding |
| Opus | 1.6.1 | BSD-3-Clause | Opus audio encoding |
| LAME | 3.100 | LGPL-2.0-or-later | MP3 encoding |
| dav1d | 1.5.5 | BSD-2-Clause | AV1 decoding |
| zlib | 1.4 | Zlib | PNG and other compressed formats |
| nv-codec-headers | 13.0.19.1 | MIT | NVIDIA hardware encode/decode (driver loaded only if present) |

All archives are pinned by SHA-256 in [`tools/ffmpeg/sources.lock`](../tools/ffmpeg/sources.lock).
The FFmpeg 9.1 archive was also checked against FFmpeg's release signing key
(`FCF9 86EA 15E6 E293 A564 4F10 B432 2F04 D676 58D8`) when it was pinned on 2026-12-10.

**H.264 / H.265 (MP4) encoding** uses the computer's own encoder: Media Foundation on Windows
(`h264_mf`), VideoToolbox on macOS, and NVIDIA NVENC where available (Windows, Linux). There is no
x264 because it is GPL.

**Fallback for computers without an H.264 encoder:** Cisco's OpenH264. Cisco pays the patent
fees only for binaries users download from Cisco, so the app never bundles it. The user
downloads it in *Settings > Video engine*. The app checks the SHA-256 of both the download and
the library against hashes pinned in `OpenH264Release` (taken from Cisco's signed hash files),
and the user can remove it at any time. Export uses it only when the computer's own encoders
fail: FFmpeg renders the raw pictures (to the app) and the sound (to a temporary file), the app
encodes the pictures with OpenH264 through JNA (`OpenH264Encoder`, from Cisco's public
`codec_api.h`), and FFmpeg puts both into the MP4 without re-encoding. Only a copy of the library
that passed the SHA-256 check is loaded. FFmpeg itself is not linked to OpenH264, so it still
starts when OpenH264 is missing. The finished file's `encoder` tag carries Cisco's notice.

## How export works (stage 8)

- The whole edit (clips, transitions, text, music) becomes one FFmpeg filter graph, written to a
  file and passed with `-/filter_complex <file>` (no command-length limit). File names in it are
  escaped for both levels of FFmpeg's graph syntax; control characters are refused.
- Clips are opened inside the graph with `movie`/`amovie`, so the app turns phone videos upright
  itself (from the display matrix) and corrects each file's start time.
- Every clip edge is rounded to whole pictures and sound lengths follow the pictures, so sound
  and pictures never drift. Transitions use `xfade` and `acrossfade`; text is drawn by the app to
  a PNG and laid on with `overlay`; music uses `afade`, `adelay` and `amix`.
- Encoders are tried in order with a 0.3-second test, and the first that works is used.
- The file is written to a hidden `.part` file next to the target and moved into place only when
  complete; stopping deletes it.

## How audio export works (stage 9)

- One FFmpeg command per file: `-ss`/`-t` for the kept part, `-af` with `loudnorm` (optional),
  `volume` and `afade`, then the encoder: `libmp3lame` (MP3), `aac` (M4A), `pcm_s16le` (WAV),
  `flac`, `vorbis` (OGG; FFmpeg's own experimental encoder, stereo only) or `libopus`.
- Mono files are copied to both sides with `pan` where stereo is needed, so they keep their level.
- Tags are copied with `-map_metadata 0` or removed with `-map_metadata -1`; pictures and
  chapters are not copied.
- Like video, the result is written to a hidden part file and moved into place when complete.

## Security choices

- Only the `file` and `pipe` protocols are built in. FFmpeg cannot open web addresses.
- On Windows the `file` protocol can still reach network folders (`\\server\share`). So the app
  refuses such paths, and every media file is opened with a list of allowed readers
  (`MediaInput.READERS`, FFmpeg's `-format_whitelist`) without playlists and lists of files: a
  crafted project or playlist cannot make FFmpeg open anything else. New FFmpeg inputs must use
  `MediaInput.args`.
- No capture devices and no `ffplay`.
- Programs are static apart from operating-system libraries, so they cannot pick up another
  library of the same name from the user's PATH.
- The app starts FFmpeg with an argument list, never through a shell, and passes files as
  `file:<absolute path>`, so a file name cannot be read as an option.
- Output is size-limited, there are timeouts, and cancelling kills FFmpeg and anything it started.

## Building it yourself

```
# Windows: from the MSYS2 UCRT64 shell, with these packages:
#   make diffutils perl nasm mingw-w64-ucrt-x86_64-{gcc,meson,ninja,pkgconf}
# Linux (Ubuntu 22.04+): sudo apt install build-essential nasm meson ninja-build pkg-config
# macOS (Apple Silicon): brew install nasm meson ninja pkg-config
tools/ffmpeg/build.sh ffmpeg-bin/<windows-x64|linux-x64|macos-arm64>
```

After that, `gradlew :app:run` and the installers pick it up automatically.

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

- **Stage 3 (2026-12-11)** — Photo editor and batch convert:
  - New module `core:photo` (no new libraries: Skia from Compose, plus the JDK's ImageIO for TIFF,
    BMP and GIF writing).
  - Opens JPEG, PNG, WebP, GIF (first frame), BMP, TIFF, ICO. The format is read from the
    file's first bytes, never trusted from the name. Size is checked from the header before any
    pixels are decoded (limit 120 MP, 512 MB files, and enough free memory), so a "bomb" file is
    refused with a message instead of crashing. Camera rotation (EXIF) is applied when opening.
  - Edits: crop (free, original, 1:1, 4:3, 3:2, 16:9, 9:16, 4:5; drag corners, edges or the box),
    rotate left/right, flip, straighten (-45 to 45 degrees, zoomed so no empty corners), resize
    (width/height with keep-shape lock, 25/50/75 %, 4K/1920/1280). Edits are stored as values and the
    picture is drawn once from the original, so undo/redo (200 steps) is instant and quality is lost
    only once, at save.
  - Save as JPEG, PNG, WebP (quality setting), BMP, GIF, TIFF. Saving is atomic (temporary file,
    then rename). Camera details are removed by default; "Keep camera details" writes a fresh block
    with only camera, date, exposure and copyright tags (no owner/artist names). The old thumbnail (which would still show the
    uncropped photo), maker notes and the rotation tag are never copied; location only if the user
    turns it on.
  - Convert photos: add photos, a folder (optionally subfolders; links not followed) or drop them;
    pick format, quality, longest side, camera details; results go to a "converted" folder (or one
    you choose). Originals are never changed and existing files are never overwritten ("name (1)").
    Progress, Stop, and a list of the photos that failed with the reason.
  - Window: new Photo and Convert tabs (Home cards open them), drag-and-drop, menu bar with
    shortcuts (Ctrl+O open, Ctrl+S save as, Ctrl+Z / Ctrl+Y undo/redo, Ctrl+R / Ctrl+Shift+R rotate,
    Ctrl+K crop), "Discard changes?" before closing or opening another photo over unsaved edits.
  - Tests (photo core 26, app 14 including screenshots; 62 in the whole project): random rotate/flip sequences checked pixel by
    pixel against a reference, crop box maths (1,200 random drags keep shape and stay inside), every
    format saved and opened again, transparency, camera rotation, camera-details privacy (thumbnail,
    maker note and GPS never leak), 3,000 damaged EXIF blocks, oversized and broken files, atomic
    save, batch convert (no overwrite, skips broken files, cancel), and the editor/converter
    controllers driven like the screens do.
  - End-of-stage reviews (2026-12-11):
    - Security review (0 high, 3 medium, 7 low), all fixed: any decoder error on a crafted file
      becomes a message (never a crash); "Save as" asks before replacing a file when the extension
      we add makes it an existing one (e.g. the original), and "a.png" saved as JPEG becomes "a.jpg";
      TIFF memory is estimated from the file's real sample layout (exotic layouts refused) and
      converted row by row; the app may use up to half the computer's memory; adding folders runs in
      the background; folder scans never leave the chosen folder (links/junctions, loops, hidden
      and unreadable folders skipped, capped, stoppable); an automatic "converted" folder that is a
      link is refused; EXIF parsing has a memory budget, keeps one entry per tag, and oversized
      details are dropped instead of failing the save; Artist name no longer kept; "never
      overwrite" uses an atomic hard link; saved files get normal permissions on macOS/Linux;
      leftover temporary files from a crash are cleaned up; closing during a batch asks first.
    - Licence audit: nothing forbidden, no new libraries. Fixed: full licence texts of Skia and
      the image libraries inside it (libjpeg-turbo, libpng, libwebp, HarfBuzz, Expat, Wuffs) now
      ship in `legal/`; Wuffs and the copied Material Icons path data credited in NOTICE and
      LICENSES.md; Settings lists the libraries inside Skia.

- **Stage 4 — Filters, adjustments, curves** (2026-12-11)
  - Adjust tab: 11 sliders (exposure, brightness, contrast, highlights, shadows, saturation,
    vibrance, temperature, tint, fade, vignette); click a value to reset it. Exposure and white
    balance work on linear light.
  - Curves tab: RGB, red, green and blue curves over a live brightness chart; click to add a point,
    drag to move, up to 16 points; smooth curves that never overshoot (monotone cubic spline).
  - Filters tab: 30 looks with live thumbnails of the photo and a strength slider. The looks are
    recipes made from the app's own sliders, tints and curves, written fresh for this repo (no code or
    values taken from the Android app or any other project).
  - "Hold to compare" button shows the original colours. Colour work runs as one Skia shader
    (SkSL, run by Skia on the processor); preview, batch convert and save use the same code.
    Moving a slider only redoes the colour pass on a cached preview.
  - Tests: 72 in the whole project (new: colour maths on solid colours, curve tables, every look at
    full and half strength, transparency, vignette, colour on saved files, odd values; screenshots of
    the three new tabs).
  - End-of-stage reviews (2026-12-11):
    - Security review (2 high, 3 medium, 4 low), all fixed: dragging a curve point between two very
      close points could crash (points now keep a minimum gap); Skia pictures made during previews,
      thumbnails and saving are now freed at once instead of waiting for the garbage collector;
      "hold to compare" can no longer get stuck; the vignette is left out of the preview while
      cropping (it follows the crop); damaged values (NaN, infinity, unknown look) are ignored.
    - Licence audit: compliant, no new libraries. Fixed: the look "Lomo" (a trademark) is now
      "Toy camera".

- **Stage 5 — Text and picture layers** (2026-12-15)
  - New Layers tab (also Photo menu: Add text Ctrl+T, Add picture layer, Delete selected layer).
  - Text layers: any text (several lines, emoji), the bundled Inter font or any font on the computer
    (with search), bold, italic, left/centre/right, colour (palette or hex), outline (colour,
    thickness) and shadow (softness).
  - Picture layers: add any photo the app can open (shrunk to 3072 px if bigger).
  - Every layer: drag on the photo to move, corner handles to resize, round handle to turn (snaps
    straight), size/turn/opacity sliders, centre, straighten, duplicate, hide/show, move up/down,
    delete; up to 50 layers. Positions are fractions of the finished picture, so layers follow crops
    and resizes; colour edits and filters do not change layers. Typing makes one undo step per pause.
  - Preview keeps the coloured picture, so moving a layer only redraws the layers; save uses the
    same drawing code. Layers are hidden while cropping.
  - Tests: 83 in the whole project (new: placement, size, opacity, rotation, text with outline,
    hidden layers, colour independence, crop following, handle maths, odd values, fonts, the editor
    flow with undo/order/save, the layer limit, a broken picture, a hidden layer after a colour edit;
    screenshots of the Layers tab).
  - End-of-stage reviews (2026-12-15):
    - Security review (2 high, 5 medium, 6 low), all fixed: saving with only hidden layers after
      another edit could use a freed picture; text building is now done under one lock (Skia's font
      lookup is not thread-safe); see-through text uses a small off-screen area instead of a
      full-picture one; letter size, outline and shadow are bounded; the full-size copy of a big
      added picture is freed at once; picture layers share a 120-megapixel budget; errors while
      dragging become a message instead of closing the window; leftover paints freed; text is never
      cut inside an emoji; text sizes are cached; the font list is searchable and capped; handles
      follow screen-density changes; Undo during a drag ends the drag.
    - Licence audit: compliant, no new libraries. LICENSES.md now notes the new icons and that
      system fonts are only drawn into the user's picture, never shipped.

- **Stage 6 — On-device AI: remove background and upscale** (2026-12-17)
  - New module `core:ai` with ONNX Runtime 1.32.0 (MIT, runs on the processor; Windows, Linux, macOS).
  - New AI tab in the photo editor:
    - Remove background: "Standard" (U²-Netp, built into the app), "People" (MODNet, 26 MB) and
      "Best quality" (U²-Net, 176 MB). The two extra models are downloaded only when asked.
    - Upscale 2× or 4×: "Fast", "Best ×4", "Best ×2", "Drawings" (Real-ESRGAN, 3–35 MB each, downloaded
      on request). Works in 128-pixel tiles with an overlap, so big photos need little memory and show
      no seams. A result over 16384 px or 120 MP is refused with a clear message.
    - A progress window with Stop; the photo cannot be changed while a tool works.
  - The AI works on the photo as cropped/turned/resized now; afterwards that picture replaces the
    original, colour edits and layers stay on top, and Undo goes back. After removing a background
    the save format switches to PNG if needed; see-through parts are shown as grey squares.
  - Settings has an "AI models" list: what is built in or downloaded, sizes, licences, download and
    delete.
  - Downloads: HTTPS only (every redirect checked), first from EditorCut's own GitHub release and
    then from the Hugging Face collection fixed to one version; exact size and SHA-256 must match the
    pins (the same as the Android app), checked while downloading and again every time a model is
    loaded. Stopped, broken or stuck downloads leave nothing behind. The built-in model is fetched and
    checked at build time and never committed.
  - ONNX Runtime's usage reporting to Microsoft (on by default in its official builds) is switched
    off before it starts (`ORT_DISABLE_TELEMETRY=1` plus the API switch); a test checks it.
  - Tests: 98 in the whole project (new: pins and addresses, safe downloads, HTTPS only, a hanging
    connection, background removal with the built-in model, size limits, telemetry off, the editor
    flow with crop + undo + PNG save, the undo picture limit; with `-Dmodels.dir` also every real
    model: sizes, colours, no tile seams, cancel, transparency, MODNet). Screenshots of the AI tab and
    the AI models settings.
  - End-of-stage reviews (2026-12-17):
    - Licence audit: all model weights are commercial-friendly (U²-Net and MODNet Apache-2.0,
      Real-ESRGAN BSD-3-Clause), ONNX Runtime MIT with no GPL parts. One must-fix, fixed: ONNX
      Runtime telemetry (above). Docs now say the converted files come from a collection with no
      licence of its own, so the original authors' licences apply.
    - Security review (0 high, 4 medium, 9 low), fixed: a model file is read once and checked on
      exactly those bytes before loading; Stop and a 45-second watchdog end stuck downloads; at most
      3 AI pictures are kept for undo; a second address for every model and a fixed Hugging Face
      version; model output shapes fully checked; a model is not deleted while a tool runs (and only
      that model is unloaded); late progress cannot reach the next task; opening another photo
      stops a running tool; clean-up keeps downloads of another app window; moving the finished file
      is retried on Windows; upscaling keeps the photo's colour space; the build fetch has a
      timeout, a size check, a second address and cleans up.

- **Stage 7 — Video: timeline, trim/split/join, preview with sound** (2026-12-18)
  - New module `core:video`: the timeline model (clips in order, each a video or a photo; times in
    microseconds; editing rules for add, trim, split, delete, duplicate, move, photo length, sound
    level, mute and video shape), the FFmpeg picture/sound reader and the preview player.
  - New Video screen (side bar, home "Create video", Video menu):
    - Add videos and photos by button, Ctrl+I or drag and drop; files the app cannot read are named.
    - Timeline with a time ruler, a picture strip per clip, a playhead; drag edges to trim, drag a
      clip to reorder; zoom slider. Every change can be undone.
    - Clip panel: part used, photo length, sound 0–200 % and mute, earlier/later, split, duplicate,
      delete. Project panel: video shape (like first clip, 16:9, 9:16, 1:1, 4:5).
    - Preview with sound: the sound card's clock drives the pictures, so they stay together; late
      pictures are skipped; the next clip starts early so cuts have no gap. Keys: Space, S,
      Delete, arrows (one frame), Home/End, jump to previous/next cut.
  - FFmpeg is always started with a list of arguments (no shell) and `file:` inputs, so no file
    name can act as an option; it is stopped when playback stops, seeks or the app closes.
  - Tests: 114 in the whole project (new: timeline rules and repair of bad project files, real
    playback of made-up videos with sound and in order, quick stop, the editor flow with import of a
    video/photo/bad file + split + delete + undo/redo + trim + play to the end, pause keeping its
    place, a slider dragged while playing, a 5000-hour timeline). Screenshots of the video screen.
  - Export is not in this stage (stage 8); video projects are not saved yet (stage 10), so quitting
    with clips on the timeline asks first.
  - End-of-stage reviews (2026-12-18):
    - Licence audit: compliant, no new libraries (preview sound uses Java's own sound system);
      icons credited; nothing copied from GPL projects or from the Android app. Two doc lines
      updated.
    - Security review (1 high, 6 medium, 7 low), fixed: very long videos or high zoom could crash the
      timeline (zoom now limited to what fits); sound could turn into noise after a part-read (only
      whole sound frames are used); opening the sound card no longer happens on the screen thread;
      dragging a slider while playing no longer restarts the player on every move; timeline pictures
      are found by quick jumps instead of decoding the whole clip, and old picture jobs are stopped;
      quitting no longer waits for the player; FFmpeg is always closed after an error; start/stop
      race closed; the end of playback is not delayed; fewer memory copies per frame; project files
      from others will drop network-share, device and relative paths (Windows would send the login
      to a share); clip ids and photo times repaired; photo names with "%" open correctly.

- **Stage 8 — Video: text, music, transitions, export up to 4K** (2026-12-18)
  - Transitions between clips: fade, through black, through white, wipe, slide, circle; 0.1–3 s;
    one cut or all cuts at once. The clips overlap during a transition, as in other editors.
  - Text on the video: font, bold/italic, colour, outline, shadow, size, alignment, fade in/out;
    drag it on the picture; its own track on the timeline (move, trim by its edges). Key T.
  - Music and sound files: own track; move, trim, volume, fade in/out; several pieces one after
    another. Files with no readable sound are named and skipped.
  - The preview plays all of it with sound (transitions are blended by FFmpeg as they come).
  - Export (Ctrl+E): MP4 (H.264) or WebM (VP9); 480p, 720p, 1080p, 1440p or 4K; 24–60 pictures a
    second; Standard or High quality; size estimate; progress with Stop; "Show in folder".
    - The computer's own encoder is used (Media Foundation on Windows, VideoToolbox on macOS,
      NVIDIA where present). If none works, Cisco's OpenH264 is used when the user downloaded it
      in Settings (called by the app through JNA; FFmpeg makes the pictures and puts the result
      into the MP4).
    - Phone videos come out upright; see-through photo parts become black; every clip edge is
      rounded to whole pictures, so sound never drifts.
    - The file is written to a hidden part file and moved into place when done; stopping or a
      failure leaves nothing behind.
  - Tests: 125 in the whole project, plus 2 that run only with Cisco's real library given
    (`-Popenh264.test.lib=<file>`); both passed on 2026-12-18 with OpenH264 2.7.0 (203 of 203
    pictures, text and music checked). New: a full export checked picture by picture (length,
    frame count, upright phone video, text timing, see-through edge, sound levels); stopping a
    4K export ends within 3 s and leaves no file; missing files are named; graph escaping of an
    awkward file name; playlists and saving over a source are refused; error texts hide folders;
    the editor flow with text, music, transition, undo and export. Screenshots of the text,
    transition, music and export views.
  - End-of-stage reviews (2026-12-18):
    - Licence audit: compliant. No new libraries; the 2 new icons are Material (Apache-2.0);
      OpenH264 is never shipped and its notice is in Settings and in exported files; FFmpeg is
      still LGPL with only LGPL filters. Fixed: LICENSES.md rows, the FFmpeg build check now
      requires every filter export needs, export dialog mentions OpenH264, one doc typo.
    - Security review (0 high, 1 medium, 9 low), fixed: stopping an export (or quitting) now
      kills FFmpeg at once, and FFmpeg is also stopped when the app exits; playlist-type files
      are refused at export; very wide or tall pictures get a shape encoders accept (at most
      4:1); other error texts no longer show folders; FFmpeg errors hide more kinds of paths;
      exporting over a file the video uses is refused; Linux always asks before replacing a
      file; leftovers from a crash are cleaned at start; the checked OpenH264 copy is checked
      again before each use; network-share files are refused when added, not only at export.

- **Stage 9 — Audio editor and conversion** (2026-12-18)
  - New Audio screen (side bar, home "Edit audio", Audio menu):
    - **Edit a sound:** open a sound file or a video (its sound is used) by button, Ctrl+Shift+O or
      drag and drop; the whole sound is drawn; drag the edges to trim, or I / O at the playhead;
      volume 0–200 %, fade in/out (up to 10 s), "even out loudness" (EBU R128, -16 LUFS); play
      with Space; every change can be undone; Save as (Ctrl+Shift+S).
    - **Convert many:** add files (or drop them), pick a format and a folder; each file is
      converted in turn; files that already exist are never replaced (a number is added); files
      that fail are named with the reason; Stop keeps what is done.
    - Formats: MP3, M4A (AAC), WAV, FLAC, OGG (Vorbis), Opus; 96–320 kbps; same rate as the file,
      44.1 or 48 kHz; title, artist and other tags kept or removed.
  - The video exporter's "run FFmpeg with progress" and "move the finished file into place" are
    now shared with sound saving, so both stop and clean up the same way.
  - Tests: 138 in the whole project (new: every format written with trim, fades and level
    checked by measuring the sound; tags kept and removed; loudness raised; the waveform shows
    where the sound is; stopping leaves no file; saving over the open file refused; preview
    level and length; bad values made safe; the screen flow with trim, undo of a drag, play,
    save; a video without sound refused; batch conversion with a duplicate, a bad file and an
    existing name; place tags dropped; untrimmed files not cut short; playlists refused).
    Screenshots of both tabs.
  - End-of-stage reviews (2026-12-18):
    - Licence audit: compliant. No new libraries; all audio encoders and filters are in the LGPL
      FFmpeg build (LAME LGPL, Opus BSD). The FFmpeg check now also requires the Vorbis encoder,
      the loudnorm/pan/volume filters and the file types audio saving needs.
    - Security review (0 high, 2 medium, 8 low), fixed: only descriptive tags (title, artist,
      album...) are copied, so the place and device from a phone video never end up in a shared
      sound file; a file kept whole is no longer cut at FFprobe's estimated length (some MP3s),
      and files with no known length are refused in "Convert many"; playlists are refused when
      opened; network folders are refused for converted files; a file that appears during
      conversion is never replaced; quitting waits up to 3 s so half-written files are deleted
      (also for video export); the waveform stops at the file's length; error texts hide more of
      a path; very long names no longer break saving.

- **Stage 10 — Project files, autosave, recent projects** (2026-12-22)
  - **Save and open** video projects as `.ecproj` files (File menu, Ctrl+N / Ctrl+O / Ctrl+S in the
    video editor, a Save button, drag and drop, or as a start argument). The media stays where it
    is; a project moved together with its files finds them again.
  - **"Save a copy with all media"** packs every file into the project, to move it to another
    computer. Folder names are not written into it. Opening it unpacks the media to a folder
    next to it; files already there are never replaced.
  - **Missing files** are listed above the preview; "Look in a folder..." finds them by name.
  - **Autosave:** two seconds after a change a recovery copy is written to the app's own folder. After
    a crash the app offers to restore it. It is deleted on save and on a normal close.
  - **Recent projects** on the home and Projects screens (20 kept). New, open and close ask
    "Save your video project?" when something is not saved.
  - Format: a zip with `project.json`, our own schema with a version number. No code or schema was
    taken from the Android app (sharing such parts later is allowed: PLAN.md section 8, decision 3).
  - Tests: 151 in the whole project.
  - End-of-stage reviews (2026-12-22):
    - Licence audit: compliant, no new libraries.
    - Security review (2 high, 4 medium, 4 low), all fixed: FFmpeg now only opens real media
      formats (`MediaInput`), everywhere in the app, so a playlist hidden in a project cannot make it
      contact another computer or read other files; closing during an export still offers to save
      the project; changes wait while a project is opened or saved; files still being added never
      land in the next project; packed media is checked for damage, unpacked once and limited
      in size, and cleaned up when stopped; "New" asks once; an old recovery copy never
      replaces a newer save; files with the same name are not mixed up; projects on a network
      folder whose files cannot be reached are refused instead of losing clips.

- **Stage 11 — Polish, licences, installers, release preparation** (2026-12-22)
  - **Open-source licences** screen (Settings > About): every part of the app made by others, with
    its full licence text.
  - **App icon:** original artwork, drawn by `tools/icon/MakeIcon.java` (Windows, macOS, Linux files).
  - **Double-clicking an `.ecproj` file** opens the app (all three systems). File names in every
    script work (Java alone loses e.g. Hindi letters on an English Windows).
  - **Smaller package:** only this system's AI library is shipped, next to the app; it is no longer
    unpacked into the temp folder at each start.
  - **Self-check** (`--self-check`, also run by CI on the packaged app) now covers the AI engine and
    all licence texts as well as FFmpeg.
  - **Release job:** installers, SHA-256 sums and the exact sources of FFmpeg and Java in one draft
    release; stops if tag, app version or Java version do not match. Steps: `docs/RELEASE.md`;
    what users read: `CHANGELOG.md`.
  - Code shrinking stays off on purpose (little gain, can break libraries that find classes by name).
  - Intel Macs are not supported in 0.1 (GitHub is phasing out the machines needed to build for them).
  - End-of-stage reviews (2026-12-22):
    - Security review of the whole release (2 high, 1 medium, 5 low), all handled: on Windows, app data
      now lives in `EditorCut Desktop Data`, because updating or uninstalling deletes the program folder,
      and the installer no longer offers a choice of folder; cleaning up old temp files never follows
      links and skips other users' files; the AI engine shows a clear message when Microsoft's C++
      runtime is missing, and does not start unless its usage reporting is off; packed copies
      contain only real media; a busy app answers instead of ignoring a project.
    - Licence audit: three gaps, fixed: Java's source is attached to every release; notices for
      SPIRV-Cross and the D3D12 Memory Allocator (inside Skia); the full ICU licence.

- **First builds on GitHub** (2026-12-23): private repository `editorcut-desktop`; all tests, licence checks
  and installers pass on Windows, macOS (Apple Silicon) and Linux. Found and fixed on the way: FFmpeg lost
  its run permission in the macOS/Linux packages (video and sound would not have worked), 12 missing
  library checksums, zlib and shell differences on macOS.

- **Owner decisions applied** (2026-12-25, PLAN.md section 8): name final, copyright line "Copyright 2026
  Sarthak Agiwal" (LICENSE, NOTICE, About screen, installers), security contact, DCO; code signing later.
  Other people's Apache-2.0 libraries show a plain copy of the licence, without our copyright line.
  - **Build result** (commit `58d5ee7`, before the history rewrite `ae79171`, [run 51672591146](https://github.com/digimarkets2023-beep/editorcut-desktop/actions/runs/51672591146)):
    Windows, macOS and Linux all green: tests, licence gate, installers, self-check from inside the
    `.msi`, `.dmg` and `.deb`. Windows needed a second try: GitHub's computer lost its connection during the
    tests (no test failed). If that repeats, look for a test that overloads it.
  - The run before it failed because Adoptium's download service was offline. Java now comes from Adoptium's
    GitHub releases with a fixed checksum.
  - Windows installer of this run, for trying out: `dist-test/EditorCut Desktop-0.1.0.msi` (not in git), SHA-256
    `191c9659999a2f1c5e09793ae2ba1d27f13a067dac8d67684ec5066f07e4e86a`.

- **Version 0.1.0 released** (2026-12-27): https://github.com/digimarkets2023-beep/editorcut-desktop/releases/tag/v0.1.0
  - New public repository with a clean history. The earlier private one is kept as
    `editorcut-desktop-private-backup` (private; links to builds before 2026-12-27 point there).
  - On: private vulnerability reporting, rules for `main` and `v*` tags, Dependabot alerts, secret scanning
    with push protection.
  - Release build ([run 52089067110](https://github.com/digimarkets2023-beep/editorcut-desktop/actions/runs/52089067110)): every test really run on
    Windows, macOS and Linux (releases never use saved test results).
  - All 9 files downloaded again before publishing: SHA-256 sums match, all 21 FFmpeg source archives match
    `sources.lock`, Java source is there, self-check of the app inside the `.msi` passed.
- **0.2 Stage 1 (2027-01-02): fast start, lighter app.** Numbers and what was done: [PERFORMANCE.md](PERFORMANCE.md).

### 0.2 Stages 2 and 3 - animations, opening, Cutto (2027-01-02)

- One motion kit in `core:designsystem` (`Motion.kt`, `Buttons.kt`): springs, press effect on every button and card, lists that
  fly in, dialogs that spring open, screen changes, photo edits that dissolve, a light over the photo while AI works.
- Everything asks `LocalMotion`: off when the computer wants less motion (Windows, macOS, GNOME, KDE; `ReducedMotion.kt`) or when
  switched off in Settings. Then nothing moves, checked by a test.
- `Opening.kt`: logo in the very first picture, the app is built behind it, then a 0.9 s opening with Cutto; a click ends it.
- `Cutto.kt` is the same drawing as in the phone app (code, no Lottie file, so nothing extra to ship). `TaskProgress.kt`: card with
  Cutto, progress, time left and Cancel for opening, saving, exporting, adding files, AI, downloads; batch lists show the same inline.
- New settings: animations, mascot, language (used from the language step on).

### 0.2 Stage 4 - documents (2027-01-02)

- New module `core:documents`: PDFBox 3.0.8 reads, changes and writes; PDFium (no JavaScript, no XFA; called through JNA, library
  pinned by SHA-256) shows pages, PDFBox draws them if PDFium cannot. Text lines are laid out by Java, so what is seen is what is saved.
- Opening removes scripts, actions, embedded files and media from the private working copy; links are shown in full and asked about.
- Documents screen: page list, tools, forms, signature (kept only until the app closes), save dialog (pages, split, smaller pictures,
  password, hidden details, lock form), text/Markdown editor with a preview of the real pages, .docx read by our own small reader.
- The user's file is only read. Work copies live in `document work`, one folder per running app, and left-overs of ended runs are deleted.
- Known: Hindi, Arabic, Chinese and similar text is written into PDFs as shapes: looks right, but cannot be searched or copied.
  .docx shows words, headings, lists and bold/italic, not pictures or tables' exact look.

## Next

- Try every installer on real computers and collect problem reports (0.1.1 if something needs fixing).
- Then version 0.2: phone link (PLAN.md section 4).

## Known issues / open items

- Media on network folders (`\\server\...`) cannot be used in videos, on purpose.
- Video timeline: on very long projects the zoom is limited so the timeline stays drawable;
  showing only the visible part (so any zoom works) is a later improvement.
- Video preview is at most 960 x 540 and 30 pictures a second; export uses full quality.
- Export opens every file at the start, so a project with hundreds of 4K clips needs a lot of
  memory; exporting in parts is a later improvement.
- On this test PC, Windows' H.264 encoder only makes "Constrained Baseline" files (plays
  everywhere, files somewhat larger). NVIDIA and Mac encoders use the High profile.
- Mono sound in the video editor plays and exports 3 dB quieter than in the audio editor
  (FFmpeg's mono-to-stereo step); the audio editor already copies mono to both sides.
- OGG uses FFmpeg's own Vorbis encoder (stereo only, average quality). Adding libvorbis
  (BSD-3-Clause) to our FFmpeg build would be better; it needs the FFmpeg rebuild on 3 systems.

- AI tools on Windows need `msvcp140_1.dll` (Microsoft Visual C++ Redistributable). It is not bundled:
  it is not open source. Without it the app says what to install. To be tried once on a clean Windows.
- Only the 3 newest AI results stay reachable by Undo (each can be hundreds of MB).
- The Real-ESRGAN `.ort` files were matched to the official models by name, type and size, not by
  content (all official Real-ESRGAN weights are BSD-3-Clause).

- Undo history keeps the pixels of deleted picture layers until the photo is closed (up to 200
  steps); the 120-megapixel budget only counts layers currently on the photo.

- Saving a very large photo (over about 60 MP) with colour edits briefly needs two full-size
  pictures in memory (shape pass, then colour pass). Joining both into one pass is a later
  optimisation; until then such saves may show "Not enough memory... Try a smaller size."

- macOS and Linux installers are untested on real machines; unsigned installers will show
  Gatekeeper / SmartScreen warnings until code signing (decision 8).
- Shared with the Android app (pure Kotlin, same owner, here under Apache-2.0): brand values, the mascot drawing, the progress card.
- macOS and Linux: built, tested and self-checked (also from inside the .dmg and .deb) by CI only. Nobody
  has yet opened the window or clicked through the app on a real Mac or Linux computer. The .rpm is
  built, but only its FFmpeg permissions are checked.
- `verification-metadata.xml` must cover all three systems and an empty Gradle folder: a computer that
  already has the libraries hides missing entries. After changing a library, run Gradle with
  `--write-verification-metadata sha256` on each system (e.g. in a temporary CI job) and merge.
- FFmpeg corresponding source: CI keeps it for 90 days; every public release must attach the
  `ffmpeg-sources-*` archives (LGPL): done by the release job.
- The Windows installer is ~114 MB (225 MB installed), partly because ffmpeg.exe and ffprobe.exe each contain all the
  libraries. Option for later (0.8): shared FFmpeg libraries (LGPL-friendly, about half the size).
- Local (non-CI) builds show a placeholder instead of the releases address; only CI builds
  (`-Psource.url=...`) may be published.
- Skia's pixels live outside the Java memory limit, so the memory check before opening is an
  estimate; very large photos on small computers may still fail (with a message).
- TIFF camera rotation is not applied yet (JPEG/PNG/WebP are).
- Photo editor: no zoom-in yet (the picture always fits the window); HEIC/AVIF/JPEG XL opening
  comes later (via FFmpeg or a new decoder, licence check first). Multi-page TIFF and animated GIF
  open their first page/frame only.
- GitHub's Windows computer twice stopped starting programs in the middle of the tests (2026-12-24, 2026-12-27;
  no test found a fault in the app). Cause not found: measured since then, it has plenty of memory and disk left.
  The Windows build log now shows these numbers (`[watch]` lines) and FFmpeg's own error.
- The first start after installing can take ~8 s on Windows (antivirus scan of new files).

### 0.2 Stage 5 - "Tell the AI what you want" (2027-01-02)

- `core/ai/.../edit`: the phone app's planner (word table in 47 languages, 25 tools, one short question at most), CLIP words +
  OWLv2 for finding things, MobileSAM for outlines, LaMa for filling, and repair / unblur / rain / colour models. `AiEditor` runs one
  step; Cancel stops a model in the middle of its work. Photos stay full size; only replaced pixels are written.
- App: `AiPlan` (steps, question, downloads, run), `AiPlanPanel` (AI tab) and the box on the Home screen. Light, colour and shape steps
  are ordinary edits, so the sliders show them; the others make a new picture. Each step is one undo step (the last 3 AI pictures are kept).
- Tests: planner sentences, CLIP numbers, selection, fill, photo round trip, plan editing, cut-out on white, another photo during a run.
  With `-Dmodels.dir=... -Dphotos.dir=...` the real models run on real photos (results in `core/ai/build/ai-edit`).
- Known: no speech input; people are found with the same model as other things; names of things nobody listed must be English.

### 0.2 - 48 languages (2027-01-02)

- `tr("English text {0}", value)` everywhere; the English text is the key. Tables: `core/designsystem/.../resources/i18n/<language>.tsv`
  (356 to 401 of about 780 texts each). A missing line shows in English. About half of the texts come from the phone app (same owner),
  the others were written new and not yet checked by native speakers. Still English: long help, rare error texts, filter names.
- `trMessage` translates finished sentences from the engines. Settings > Language; right-to-left windows, timelines always left to right.
- `LanguagesTest`: same placeholders, no broken lines, no texts the app no longer has; pictures of Home and Settings in 5 languages.
- Tests now end after 10 minutes instead of hanging; on GitHub the log names the test that runs (a Windows build of Stage 4 hung once,
  the next one was fine; cause unknown).

### 0.2 Stage 6 - security review and final numbers (2027-01-02)

- docs/SECURITY-REVIEW-0.2.md: four weak points fixed (private folder rights on Linux/macOS, script addresses in saved PDFs, misleading
  links, warning when a document loses its password); three known limits, the main one: PDFium runs inside the app, so **update it with every release**.
- New test with randomly damaged PDF and Word files (60 in every build; 8,000 tried by hand). 253 tests in all, all passing.
- Start measured again (docs/PERFORMANCE.md): window after 0.95 s, 49% faster than 0.1.0.
- 0.2.0 is **not released**: no tag, no release. Before a release: owner's OK, RELEASE.md, native speakers' look at the languages,
  a try on a real Mac and Linux computer.
- Moved to a later version: the phone link.

### 0.2.0-beta.1 - the Windows installer tried on a real PC (2027-01-02)

Installer of the green build 5a97c8f, used like a normal person would (Windows 11). **It did not pass**, so nothing was published:

| Check | First try | After the repair |
|---|---|---|
| Install (no administrator needed), start from the Start menu | good | good |
| `--self-check` | passed, but did not notice the faults below | passed, now really runs the AI |
| Open a photo | good | good |
| **Remove a background** | **the whole app crashed, every time** | good, saved as see-through PNG |
| Export a 5 second video | good (MP4, H.264 + AAC, 1920x1080, 5.0 s) | not changed |
| Open a PDF, sign it, save, open again | good | good |
| Hindi and back | **menu bar showed empty boxes** | good |
| Close (asks about unsaved work), uninstall | good; nothing left but settings and projects, on purpose | good |
| **Fast start** | **never used in the installed app** | works from the second start on |

- Crash: the AI library was looked for before the app had said where it is. Only the installed app was affected (since 0.2, where the library
  moved out of the jar), so no test saw it. A missing library can no longer end the app, and the self-check runs the model.
- GitHub now also tries the fast start with the unpacked installer on Windows.
- 257 tests, all passing. Bug report form added. Beta version numbers: docs/RELEASE.md.
- Steps "private backup, clean public repository, protections" were already done for 0.1.0 and were only checked.
- **All checks repeated with GitHub's installer of 22e4896** (SHA-256 39dfcbb2...faf909), installed over 0.1.0: every line of the table good,
  self-check passed, uninstall clean. Build green on all three systems; the Windows job needed a second run, because GitHub's computer
  could again start no more programs (third time, see build.yml).
- Next: the owner's OK to publish v0.2.0-beta.1 as a pre-release for Windows testers.
- **Published 2027-01-03: v0.2.0-beta.1, pre-release "EditorCut Desktop 0.2 beta 1 (Windows test)"**, Windows installer and its SHA-256 only.
  FFmpeg and Java sources: linked to the files of v0.1.0, compared and identical, so **never delete the source files of v0.1.0**.
  Before publishing, the release file was installed, self-checked (AI included) and uninstalled on a real PC.
- Next: read the testers' reports, native speakers' look at the languages, a try on a real Mac and Linux computer.

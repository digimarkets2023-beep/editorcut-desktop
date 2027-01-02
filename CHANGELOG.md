# Changelog

## 0.2.0-beta.1 - not released yet

Test version for Windows.

**Faster and lighter:** on Windows the window opens in about half the time of 0.1.0 (from the second start on) and the app reserves less memory. Video engine and
AI are only loaded when they are needed (numbers: docs/PERFORMANCE.md).

**Animations and Cutto:** a short opening animation with the logo and Cutto, the fox from the phone app; screens, buttons, lists
and dialogs move softly; finished edits dissolve into the photo. Long tasks show what Cutto is doing, the progress, the time left
and a Cancel button. The app follows the computer's "reduce motion" setting; Settings > Appearance turns animations or the
mascot off.

**Documents (new):** open, view and edit PDF files: write text, highlight, underline, strike out, draw, shapes, notes, pictures, stamps
and your signature; fill in forms; move, turn, copy, delete and add pages; join and split files; page numbers, watermark, smaller
files, password. Write text and Markdown and save it as PDF; open Word files (.docx) and save them as PDF. Scripts and hidden files in PDFs
are never run, and links open only after you agree. Your original file is never changed.

**Tell the AI what you want (new):** type a wish on the Home screen or in the photo editor's AI tab, for example "remove the people in
the background and make it warmer". The app shows its plan as steps you can change, move, add or remove, and then does them; every step
can be undone. It can remove, recolour and blur things, cut out, blur the background, repair old photos, add colour, remove blur
and rain, enlarge, and change light, colours and shape. It understands 47 languages and runs on your computer; larger AI models are
downloaded once, after you agree.

**48 languages (new):** the app speaks the language of your computer, or the one you choose in Settings > Language; Arabic, Hebrew,
Persian and Urdu run from right to left. Menus, buttons and messages you see most are translated; longer help and some error
texts are still in English. Corrections are welcome: `core/designsystem/src/desktopMain/resources/i18n`.

## 0.1.0 - 2026-12-27

First version of EditorCut Desktop: a free, offline photo, video and audio editor for Windows,
macOS (Apple Silicon) and Linux. No account, no ads, no tracking.

**Photo:** open and save JPEG, PNG, WebP, BMP, GIF and TIFF; crop, rotate, straighten, resize;
filters, adjustments and curves; text and picture layers; convert many photos at once; AI remove
background and upscale, on your own computer.

**Video:** a timeline with trim, split, join, transitions, text and music; export MP4 or WebM
up to 4K.

**Audio:** trim, volume, fades and even loudness; convert many files between MP3, M4A, WAV, FLAC,
OGG and Opus.

**Projects:** save video projects (`.ecproj`), with all media packed in if you like; automatic
recovery after a crash; recent projects.

**Good to know**

- The installers are not signed yet. Windows shows "Windows protected your PC": choose *More info*,
  then *Run anyway*. macOS refuses the first start: open *System Settings > Privacy & Security* and
  choose *Open Anyway*. Only do this for files from our releases page, and check them
  first: the SHA-256 sum must be the one in `SHA256SUMS.txt` there. Windows (PowerShell):
  `Get-FileHash <file>`; macOS: `shasum -a 256 <file>`; Linux: `sha256sum <file>`.
- The macOS and Linux versions have so far been tested only by automatic checks, not by people on real
  computers. Please report problems.
- macOS 14 or later is needed; Macs with Intel processors are not supported. Linux needs glibc 2.35 or
  later (Ubuntu 22.04, Debian 12).
- AI tools on Windows need the "Microsoft Visual C++ Redistributable (x64)". Nearly every PC has it.
- MP4 export needs an H.264 encoder. If your computer has none, the app offers Cisco's OpenH264
  (Settings), or you can export WebM.

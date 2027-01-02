# Start-up time and memory

Measured with `tools/perf/measure-start.ps1` on the owner's PC (Intel i7-1165G7, 16 GB RAM, Windows 11, other programs
open). "Window" = from starting the program until its window is on screen. "Home" = until the finished Home screen is
drawn. Both versions are started in turns, so a busy PC slows both down equally. Median, first start not counted.

## Version 0.1.0 (baseline)

| When | Window | Home | Memory used | Memory reserved |
|---|---|---|---|---|
| 2027-01-02, PC fairly quiet | 2,179 ms | 2,217 ms | 269 MB | 291 MB |

## Version 0.2.0 against 0.1.0 (2027-01-02, quiet PC, 7 starts each in turns)

**Correction (same day):** these numbers were measured in the folder where the app was built. Trying the real installer
showed that Java 21 refuses a class archive made in another folder, so an installed 0.2.0 would have started as slowly as
0.1.0. Since 0.2.0-beta.1 the installed Windows app makes the archive itself, once, in the background after its first start
(about 15 to 30 s of one processor core, 63 MB); the installer only brings the list of classes and became 15 MB smaller.

| Installed app, PC at about half speed, in turns | Window | Home |
|---|---|---|
| 0.1.0 | 3,527 ms | 3,557 ms |
| 0.2.0-beta.1, very first starts (no archive yet) | 3,574 ms | 4,373 ms |
| **0.2.0-beta.1, later starts** | **1,825 ms** (48% faster) | 2,596 ms |

Not on macOS and Linux yet: there the app starts without the archive.

Measured in the build folder:

| | Window | Home | Memory used | Memory reserved |
|---|---|---|---|---|
| 0.1.0 | 1,883 ms | 1,926 ms | 268 MB | 291 MB |
| **0.2.0** | **952 ms** | 1,710 ms | 252 MB | 214 MB |
| Difference | 49% faster | 11% faster | 6% less | 26% less |

- Target (window under 1 s, at least 40% faster) reached on this PC, without much to spare: a busy or older computer needs longer.
- "Home" in 0.2 includes the short opening animation, which a click or key skips.
- Installers grew by about 25 to 30 MB (fast start file, PDF viewer, languages): Windows 114 to 138 MB, macOS 115 to 144 MB.

## What was slow, and what was done (0.2)

1. **Java read and checked about 1,500 classes one by one at every start.** The build now starts the finished app once,
   notes which classes it uses, and stores them ready to use in one file (`editorcut.jsa`, "class data sharing").
   Effect measured alone: window after 1,028 ms instead of 2,179 ms.
   - Java only accepts the file if the jars carry the same time as at build. Windows Installer shifts those times by
     the time zone, which would switch the fast start off without a word. The app puts them back at its first start
     (`StartArchive`); so only the very first start after an installation is slow.
   - Cost: 63 MB more on disk.
2. **Everything loaded one after another.** Window system, graphics and font, and colours now load side by side (`WarmUp`).
3. **The window waited for the whole Home screen.** The first picture is only the logo; menus and Home follow behind it.
4. **The video engine (FFmpeg) was started and checked at every start.** Now when it is first needed, or after 3 seconds.
   ONNX Runtime and the AI models are loaded when an AI tool runs.
5. **Memory:** the simple garbage collector and a small starting size: a third less memory reserved while idle.


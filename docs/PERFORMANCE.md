# Start-up time and memory

Measured with `tools/perf/measure-start.ps1` on the owner's PC (Intel i7-1165G7, 16 GB RAM, Windows 11, other programs
open). "Window" = from starting the program until its window is on screen. "Home" = until the finished Home screen is
drawn. Both versions are started in turns, so a busy PC slows both down equally. Median, first start not counted.

## Version 0.1.0 (baseline)

| When | Window | Home | Memory used | Memory reserved |
|---|---|---|---|---|
| 2027-01-02, PC fairly quiet | 2,179 ms | 2,217 ms | 269 MB | 291 MB |

## What was slow, and what was done (0.2)

1. **Java read and checked about 1,500 classes one by one at every start.** The build now starts the finished app once,
   notes which classes it uses, and stores them ready to use in one file (`editorcut.jsa`, "class data sharing").
   Effect measured alone: window after 1,028 ms instead of 2,179 ms.
   - Java only accepts the file if the jars carry the same time as at build. Windows Installer shifts those times by
     the time zone, which would switch the fast start off without a word. The app puts them back at its first start
     (`StartArchive`); so only the very first start after an installation is slow.
   - Cost: 56 MB more on disk.
2. **Everything loaded one after another.** Window system, graphics and font, and colours now load side by side (`WarmUp`).
3. **The window waited for the whole Home screen.** The first picture is only the logo; menus and Home follow behind it.
4. **The video engine (FFmpeg) was started and checked at every start.** Now when it is first needed, or after 3 seconds.
   ONNX Runtime and the AI models are loaded when an AI tool runs.
5. **Memory:** the simple garbage collector and a small starting size: a third less memory reserved while idle.

